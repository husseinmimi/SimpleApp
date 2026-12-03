"""Gunicorn settings for the todo API.

Start the service from this directory with:

    gunicorn --config gunicorn.conf.py
"""

import os

wsgi_app = "todo_api.wsgi:app"

# Listen on every interface: inside a container 127.0.0.1 is not reachable from outside.
bind = f"0.0.0.0:{os.environ.get('APP_PORT') or '8080'}"
workers = int(os.environ.get("WEB_CONCURRENCY") or 2)

# Import the application once in the master process, before forking the workers.
# Its start-up checks then run a single time and a failure stops gunicorn with exit code 1.
preload_app = True

accesslog = None  # requests are logged by the application itself (stdout)
errorlog = "-"  # gunicorn's own messages go to stderr

# Nothing below needs a writable disk, so the service also runs on a read-only root filesystem.
worker_tmp_dir = "/dev/shm" if os.path.isdir("/dev/shm") else None  # worker heartbeat files
control_socket_disable = True  # no ~/.gunicorn/gunicorn.ctl control socket
