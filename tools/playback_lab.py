"""Loopback-only synthetic TV fixture. No provider, playlist or account inputs."""
import argparse
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = 48631
BASE = f"http://127.0.0.1:{PORT}"
CASES = ("Short", "Freeze", "Ended", "Leave", "Clean")
CHUNK = 188 * 100  # 100 ms at the test pattern's constant 1,504,000 bit/s


class Lab(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, data, kind):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path == "/lab.m3u":
            rows = ["#EXTM3U"]
            for case in CASES:
                rows.extend([f'#EXTINF:-1 group-title="Playback Lab",{case}',
                             f"{BASE}/{case}.ts"])
            return self.reply(("\n".join(rows) + "\n").encode(), "audio/x-mpegurl")
        if self.path == "/counts":
            with self.server.lock:
                data = json.dumps(self.server.counts).encode()
            return self.reply(data, "application/json")
        case = next((c for c in CASES if self.path == f"/{c}.ts"), None)
        if case is None:
            return self.send_error(404)
        with self.server.lock:
            self.server.counts[case] += 1
            attempt = self.server.counts[case]
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.end_headers()
        self.connection.settimeout(5)
        start = time.monotonic()
        try:
            with open(self.server.pattern, "rb") as stream:
                for tick in range(70 if case == "Ended" else 450):
                    if tick == 150 and attempt == 1:
                        start += {"Short": 3, "Freeze": 22, "Leave": 22}.get(case, 0)
                    time.sleep(max(0, start + tick / 10 - time.monotonic()))
                    data = stream.read(CHUNK)
                    if not data:
                        return
                    self.wfile.write(data)
        except (ConnectionError, TimeoutError):
            pass  # Expected when the player retires the first request.


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("pattern", help="45-second constant-rate generated MPEG-TS file")
    args = parser.parse_args()
    with ThreadingHTTPServer(("127.0.0.1", PORT), Lab) as server:
        server.counts = dict.fromkeys(CASES, 0)
        server.lock = threading.Lock()
        server.pattern = args.pattern
        server.serve_forever()
