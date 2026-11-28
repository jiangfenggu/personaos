"""Contract tests use synthetic messages; never import or control a live WeChat."""
from dataclasses import replace
from pathlib import Path
import json
import sys
import tempfile
import threading
import time
import unittest
from urllib.error import HTTPError
from urllib.request import Request, build_opener, ProxyHandler

sys.path.insert(0, str(Path(__file__).resolve().parent))
from configuration import Config, Contact, load_config
from driver import Message, MockDriver, NotReady
from gateway import Gateway
from server import create_server
from store import Store, process_lock


class GatewayTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.path = Path(self.temp.name)
        self.config = Config('fixture', 'mock', self.path, 's' * 40, 'i' * 40,
                             'http://127.0.0.1:7824',
                             (Contact('friend', 'Synthetic friend', mode='draft', allow_send=True),
                              Contact('group', 'Synthetic group', 'group')),
                             port=0, sending_enabled=True)
        self.store = Store(self.path / 'test.sqlite3')
        self.driver = MockDriver()
        self.gateway = Gateway(self.config, self.store, self.driver)
        self.gateway.connect()

    def tearDown(self):
        self.gateway.close()
        self.store.close()
        self.temp.cleanup()

    def job(self, key='req-1', text='hello'):
        return {'to': 'wxui:fixture:friend', 'content': text, 'requestId': key}

    def capture(self):
        self.gateway.poll()
        self.driver.rows['friend'].append(Message('new-1', 'hello', 'friend'))
        self.gateway.poll()

    def test_old_history_is_baseline_and_identical_new_messages_are_distinct(self):
        self.driver.rows['friend'] = [Message('old', 'same')]
        self.gateway.poll()
        self.driver.rows['friend'] += [Message('new-1', 'same'), Message('new-2', 'same')]
        self.gateway.poll()
        self.gateway.poll()
        events = self.store.events()
        self.assertEqual(2, len(events))
        self.assertNotEqual(events[0]['message']['externalEventId'], events[1]['message']['externalEventId'])

    def test_self_group_and_media_are_monitored_without_ai_delivery(self):
        self.gateway.poll()
        self.driver.rows['friend'] += [Message('self', 'sent', direction='self'),
                                       Message('image', '[图片]', kind='media')]
        self.driver.rows['group'] += [Message('group', 'hello', 'a display name')]
        self.gateway.poll()
        self.assertEqual(3, self.store.counts()['MONITORED'])
        self.assertIsNone(self.store.pending())
        self.assertEqual('a display name', self.store.events()[-1]['message']['senderLabel'])

    def test_control_tree_replacement_pauses_instead_of_replaying_history(self):
        self.driver.rows['friend'] = [Message('old', 'history')]
        self.gateway.poll()
        self.driver.rows['friend'] = [Message('rebuilt', 'history')]
        self.gateway.poll()
        self.assertEqual('BASELINE_LOST_RESTART_REQUIRED', self.gateway.states['friend'])
        self.assertEqual([], self.store.events())

    def test_loading_older_messages_does_not_make_them_new(self):
        self.driver.rows['friend'] = [Message('visible', 'visible')]
        self.gateway.poll()
        self.driver.rows['friend'] = [Message('older', 'old'), Message('visible', 'visible'), Message('new', 'new')]
        self.gateway.poll()
        self.assertEqual(['new'], [e['message']['content'] for e in self.store.events()])

    def test_backend_failure_replays_same_payload_after_store_reopen(self):
        self.capture()
        seen = []
        def fail(_, payload):
            seen.append(payload)
            return 503, 'failed_but_intercepted'
        self.gateway.transport = fail
        self.gateway.deliver_once()
        self.store.close()
        self.store = Store(self.path / 'test.sqlite3')
        gateway = Gateway(self.config, self.store, MockDriver(), lambda _, body: (seen.append(body) or (200, 'success')))
        with self.store.transaction():
            self.store.db.execute('UPDATE events SET next_attempt=0')
        gateway.deliver_once()
        self.assertEqual(seen[0], seen[1])
        self.assertNotIn('senderLabel', seen[1])
        self.assertEqual(1, self.store.counts()['DELIVERED'])

    def test_legacy_failed_ack_retries_but_security_rejection_does_not(self):
        self.capture()
        self.gateway.transport = lambda *_: (200, 'failed_but_intercepted')
        self.gateway.deliver_once()
        self.assertEqual(1, self.store.counts()['PENDING'])
        with self.store.transaction():
            self.store.db.execute('UPDATE events SET next_attempt=0')
        self.gateway.transport = lambda *_: (200, 'blocked by policy')
        self.gateway.deliver_once()
        self.assertEqual(1, self.store.counts()['REJECTED'])

    def test_disabling_drafts_holds_previously_queued_messages(self):
        self.capture()
        self.gateway.config = replace(self.config, contacts=(replace(self.config.contacts[0], mode='monitor'),))
        self.gateway.transport = lambda *_: self.fail('must not forward after disabling drafts')
        self.gateway.deliver_once()
        self.assertEqual(1, self.store.counts()['HELD'])

    def test_journal_rejects_account_driver_and_recipient_rebinding(self):
        for config in [replace(self.config, account='another'), replace(self.config, driver='wxauto'),
                       replace(self.config, contacts=(replace(self.config.contacts[0], title='Someone else'),))]:
            with self.assertRaisesRegex(ValueError, 'JOURNAL_IDENTITY_CHANGED'):
                Gateway(config, self.store, MockDriver())

    def test_repeated_request_is_not_sent_twice_and_conflict_is_rejected(self):
        code, result = self.gateway.execute_send(self.job())
        self.assertEqual('SIMULATED', result['status'])
        self.assertEqual((code, result), self.gateway.execute_send(self.job()))
        self.assertEqual(409, self.gateway.execute_send(self.job(text='changed'))[0])
        self.assertEqual(1, len(self.driver.sent))

    def test_uncertain_send_stays_unknown_and_is_never_repeated(self):
        def fail(*_):
            self.driver.sent.append('possibly sent')
            raise RuntimeError('private message must not be exposed')
        self.driver.send = fail
        result = self.gateway.execute_send(self.job())
        self.assertEqual(503, result[0])
        self.assertEqual('UNKNOWN', result[1]['status'])
        self.assertEqual(result, self.gateway.execute_send(self.job()))
        self.assertEqual(1, len(self.driver.sent))
        self.assertNotIn('private', json.dumps(result))

    def test_crash_after_claim_is_recovered_as_unknown(self):
        self.store.begin_send('req-1', self.store.fingerprint('wxui:fixture:friend', 'hello'))
        self.store.close()
        self.store = Store(self.path / 'test.sqlite3')
        self.gateway.store = self.store
        result = self.gateway.execute_send(self.job())
        self.assertEqual('UNKNOWN', result[1]['status'])
        self.assertEqual([], self.driver.sent)

    def test_offline_driver_does_not_turn_persisted_unknown_into_safe_rejection(self):
        self.store.begin_send('req-1', self.store.fingerprint('wxui:fixture:friend', 'hello'))
        self.gateway.connected = False
        response = self.gateway.submit_send(self.job())
        self.assertEqual(503, response[0])
        self.assertEqual('UNKNOWN', response[1]['status'])

    def test_disabled_send_and_unknown_recipient_never_touch_ui(self):
        self.gateway.config = replace(self.config, sending_enabled=False)
        self.assertEqual(403, self.gateway.execute_send(self.job())[0])
        self.gateway.config = self.config
        job = dict(self.job(), to='wxui:fixture:unselected')
        self.assertEqual(403, self.gateway.execute_send(job)[0])
        self.assertEqual([], self.driver.sent)

    def test_preflight_failure_is_distinct_from_unknown(self):
        def reject(*_):
            raise NotReady('CHAT_HAS_UNSENT_DRAFT')
        self.driver.send = reject
        code, response = self.gateway.execute_send(self.job())
        self.assertEqual(422, code)
        self.assertEqual('REJECTED', response['status'])

    def test_second_process_lock_cannot_recover_active_journal(self):
        with process_lock(self.path):
            with self.assertRaises(OSError):
                with process_lock(self.path):
                    pass

    def test_http_auth_origin_validation_and_concurrent_idempotency(self):
        # The actor owns the driver; all HTTP threads enqueue rather than touch UI directly.
        self.gateway.start()
        server = create_server(self.gateway)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        origin = f'http://127.0.0.1:{server.server_address[1]}'
        opener = build_opener(ProxyHandler({}))
        def call(path, body=None, headers=None):
            request = Request(origin + path, None if body is None else json.dumps(body).encode(),
                              {'Content-Type': 'application/json', **(headers or {})})
            try:
                with opener.open(request, timeout=15) as response:
                    return response.status, json.loads(response.read())
            except HTTPError as error:
                return error.code, json.loads(error.read())
        headers = {'X-PersonaOS-Gateway-Token': self.config.token}
        try:
            self.assertEqual(403, call('/events')[0])
            self.assertEqual(403, call('/status', headers=dict(headers, Origin='http://hostile.example'))[0])
            self.assertEqual(403, call('/status', headers=dict(headers, Host='evil.example'))[0])
            self.assertEqual(200, call('/status', headers=headers)[0])
            self.assertEqual(400, call('/send', {'content': 'x'}, headers)[0])
            from concurrent.futures import ThreadPoolExecutor
            with ThreadPoolExecutor(max_workers=2) as pool:
                results = list(pool.map(lambda _: call('/send', self.job(), headers), range(2)))
            self.assertEqual([200, 200], [r[0] for r in results])
            self.assertEqual(1, len(self.driver.sent))
            self.assertTrue(all(r[1]['status'] == 'SIMULATED' for r in results))
        finally:
            server.shutdown()
            server.server_close()
            thread.join()


class ConfigurationTest(unittest.TestCase):
    def test_defaults_are_monitor_only_and_secrets_are_files(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / 'token').write_text('x' * 40)
            data = {'account': 'local', 'tokenFile': 'token',
                    'inboundTokenFile': 'not-needed-for-monitor',
                    'contacts': [{'id': 'f', 'title': 'Synthetic friend'}]}
            file = root / 'config.json'
            file.write_text(json.dumps(data))
            config = load_config(file)
            self.assertFalse(config.sending_enabled)
            self.assertEqual('monitor', config.contacts[0].mode)
            data['contacts'][0].update(kind='group', mode='draft')
            file.write_text(json.dumps(data))
            with self.assertRaises(ValueError):
                load_config(file)


if __name__ == '__main__':
    unittest.main()
