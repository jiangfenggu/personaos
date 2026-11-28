"""Authenticated loopback HTTP boundary; no browser CORS or arbitrary proxying."""
import hmac
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from urllib.parse import urlsplit, parse_qs


def create_server(gateway):
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            super().setup()
            self.connection.settimeout(15)

        def log_message(self, *_):
            pass  # Never log request bodies, chat text, credentials, or URL parameters.

        def respond(self, code, body):
            data = json.dumps(body, ensure_ascii=False).encode()
            self.send_response(code)
            self.send_header('Content-Type', 'application/json; charset=utf-8')
            self.send_header('Content-Length', str(len(data)))
            self.send_header('Cache-Control', 'no-store')
            self.send_header('X-Content-Type-Options', 'nosniff')
            self.end_headers()
            try:
                self.wfile.write(data)
            except (BrokenPipeError, ConnectionResetError):
                pass

        def authorize(self):
            port = self.server.server_address[1]
            if self.headers.get('Host') != f'127.0.0.1:{port}' or self.headers.get('Origin'):
                self.respond(403, {'code': 'LOCAL_CLIENT_REQUIRED'})
                return False
            token = self.headers.get('X-PersonaOS-Gateway-Token', '')
            if not hmac.compare_digest(token.encode(), gateway.config.token.encode()):
                self.respond(403, {'code': 'INVALID_GATEWAY_TOKEN'})
                return False
            return True

        def do_GET(self):
            if not self.authorize():
                return
            url = urlsplit(self.path)
            if url.path == '/status':
                self.respond(200, gateway.status())
            elif url.path == '/events':
                try:
                    query = parse_qs(url.query)
                    after, limit = int(query.get('after', ['0'])[0]), int(query.get('limit', ['50'])[0])
                    if after < 0 or not 1 <= limit <= 100:
                        raise ValueError()
                    items = gateway.store.events(after, limit)
                    self.respond(200, {'items': items, 'nextAfter': items[-1]['seq'] if items else after})
                except ValueError:
                    self.respond(400, {'code': 'INVALID_PAGE'})
            else:
                self.respond(404, {'code': 'NOT_FOUND'})

        def do_POST(self):
            if not self.authorize():
                return
            if self.path != '/send':
                self.respond(404, {'code': 'NOT_FOUND'})
                return
            try:
                length = int(self.headers.get('Content-Length', '0'))
                if (not 0 < length <= 40000 or self.headers.get('Transfer-Encoding')
                        or self.headers.get_content_type() != 'application/json'):
                    raise ValueError()
                body = json.loads(self.rfile.read(length))
            except (ValueError, UnicodeError, TimeoutError):
                self.respond(400, {'code': 'INVALID_BODY'})
                return
            try:
                code, result = gateway.submit_send(body)
            except Exception:
                code, result = 503, {'status': 'UNKNOWN', 'code': 'GATEWAY_STATE_UNAVAILABLE'}
            self.respond(code, result)

    return ThreadingHTTPServer(('127.0.0.1', gateway.config.port), Handler)
