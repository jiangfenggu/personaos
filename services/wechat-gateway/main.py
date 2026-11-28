"""Start, validate, or inspect a gateway without enabling sends implicitly."""
import argparse
import json
from pathlib import Path
import sys


def main(argv=None):
    parser = argparse.ArgumentParser(description='PersonaOS selected-conversation WeChat gateway')
    parser.add_argument('--version', action='version', version='wechat-gateway 0.1.0')
    parser.add_argument('command', choices=['check', 'serve', 'status', 'events'])
    parser.add_argument('--config', required=True, type=Path, help='local JSON configuration file')
    parser.add_argument('--after', type=int, default=0, help='event cursor (events only)')
    args = parser.parse_args(argv)
    from configuration import load_config
    try:
        config = load_config(args.config)
        if args.command == 'check':
            print(json.dumps({'valid': True, 'driver': config.driver, 'contacts': len(config.contacts),
                              'sendingEnabled': config.sending_enabled}))
            return 0
        if args.command in ('status', 'events'):
            from urllib.request import Request, build_opener, ProxyHandler
            from gateway import NoRedirect
            suffix = '/status' if args.command == 'status' else f'/events?after={args.after}'
            request = Request(f'http://127.0.0.1:{config.port}{suffix}',
                              headers={'X-PersonaOS-Gateway-Token': config.token})
            with build_opener(ProxyHandler({}), NoRedirect()).open(request, timeout=5) as response:
                print(response.read().decode('utf-8'))
            return 0
        from store import Store, process_lock
        from gateway import Gateway
        from server import create_server
        from driver import MockDriver
        if config.driver == 'wxauto':
            from wxauto_driver import WxAutoDriver
            driver = WxAutoDriver()
        else:
            driver = MockDriver()
        with process_lock(config.state_dir):
            store = Store(config.state_dir / 'gateway.sqlite3')
            gateway = Gateway(config, store, driver)
            server = create_server(gateway)
            try:
                gateway.start()
                print(json.dumps({'listening': f'127.0.0.1:{config.port}', 'driver': config.driver,
                                  'sendingEnabled': config.sending_enabled}), flush=True)
                server.serve_forever(poll_interval=0.2)
            except KeyboardInterrupt:
                pass
            finally:
                server.server_close()
                gateway.close()
                if any(t.is_alive() for t in gateway.threads):
                    print('GATEWAY_SHUTDOWN_PENDING: wait for the process to exit before restarting', file=sys.stderr)
                else:
                    store.close()
        return 0
    except Exception as error:
        # Third-party exceptions may contain private chat content. Do not print them.
        print(f'GATEWAY_FAILED: {type(error).__name__}; check configuration, port and Windows session', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
