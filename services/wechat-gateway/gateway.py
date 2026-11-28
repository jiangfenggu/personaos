"""Serialized UI actor and durable, separately scheduled inbound delivery."""
from concurrent.futures import Future, TimeoutError
import hashlib
import json
import queue
import re
import threading
import time
import uuid
from urllib.error import HTTPError
from urllib.request import Request, ProxyHandler, HTTPRedirectHandler, build_opener
from driver import NotReady


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def post_inbound(config, payload):
    request = Request(config.backend + '/api/wechat/message',
                      json.dumps(payload, ensure_ascii=False).encode(),
                      {'Content-Type': 'application/json', 'X-PersonaOS-Gateway-Token': config.inbound_token},
                      method='POST')
    try:
        with build_opener(ProxyHandler({}), NoRedirect()).open(request, timeout=5) as response:
            return response.status, response.read(4096).decode('utf-8')
    except HTTPError as error:
        return error.code, ''


class Gateway:
    def __init__(self, config, store, driver, transport=post_inbound):
        self.config, self.store, self.driver, self.transport = config, store, driver, transport
        store.bind(config)
        self.session = uuid.uuid4().hex
        self.jobs = queue.Queue(maxsize=20)
        self.stop = threading.Event()
        self.lock = threading.RLock()
        self.states = {c.id: 'STARTING' for c in config.contacts}
        self.baselines = {}
        self.last_poll = None
        self.connected = False
        self.delivery_state = 'READY'
        self.threads = []

    def start(self):
        self.threads = [threading.Thread(target=self._actor, name='wechat-ui', daemon=True),
                        threading.Thread(target=self._deliver, name='wechat-delivery', daemon=True)]
        for thread in self.threads:
            thread.start()

    def close(self):
        self.stop.set()
        for thread in self.threads:
            thread.join(timeout=7)

    def _set_state(self, contact, state):
        with self.lock:
            self.states[contact.id] = state

    def connect(self):
        self.driver.connect(self.config)
        self.connected = True

    def poll(self):
        for contact in self.config.contacts:
            if self.states[contact.id] == 'BASELINE_LOST_RESTART_REQUIRED':
                continue
            try:
                rows = self.driver.snapshot(contact)
                ids = [m.id for m in rows]
                if any(not i for i in ids) or len(set(ids)) != len(ids):
                    raise NotReady('UNSTABLE_MESSAGE_IDS')
                previous = self.baselines.get(contact.id)
                if previous is None:
                    self.baselines[contact.id] = ids
                    self._set_state(contact, 'MONITORING')
                    continue  # Existing visible history is baseline, never a new event.
                if previous and not set(previous).intersection(ids):
                    self._set_state(contact, 'BASELINE_LOST_RESTART_REQUIRED')
                    continue
                overlap = [i for i, identity in enumerate(ids) if identity in previous]
                new_rows = rows[(max(overlap) + 1) if overlap else 0:]
                for message in new_rows:
                    if message.direction not in ('friend', 'self') or not message.content.strip():
                        continue
                    if len(message.content) > 16000:
                        continue
                    # UI group labels are display names, never stable author identities.
                    payload = {'channel': 'WECHAT', 'fromId': self.config.recipient(contact),
                               'fromName': contact.title, 'content': message.content, 'type': 'TEXT',
                               'group': contact.kind == 'group',
                               'groupId': self.config.recipient(contact) if contact.kind == 'group' else None}
                    forward = contact.mode == 'draft' and message.direction == 'friend' and message.kind == 'text'
                    observation = dict(payload, direction=message.direction, senderLabel=message.sender,
                                       mediaKind=message.kind)
                    key = hashlib.sha256(f'{self.session}:{contact.id}:{message.id}'.encode()).hexdigest()
                    self.store.capture(key, contact.id, observation, forward)
                self.baselines[contact.id] = ids
                self._set_state(contact, 'MONITORING')
            except NotReady as error:
                self._set_state(contact, str(error))
            except Exception:
                self._set_state(contact, 'DRIVER_READ_FAILED')
        self.last_poll = time.time()

    def deliver_once(self):
        event = self.store.pending()
        if event is None:
            return False
        contact = next((c for c in self.config.contacts if c.id == event['contact']), None)
        if contact is None or contact.mode != 'draft':
            self.store.acknowledge(event['seq'], 'HELD', 'FORWARDING_DISABLED')
            return True
        payload = json.loads(event['payload'])
        body = {k: v for k, v in payload.items() if k not in ('direction', 'senderLabel', 'mediaKind')}
        try:
            code, response = self.transport(self.config, body)
            if code == 200 and response.strip() == 'success':
                self.store.acknowledge(event['seq'], 'DELIVERED')
            elif code in (400, 409, 422) or (code == 200 and response.strip() != 'failed_but_intercepted'):
                self.store.acknowledge(event['seq'], 'REJECTED', 'BACKEND_REJECTED')
            else:
                self.store.retry(event['seq'])
        except Exception:
            self.store.retry(event['seq'])
        return True

    def _deliver(self):
        while not self.stop.is_set():
            try:
                self.deliver_once()
                self.delivery_state = 'READY'
            except Exception:
                self.delivery_state = 'JOURNAL_UNAVAILABLE'
            self.stop.wait(0.2)

    def _actor(self):
        try:
            self.connect()
            while not self.stop.is_set():
                self.poll()
                try:
                    job, future = self.jobs.get(timeout=self.config.poll_seconds)
                except queue.Empty:
                    continue
                if future.set_running_or_notify_cancel():
                    try:
                        future.set_result(self.execute_send(job))
                    except Exception:
                        future.set_result((503, {'status': 'UNKNOWN', 'code': 'SEND_STATE_UNAVAILABLE',
                                                'requestId': job['requestId']}))
        except NotReady as error:
            with self.lock:
                self.states = {c.id: str(error) for c in self.config.contacts}
        except Exception:
            with self.lock:
                self.states = {c.id: 'DRIVER_CONNECTION_FAILED' for c in self.config.contacts}
        finally:
            self.connected = False
            self.driver.close()

    def submit_send(self, job):
        if (not isinstance(job, dict) or set(job) != {'to', 'content', 'requestId'}
                or not isinstance(job.get('to'), str) or len(job['to']) > 160
                or not isinstance(job.get('content'), str) or not job['content'].strip()
                or len(job['content']) > 8000 or '\x00' in job['content']
                or not isinstance(job.get('requestId'), str)
                or not re.fullmatch(r'[a-zA-Z0-9_.:-]{1,160}', job['requestId'])):
            return 400, {'status': 'REJECTED', 'code': 'INVALID_REQUEST'}
        record = self.store.send_record(job['requestId'])
        if record:
            if record['fingerprint'] != self.store.fingerprint(job['to'], job['content']):
                return 409, {'status': 'REJECTED', 'code': 'REQUEST_ID_CONFLICT', 'requestId': job['requestId']}
            return self._send_response(record['state'], record['code'], job['requestId'])
        if not self.connected:
            return 422, {'status': 'REJECTED', 'code': 'DRIVER_NOT_CONNECTED'}
        future = Future()
        try:
            self.jobs.put_nowait((job, future))
        except queue.Full:
            return 429, {'status': 'REJECTED', 'code': 'GATEWAY_BUSY'}
        try:
            return future.result(timeout=12)
        except TimeoutError:
            if future.cancel():
                return 429, {'status': 'REJECTED', 'code': 'QUEUE_WAIT_EXPIRED'}
            return 503, {'status': 'UNKNOWN', 'code': 'SEND_IN_PROGRESS', 'requestId': job['requestId']}

    def execute_send(self, job):
        request_id = job['requestId']
        fingerprint = self.store.fingerprint(job['to'], job['content'])
        record = self.store.send_record(request_id)
        if record:
            if record['fingerprint'] != fingerprint:
                return 409, {'status': 'REJECTED', 'code': 'REQUEST_ID_CONFLICT', 'requestId': request_id}
            return self._send_response(record['state'], record['code'], request_id)
        contact = next((c for c in self.config.contacts if self.config.recipient(c) == job['to']), None)
        if not self.config.sending_enabled or not contact or not contact.allow_send:
            return 403, {'status': 'REJECTED', 'code': 'RECIPIENT_NOT_ENABLED', 'requestId': request_id}
        self.store.begin_send(request_id, fingerprint)
        try:
            evidence = self.driver.send(contact, job['content'])
            state = 'SENT' if evidence == 'CLIENT_ACCEPTED' else ('SIMULATED' if evidence == 'SIMULATED' else 'UNKNOWN')
            self.store.finish_send(request_id, state, evidence)
        except NotReady as error:
            state, evidence = 'REJECTED', str(error)
            self.store.finish_send(request_id, state, evidence)
        except Exception:
            state, evidence = 'UNKNOWN', 'DRIVER_SEND_FAILED'
            self.store.finish_send(request_id, state, evidence)
        return self._send_response(state, evidence, request_id)

    @staticmethod
    def _send_response(state, code, request_id):
        status_code = 200 if state in ('SENT', 'SIMULATED') else (422 if state == 'REJECTED' else 503)
        return status_code, {'status': state if state != 'SENDING' else 'UNKNOWN',
                             'requestId': request_id, 'code': code}

    def status(self):
        with self.lock:
            return {'driver': self.config.driver, 'connected': self.connected,
                    'deliveryState': self.delivery_state,
                    'sendingEnabled': self.config.sending_enabled, 'lastPollAt': self.last_poll,
                    'contacts': [{'id': c.id, 'recipient': self.config.recipient(c),
                                  'kind': c.kind, 'mode': c.mode, 'state': self.states[c.id]}
                                 for c in self.config.contacts], 'events': self.store.counts(),
                    'crossRestartCaptureGuaranteed': False}
