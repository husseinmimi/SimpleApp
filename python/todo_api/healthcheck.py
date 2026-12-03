"""Health probe for the running service.

    python -m todo_api.healthcheck

Requests GET /healthz on 127.0.0.1:$APP_PORT and exits 0 when the answer is
200, otherwise 1. It needs nothing but the Python standard library, so it
works in images that ship neither curl nor wget.
"""

import os
import sys
import urllib.error
import urllib.request


def main() -> int:
    url = f"http://127.0.0.1:{os.environ.get('APP_PORT') or '8080'}/healthz"
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # never go through a proxy
    try:
        with opener.open(url, timeout=3) as response:
            if response.status == 200:
                return 0
            print(f"unhealthy: {url} answered {response.status}", file=sys.stderr)
    except urllib.error.HTTPError as exc:
        print(f"unhealthy: {url} answered {exc.code}", file=sys.stderr)
    except OSError as exc:
        print(f"unhealthy: {url}: {exc}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
