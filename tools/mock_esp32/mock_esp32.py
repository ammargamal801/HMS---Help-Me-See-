"""Stand-in for the ESP32-CAM: GET /capture and GET /status, protected by X-HMS-Key.

The key is never stored in this file. It is read from, in this order:
  1. the HMS_KEY environment variable, or
  2. hms.device.key in the project's local.properties (the same line the Android build uses).
The server refuses to start without a key, and rejects any request whose X-HMS-Key header is
missing or different with HTTP 401.
"""
import hmac
import json
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent
PORT = int(os.environ.get("HMS_MOCK_PORT", "8080"))
IMAGE = HERE / "test.jpg"
STATUS = {"front_mm": 850, "up_mm": 1900, "tilt_deg": 4}
HEADER = "X-HMS-Key"
PROPERTY = "hms.device.key"


def properties_path():
    return Path(os.environ.get("HMS_LOCAL_PROPERTIES") or HERE.parents[1] / "local.properties")


def load_key():
    """Returns (key, where it came from), or (None, None)."""
    key = os.environ.get("HMS_KEY", "").strip()
    if key:
        return key, "the HMS_KEY environment variable"
    path = properties_path()
    if path.is_file():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if not line or line[0] in "#!" or "=" not in line:
                continue
            name, value = line.split("=", 1)
            if name.strip() == PROPERTY and value.strip():
                return value.strip(), str(path.name)
    return None, None


def valid_key(key):
    return bool(key) and all(0x21 <= ord(c) <= 0x7E for c in key)


class Handler(BaseHTTPRequestHandler):
    key = b""  # set in main(); never printed

    def do_GET(self):
        supplied = self.headers.get(HEADER)
        if supplied is None or not hmac.compare_digest(supplied.encode("utf-8"), self.key):
            self.reply(401, "text/plain", b"Missing or invalid X-HMS-Key")
            return
        if self.path == "/capture":
            try:
                body = IMAGE.read_bytes()  # read every time, so the picture can be swapped
            except OSError:
                self.reply(500, "text/plain", f"Missing image: put test.jpg at {IMAGE}".encode())
                return
            self.reply(200, "image/jpeg", body)
        elif self.path == "/status":
            self.reply(200, "application/json", json.dumps(STATUS).encode())
        else:
            self.reply(404, "text/plain", b"Unknown endpoint")

    def reply(self, code, content_type, body):
        self.send_response(code)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def main():
    key, source = load_key()
    if key is None:
        print("ERROR: no device key. Add this line to local.properties in the project root:\n"
              f"    {PROPERTY}=YOUR_KEY\n"
              "or set the HMS_KEY environment variable, then start the server again.")
        return 2
    if not valid_key(key):
        print("ERROR: the key must be printable ASCII without spaces.")
        return 2
    Handler.key = key.encode("utf-8")
    if not IMAGE.is_file():
        print(f"WARNING: {IMAGE} not found. /capture will return an error until you add it.")
    print(f"Mock ESP32 on 0.0.0.0:{PORT}, requiring {HEADER} (key from {source}). Ctrl+C stops it.")
    try:
        ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        print("Stopped.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
