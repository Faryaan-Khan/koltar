"""Run the gateway: ``python -m mu_gateway``. Settings come from environment variables."""

from __future__ import annotations

import logging
import signal
import sys
import threading

from .app import Gateway, make_server
from .config import Settings


def main() -> int:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    settings = Settings.from_env()
    gateway = Gateway(settings)
    server = make_server(gateway)
    gateway.start()

    def shutdown(*_: object) -> None:
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, shutdown)
    signal.signal(signal.SIGINT, shutdown)
    logging.getLogger("mu_gateway").info("listening on %s:%d", settings.host, settings.port)
    try:
        server.serve_forever()
    finally:
        gateway.stop()
        server.server_close()
    return 0


if __name__ == "__main__":
    sys.exit(main())
