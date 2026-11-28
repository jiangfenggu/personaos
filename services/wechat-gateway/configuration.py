"""Small, explicit configuration for the local Windows gateway."""
from dataclasses import dataclass
from pathlib import Path
import json
import re
from urllib.parse import urlsplit


@dataclass(frozen=True)
class Contact:
    id: str
    title: str
    kind: str = 'private'
    mode: str = 'monitor'
    allow_send: bool = False


@dataclass(frozen=True)
class Config:
    account: str
    driver: str
    state_dir: Path
    token: str
    inbound_token: str
    backend: str
    contacts: tuple[Contact, ...]
    port: int = 5032
    poll_seconds: float = 1.0
    sending_enabled: bool = False
    expected_account_name: str = ''
    expected_version: str = '3.9.12.55'

    def recipient(self, contact: Contact) -> str:
        return f'wxui:{self.account}:{contact.id}'


def load_config(path: Path) -> Config:
    data = json.loads(path.read_text(encoding='utf-8-sig'))
    base = path.resolve().parent

    def secret(field, required=True):
        if not required:
            return ''
        value = data.get(field)
        if not isinstance(value, str):
            raise ValueError(f'{field} must name a local token file')
        token = (base / value).read_text(encoding='utf-8-sig').strip()
        if len(token) < 32 or any(c.isspace() for c in token):
            raise ValueError(f'{field} must contain at least 32 non-whitespace characters')
        return token

    account = data.get('account', '')
    if not isinstance(account, str) or not re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', account):
        raise ValueError('account must be a stable local alias (1-64 letters, digits, _ or -)')
    driver = data.get('driver', 'mock')
    if driver not in ('mock', 'wxauto'):
        raise ValueError('driver must be mock or wxauto')
    contacts = []
    for item in data.get('contacts', []):
        contact = Contact(item.get('id', ''), item.get('title', ''), item.get('kind', 'private'),
                          item.get('mode', 'monitor'), item.get('allowSend', False))
        if not re.fullmatch(r'[a-zA-Z0-9_-]{1,64}', contact.id):
            raise ValueError('contact id must be a stable local alias')
        if not isinstance(contact.title, str) or not contact.title.strip() or len(contact.title) > 128:
            raise ValueError('contact title must be an exact nonempty window title')
        if contact.kind not in ('private', 'group') or contact.mode not in ('monitor', 'draft'):
            raise ValueError('unsupported contact kind or mode')
        if type(contact.allow_send) is not bool:
            raise ValueError('allowSend must be a boolean')
        if contact.kind == 'group' and contact.mode != 'monitor':
            raise ValueError('group conversations currently support monitor mode only')
        contacts.append(contact)
    if not 1 <= len(contacts) <= 20:
        raise ValueError('configure between 1 and 20 contacts')
    if len({c.id for c in contacts}) != len(contacts) or len({c.title for c in contacts}) != len(contacts):
        raise ValueError('duplicate contact id or title')
    port = data.get('port', 5032)
    interval = data.get('pollSeconds', 1.0)
    if type(port) is not int or not 1024 <= port <= 65535:
        raise ValueError('port must be 1024-65535')
    if type(interval) not in (float, int) or not 0.5 <= interval <= 30:
        raise ValueError('pollSeconds must be 0.5-30')
    sending = data.get('sendingEnabled', False)
    if type(sending) is not bool:
        raise ValueError('sendingEnabled must be a boolean')
    backend = data.get('backendUrl', 'http://127.0.0.1:7824').rstrip('/')
    url = urlsplit(backend)
    if (url.scheme != 'http' or url.hostname != '127.0.0.1' or url.username or url.password
            or url.path or url.query or url.fragment):
        raise ValueError('backendUrl must be an HTTP loopback origin using 127.0.0.1')
    account_name = data.get('expectedAccountName', '')
    if driver == 'wxauto' and (not isinstance(account_name, str) or not account_name.strip()):
        raise ValueError('wxauto requires expectedAccountName (local account nickname)')
    return Config(account, driver, (base / data.get('stateDir', 'state')).resolve(),
                  secret('tokenFile'), secret('inboundTokenFile', any(c.mode == 'draft' for c in contacts)),
                  backend, tuple(contacts), port, float(interval), sending, account_name,
                  data.get('expectedVersion', '3.9.12.55'))
