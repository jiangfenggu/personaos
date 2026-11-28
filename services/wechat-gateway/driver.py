"""Driver contract; fake driver never imports or controls WeChat."""
from dataclasses import dataclass


class NotReady(Exception):
    """Known pre-send rejection; exception text is a fixed diagnostic code."""


@dataclass(frozen=True)
class Message:
    id: str
    content: str
    sender: str = ''
    direction: str = 'friend'
    kind: str = 'text'


class MockDriver:
    def __init__(self):
        self.rows = {}
        self.sent = []

    def connect(self, config):
        self.rows = {c.id: [] for c in config.contacts}

    def snapshot(self, contact):
        return list(self.rows[contact.id])

    def send(self, contact, content):
        self.sent.append((contact.id, content))
        self.rows[contact.id].append(Message(f'self-{len(self.sent)}', content, direction='self'))
        return 'SIMULATED'

    def close(self):
        pass
