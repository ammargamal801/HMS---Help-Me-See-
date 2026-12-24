"""Tests for the mock server's X-HMS-Key check. Run: python test_mock_auth.py
Uses a throwaway key made at run time; no real key is read or written."""
import json
import os
import secrets
import socket
import subprocess
import sys
import tempfile
import time
import unittest
import urllib.error
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
EXPECTED_STATUS = {"front_mm": 850, "up_mm": 1900, "tilt_deg": 4}


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


def start(env_extra):
    env = {k: v for k, v in os.environ.items() if k not in ("HMS_KEY", "HMS_LOCAL_PROPERTIES")}
    env.update(env_extra)
    return subprocess.Popen([sys.executable, str(HERE / "mock_esp32.py")], env=env,
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)


def get(port, path, key=None, raw_headers=None):
    request = urllib.request.Request(f"http://127.0.0.1:{port}{path}")
    if key is not None:
        request.add_header("X-HMS-Key", key)
    try:
        with urllib.request.urlopen(request, timeout=5) as r:
            return r.status, r.headers.get("Content-Type"), r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.headers.get("Content-Type"), e.read()


class MockAuthTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.key = secrets.token_hex(16)
        cls.port = free_port()
        cls.server = start({"HMS_KEY": cls.key, "HMS_MOCK_PORT": str(cls.port)})
        for _ in range(50):
            try:
                socket.create_connection(("127.0.0.1", cls.port), 0.2).close()
                return
            except OSError:
                time.sleep(0.1)
        raise RuntimeError("mock did not start")

    @classmethod
    def tearDownClass(cls):
        cls.server.terminate()
        output = cls.server.communicate(timeout=5)[0]
        assert cls.key not in output, "the key was printed"

    def test_valid_key(self):
        code, kind, body = get(self.port, "/capture", self.key)
        self.assertEqual((code, kind), (200, "image/jpeg"))
        self.assertEqual(body[:2], b"\xff\xd8")
        code, kind, body = get(self.port, "/status", self.key)
        self.assertEqual((code, kind), (200, "application/json"))
        self.assertEqual(json.loads(body), EXPECTED_STATUS)

    def test_missing_key(self):
        for path in ("/capture", "/status", "/nope"):
            self.assertEqual(get(self.port, path)[0], 401, path)

    def test_wrong_keys(self):
        for wrong in ("wrong", self.key[:-1], self.key + "x", self.key.upper(), " ", self.key[::-1]):
            for path in ("/capture", "/status"):
                self.assertEqual(get(self.port, path, wrong)[0], 401, (path, "wrong key"))

    def test_unknown_route_with_valid_key(self):
        self.assertEqual(get(self.port, "/nope", self.key)[0], 404)

    def test_rejection_does_not_echo_key(self):
        self.assertNotIn(self.key.encode(), get(self.port, "/capture", "wrong")[2])


class StartupTest(unittest.TestCase):
    def run_mock(self, env):
        process = start(env)
        try:
            code = process.wait(timeout=5)
            output = process.stdout.read()
            process.stdout.close()
            return code, output
        except subprocess.TimeoutExpired:
            process.kill()
            process.communicate()
            return None, ""

    def test_refuses_to_start_without_key(self):
        missing = str(Path(tempfile.gettempdir()) / "no-such-local.properties")
        code, output = self.run_mock({"HMS_LOCAL_PROPERTIES": missing})
        self.assertEqual(code, 2)
        self.assertIn("hms.device.key", output)

    def test_reads_key_from_local_properties(self):
        key = secrets.token_hex(8)
        port = free_port()
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "local.properties"
            path.write_text(f"sdk.dir=C\\:\\\\sdk\n# comment\nhms.device.key={key}\n", encoding="utf-8")
            process = start({"HMS_LOCAL_PROPERTIES": str(path), "HMS_MOCK_PORT": str(port)})
            try:
                for _ in range(50):
                    try:
                        socket.create_connection(("127.0.0.1", port), 0.2).close()
                        break
                    except OSError:
                        time.sleep(0.1)
                self.assertEqual(get(port, "/status", key)[0], 200)
                self.assertEqual(get(port, "/status", "other")[0], 401)
            finally:
                process.terminate()
                process.communicate(timeout=5)

    def test_rejects_key_with_spaces(self):
        code, _ = self.run_mock({"HMS_KEY": "has space", "HMS_LOCAL_PROPERTIES": "x"})
        self.assertEqual(code, 2)


if __name__ == "__main__":
    unittest.main(verbosity=2)
