# /// script
# requires-python = ">=3.11"
# dependencies = ["tidalapi==0.9.0", "segno==1.6.6", "cryptography==47.0.0"]
# ///
"""Exercise a complete one-use handoff with synthetic data on localhost."""
import base64
import http.client
import io
import json
import queue
import sys
import unittest
from concurrent.futures import ThreadPoolExecutor
from contextlib import redirect_stdout
from types import SimpleNamespace
from unittest.mock import patch
from urllib.parse import urlsplit

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

import pair


class PairTest(unittest.TestCase):
    def setUp(self):
        self.session = SimpleNamespace(
            user=SimpleNamespace(id=42), country_code="ES", config=SimpleNamespace(client_id="sample"),
            access_token="synthetic-access", refresh_token="synthetic-refresh",
            expiry_time=SimpleNamespace(timestamp=lambda: 4000000000),
        )

    def test_public_address_refused_before_login(self):
        with patch.object(sys, "argv", ["pair.py", "--host", "203.0.113.1"]), patch.object(pair.tidalapi, "Session") as auth:
            with self.assertRaisesRegex(SystemExit, "private Wi-Fi"):
                pair.main()
            auth.assert_not_called()

    def test_unclaimed_session_expires(self):
        with redirect_stdout(io.StringIO()), patch.object(pair.time, "monotonic", side_effect=[10, 190]):
            with self.assertRaisesRegex(SystemExit, "Code expired"):
                pair.pair(self.session, "127.0.0.1")

    def test_handoff(self):
        session = self.session
        codes = queue.Queue()

        def display(code, **_):
            codes.put(code)
            return SimpleNamespace(terminal=lambda **kwargs: None)

        with redirect_stdout(io.StringIO()), patch.object(pair.segno, "make_qr", display), ThreadPoolExecutor() as pool:
            result = pool.submit(pair.pair, session, "127.0.0.1")
            code = codes.get(timeout=5)
            self.assertNotIn(session.access_token, code)
            parsed = urlsplit(code)
            client = http.client.HTTPConnection(parsed.hostname, parsed.port, timeout=3)
            client.request("GET", "/")
            self.assertEqual(client.getresponse().status, 404)
            client.request("GET", parsed.path)
            response = client.getresponse()
            self.assertEqual(response.status, 200)
            encrypted = response.read()
            self.assertNotIn(session.access_token.encode(), encrypted)
            key = base64.urlsafe_b64decode(parsed.fragment + "=")
            plaintext = AESGCM(key).decrypt(encrypted[:12], encrypted[12:], code.split("#")[0].encode())
            self.assertEqual(json.loads(plaintext)["refresh"], session.refresh_token)
            result.result(timeout=5)
            client.close()
            with self.assertRaises(OSError):
                client.connect()


if __name__ == "__main__":
    unittest.main()
