#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["tidalapi==0.9.0", "segno==1.6.6", "cryptography==47.0.0"]
# ///
"""One-time, local TIDAL sign-in for Ebb. The computer can disconnect after pairing."""
import argparse
import base64
import ipaddress
import json
import logging
import secrets
import socket
import sys
import time
from http.server import BaseHTTPRequestHandler, HTTPServer

import segno
import tidalapi
from cryptography.hazmat.primitives.ciphers.aead import AESGCM


def lan_address():
    # UDP connect chooses an interface without sending a packet.
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.connect(("1.1.1.1", 443))
        return sock.getsockname()[0]


def seal(session, address):
    key = AESGCM.generate_key(bit_length=256)
    nonce = secrets.token_bytes(12)
    secret = base64.urlsafe_b64encode(key).decode("ascii").rstrip("=")
    payload = json.dumps({
        "userId": str(session.user.id), "country": session.country_code,
        "clientId": session.config.client_id, "access": session.access_token,
        "refresh": session.refresh_token, "expires": int(session.expiry_time.timestamp()),
    }).encode()
    return f"{address}#{secret}", nonce + AESGCM(key).encrypt(nonce, payload, address.encode())


def pair(session, host):
    path = "/" + secrets.token_hex(12)
    delivered = False

    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *_):
            pass

        def setup(self):
            self.request.settimeout(4)
            super().setup()

        def do_GET(self):
            nonlocal delivered
            if self.path != path:
                self.send_error(404)
                return
            self.send_response(200)
            self.send_header("Content-Type", "application/octet-stream")
            self.send_header("Content-Length", str(len(encrypted)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(encrypted)
            delivered = True

    with HTTPServer((host, 0), Handler) as server:
        server.timeout = 1
        address = f"ebb://{host}:{server.server_port}{path}"
        code, encrypted = seal(session, address)
        print("On your phone, open Ebb → Sign in → Scan pairing code.")
        print("Keep this code private. It expires in three minutes.")
        # Segno's compact renderer draws white modules as block characters.
        # Set both colors so light terminal themes also give a dark-on-white QR.
        tty = sys.stdout.isatty()
        if tty:
            print("\033[97;40m", end="")
        try:
            segno.make_qr(code, error="m").terminal(compact=True, border=4)
        finally:
            print("\033[0m" if tty else "", end="", flush=True)
        deadline = time.monotonic() + 180
        while not delivered and time.monotonic() < deadline:
            server.handle_request()
    if not delivered:
        raise SystemExit("Code expired. Check Wi-Fi and firewall settings, then run again.")
    print("Transfer complete. Check the phone for confirmation.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", help="This computer's Wi-Fi IPv4 address if auto-detection selects a VPN")
    args = parser.parse_args()
    host = args.host or lan_address()
    if not any(ipaddress.IPv4Address(host) in ipaddress.ip_network(net)
               for net in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16")):
        raise SystemExit("Connect to a private Wi-Fi network or specify --host with its LAN address.")
    logging.disable(logging.CRITICAL)
    session = tidalapi.Session()
    print("Sign in on TIDAL's website with your subscription.")
    session.login_oauth_simple()
    if not session.check_login() or not session.refresh_token or not session.expiry_time:
        raise SystemExit("TIDAL did not return a usable session. Check your subscription.")
    pair(session, host)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        raise SystemExit("Stopped.")
    except Exception as exc:
        # Never include response bodies or tokens in diagnostic output.
        raise SystemExit(f"Could not pair ({type(exc).__name__}). Check your connection and try again.") from None
