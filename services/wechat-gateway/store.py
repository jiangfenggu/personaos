"""Durable transport journal. PersonaOS task state remains in PostgreSQL."""
from contextlib import contextmanager
import hashlib
import json
from pathlib import Path
import sqlite3
import threading
import time
import uuid


class Store:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self.lock = threading.RLock()
        self.db = sqlite3.connect(path, check_same_thread=False)
        self.db.row_factory = sqlite3.Row
        self.db.execute('PRAGMA journal_mode=WAL')
        self.db.execute('PRAGMA synchronous=FULL')
        self.db.executescript('''
          CREATE TABLE IF NOT EXISTS events (
            seq INTEGER PRIMARY KEY AUTOINCREMENT, event_id TEXT UNIQUE NOT NULL,
            source_key TEXT UNIQUE NOT NULL, contact TEXT NOT NULL, payload TEXT NOT NULL,
            state TEXT NOT NULL, attempt INTEGER NOT NULL DEFAULT 0,
            next_attempt REAL NOT NULL DEFAULT 0, error TEXT, created REAL NOT NULL);
          CREATE TABLE IF NOT EXISTS sends (
            request_id TEXT PRIMARY KEY, fingerprint TEXT NOT NULL, state TEXT NOT NULL,
            code TEXT, updated REAL NOT NULL);
          CREATE TABLE IF NOT EXISTS bindings (name TEXT PRIMARY KEY, value TEXT NOT NULL);
        ''')
        with self.transaction():
            self.db.execute("UPDATE sends SET state='UNKNOWN',code='PROCESS_INTERRUPTED' WHERE state='SENDING'")

    @contextmanager
    def transaction(self):
        with self.lock, self.db:
            yield

    def close(self):
        with self.lock:
            self.db.close()

    def bind(self, config):
        """Do not repurpose an old account/recipient journal by editing display names."""
        bindings = {'account': config.account, 'driver': config.driver}
        bindings.update({f'contact:{c.id}': json.dumps([c.title, c.kind], ensure_ascii=False)
                         for c in config.contacts})
        with self.transaction():
            for key, value in bindings.items():
                row = self.db.execute('SELECT value FROM bindings WHERE name=?', (key,)).fetchone()
                if row and row[0] != value:
                    raise ValueError('JOURNAL_IDENTITY_CHANGED: use a new account journal or contact id')
                self.db.execute('INSERT OR IGNORE INTO bindings VALUES (?,?)', (key, value))

    def capture(self, source_key, contact, payload, forward):
        with self.transaction():
            event_id = str(uuid.uuid4())
            payload = dict(payload, externalEventId=event_id)
            self.db.execute('INSERT OR IGNORE INTO events '
                            '(event_id,source_key,contact,payload,state,created) VALUES (?,?,?,?,?,?)',
                            (event_id, source_key, contact, json.dumps(payload, ensure_ascii=False),
                             'PENDING' if forward else 'MONITORED', time.time()))

    def pending(self, now=None):
        with self.lock:
            row = self.db.execute("SELECT * FROM events WHERE state='PENDING' AND next_attempt<=? "
                                  'ORDER BY seq LIMIT 1', (now if now is not None else time.time(),)).fetchone()
            return dict(row) if row else None

    def acknowledge(self, seq, state, error=None):
        with self.transaction():
            self.db.execute('UPDATE events SET state=?,error=? WHERE seq=?', (state, error, seq))

    def retry(self, seq):
        with self.transaction():
            row = self.db.execute('SELECT attempt FROM events WHERE seq=?', (seq,)).fetchone()
            attempt = row[0] + 1
            self.db.execute('UPDATE events SET attempt=?,next_attempt=?,error=? WHERE seq=?',
                            (attempt, time.time() + min(60, 2 ** min(attempt, 6)), 'BACKEND_UNAVAILABLE', seq))

    def events(self, after=0, limit=50):
        with self.lock:
            rows = self.db.execute('SELECT seq,payload,state,error,created FROM events WHERE seq>? '
                                   'ORDER BY seq LIMIT ?', (after, limit)).fetchall()
            return [dict(seq=r['seq'], message=json.loads(r['payload']), state=r['state'],
                         error=r['error'], observedAt=r['created']) for r in rows]

    def counts(self):
        with self.lock:
            return {r[0]: r[1] for r in self.db.execute('SELECT state,count(*) FROM events GROUP BY state')}

    @staticmethod
    def fingerprint(to, content):
        return hashlib.sha256(json.dumps([to, content], ensure_ascii=False).encode()).hexdigest()

    def send_record(self, request_id):
        with self.lock:
            row = self.db.execute('SELECT * FROM sends WHERE request_id=?', (request_id,)).fetchone()
            return dict(row) if row else None

    def begin_send(self, request_id, fingerprint):
        with self.transaction():
            self.db.execute('INSERT INTO sends VALUES (?,?,?,?,?)',
                            (request_id, fingerprint, 'SENDING', None, time.time()))

    def finish_send(self, request_id, state, code):
        with self.transaction():
            self.db.execute('UPDATE sends SET state=?,code=?,updated=? WHERE request_id=?',
                            (state, code, time.time(), request_id))


@contextmanager
def process_lock(directory: Path):
    """Prevent a second gateway from recovering or replaying a live journal."""
    import os
    directory.mkdir(parents=True, exist_ok=True)
    stream = (directory / 'gateway.lock').open('a+b')
    try:
        if os.name == 'nt':
            import msvcrt
            if stream.tell() == 0:
                stream.write(b'0')
                stream.flush()
            stream.seek(0)
            msvcrt.locking(stream.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(stream, fcntl.LOCK_EX | fcntl.LOCK_NB)
        yield
    finally:
        stream.close()
