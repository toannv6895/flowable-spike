#!/usr/bin/env python3
"""Stub external service for manual Service Registry testing.

Run: python3 docs/stub_server.py   (listens on http://localhost:18080)
"""
import json
from http.server import BaseHTTPRequestHandler, HTTPServer


class Handler(BaseHTTPRequestHandler):
    def _send(self, status, payload):
        body = json.dumps(payload).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        print(f"GET {self.path} auth={self.headers.get('Authorization')}")
        if self.path == "/customers/C-100":
            self._send(200, {"name": "Acme Ltd", "risk": {"tier": "HIGH", "score": 87}, "nickname": None})
        elif self.path == "/customers/C-200":
            self._send(200, {"name": "Beta GmbH", "risk": {"tier": "LOW", "score": 12}})
        elif self.path.startswith("/customers/search"):
            self._send(200, {"items": [{"id": "C-1", "name": "Acme Ltd"}, {"id": "C-2", "name": "Beta GmbH"}]})
        else:
            self._send(404, {"error": "not found"})

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length).decode() if length else ""
        print(f"POST {self.path} auth={self.headers.get('Authorization')} body={body}")
        if self.path == "/oauth/token":
            self._send(200, {"access_token": "oauth-token-789", "token_type": "Bearer", "expires_in": 3600})
        elif self.path == "/orders":
            self._send(201, {"orderId": "ORD-1", "status": "CREATED"})
        elif self.path == "/fail":
            self._send(422, {"reason": "insufficient funds"})
        else:
            self._send(404, {"error": "not found"})

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    print("Stub service listening on http://localhost:18080")
    HTTPServer(("127.0.0.1", 18080), Handler).serve_forever()
