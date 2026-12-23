"""Stand-in for the ESP32-CAM: GET /capture and GET /status on port 8080."""
import json
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PORT = 8080
IMAGE = Path(__file__).resolve().parent / "test.jpg"
STATUS = {"front_mm": 850, "up_mm": 1900, "tilt_deg": 4}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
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


if __name__ == "__main__":
    if not IMAGE.is_file():
        print(f"WARNING: {IMAGE} not found. /capture will return an error until you add it.")
    print(f"Mock ESP32 listening on 0.0.0.0:{PORT}. Press Ctrl+C to stop.")
    try:
        ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
    except KeyboardInterrupt:
        print("Stopped.")
