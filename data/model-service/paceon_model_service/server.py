"""Internal model HTTP adapter. Remote binding requires service authentication."""

import argparse
import json
import hmac
import ipaddress
import os
import threading
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from paceon_contracts.app_result import validate_event
from paceon_contracts.summary import canonical, decode, sha256
from running_model.summary import SUMMARY_VERSION, SummaryInput, analyze_summary
from .raw_analysis import RAW_ENDPOINT, MAX_RAW_REQUEST_BYTES, analyze_raw_request
from .service_analysis import SERVICE_ENDPOINT, MAX_SERVICE_BYTES, ADAPTER_VERSION, analyze_service_request
from running_model.versioning import ALGO_VERSION, config_hash
from .prescription_api import (PRESCRIPTION_ENDPOINT, HEALTH_ENDPOINT, MAX_PRESCRIPTION_BYTES,
                               ModelApiError, build_prescription)

ENDPOINT = "/internal/v1/summary-analysis"
MAX_REQUEST_BYTES = 2_000_000


def analyze_request(body: bytes) -> bytes:
    if not 0 < len(body) <= MAX_REQUEST_BYTES:
        raise ValueError("Invalid request size")
    request = decode(body)
    if not isinstance(request, dict) or set(request) != {
        "protocol_version", "input_kind", "run_id", "user_id", "input_revision",
        "session_uuid", "run_session_id", "summary_user_id", "payload_sha256", "payload_json",
    }:
        raise ValueError("Invalid internal request fields")
    if type(request["protocol_version"]) is not int or request["protocol_version"] != 1:
        raise ValueError("Unsupported protocol")
    if request["input_kind"] != "APP_SUMMARY_V2":
        raise ValueError("Unsupported input kind")
    for field in ("run_id", "user_id", "payload_json"):
        if not isinstance(request[field], str) or not request[field].strip():
            raise ValueError("Invalid request string")
    raw = request["payload_json"].encode("utf-8")
    if len(raw) > 900_000 or sha256(raw) != request["payload_sha256"]:
        raise ValueError("Payload checksum mismatch")
    event = validate_event(decode(raw))
    for field, expected in (("input_revision", event["revision"]),
                            ("run_session_id", event["session"]["id"]),
                            ("summary_user_id", event["session"]["user_id"])):
        if type(request[field]) is not int or request[field] != expected:
            raise ValueError("Identity/revision mismatch")
    if request["session_uuid"] != event["session"]["session_uuid"]:
        raise ValueError("Session mismatch")
    app = event["app_result"]
    pace = app["averagePaceMillisPerKilometer"]
    report = analyze_summary(SummaryInput(
        app["distanceMeters"], app["activeDurationSeconds"], app["averageHeartRateBpm"],
        app["averageSpeedMetersPerSecond"], None if pace is None else pace / 1000,
    ))
    return canonical({
        "protocol_version": 1, "input_kind": "APP_SUMMARY_V2",
        "request_sha256": sha256(body), "run_id": request["run_id"],
        "user_id": request["user_id"], "input_revision": request["input_revision"],
        "payload_sha256": request["payload_sha256"], "status": "SUMMARY_ONLY",
        "summary_version": SUMMARY_VERSION, "report": report,
    })


class Handler(BaseHTTPRequestHandler):
    # No request bodies, identities or model observations in access logs.
    def log_message(self, *_):
        pass

    def setup(self):
        super().setup()
        self.connection.settimeout(10)

    def reply(self, status, body):
        try:
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            # The caller may have reached its bounded timeout while calculation was finishing.
            # That disconnect is not a model failure and must not escape the request thread.
            return

    def api_error(self, status, code, message):
        self.reply(status, canonical({"error": {"code": code, "message": message}, "trace_id": str(uuid.uuid4())}))

    def authorize(self):
        token = getattr(self.server, "service_token", None)
        if not token:
            self.api_error(503, "MODEL_SERVICE_NOT_CONFIGURED", "Service authentication is not configured")
            return False
        headers = self.headers.get_all("Authorization", [])
        parts = headers[0].split(" ", 1) if len(headers) == 1 else []
        if (len(parts) != 2 or parts[0].lower() != "bearer"
                or not hmac.compare_digest(parts[1].encode("utf-8"), token.encode("utf-8"))):
            self.api_error(401, "INVALID_SERVICE_TOKEN", "A valid service token is required")
            return False
        return True

    def prescription(self):
        if not self.authorize():
            return
        slots = getattr(self.server, "calculation_slots", None)
        acquired = slots is None or slots.acquire(blocking=False)
        if not acquired:
            self.api_error(503, "MODEL_BUSY", "Model calculation capacity is busy; retry later")
            return
        try:
            lengths = self.headers.get_all("Content-Length", [])
            if len(lengths) != 1 or not lengths[0].isascii() or not lengths[0].isdigit():
                raise ValueError("Expected one content length")
            size = int(lengths[0])
            if self.headers.get("Transfer-Encoding") or not 0 < size <= MAX_PRESCRIPTION_BYTES:
                raise ValueError("Invalid request framing")
            if self.headers.get_content_type() != "application/json":
                raise ValueError("Expected JSON")
            body = self.rfile.read(size)
            if len(body) != size:
                raise ValueError("Incomplete body")
            result = build_prescription(decode(body))
            self.reply(200, canonical(result))
        except ModelApiError as exc:
            self.api_error(exc.status, exc.code, str(exc))
        except (ValueError, TypeError, OverflowError, RecursionError, TimeoutError):
            self.api_error(400, "INVALID_MODEL_INPUT", "Malformed prescription request")
        except Exception:
            self.api_error(503, "MODEL_UNAVAILABLE", "Model calculation is temporarily unavailable")
        finally:
            if slots is not None:
                slots.release()

    def do_POST(self):
        if self.path == PRESCRIPTION_ENDPOINT:
            self.prescription()
            return
        if getattr(self.server, "authenticate_all", False) and not self.authorize():
            return
        if self.path not in (ENDPOINT, RAW_ENDPOINT, SERVICE_ENDPOINT):
            self.reply(404, b'{"error":"unknown_endpoint"}')
            return
        raw = self.path == RAW_ENDPOINT
        service = self.path == SERVICE_ENDPOINT
        ceiling = MAX_SERVICE_BYTES if service else MAX_RAW_REQUEST_BYTES if raw else MAX_REQUEST_BYTES
        service_slots = getattr(self.server, "service_analysis_slots", None) if service else None
        acquired = False
        try:
            lengths = self.headers.get_all("Content-Length", [])
            if len(lengths) != 1 or not lengths[0].isascii() or not lengths[0].isdigit():
                raise ValueError("Expected content length")
            size = int(lengths[0])
            if self.headers.get("Transfer-Encoding") or not 0 < size <= ceiling:
                raise ValueError("Invalid request framing")
            if self.headers.get_content_type() != "application/json":
                raise ValueError("Expected JSON")
            body = self.rfile.read(size)
            if len(body) != size:
                raise ValueError("Incomplete body")
            acquired = service_slots is None or service_slots.acquire(blocking=False)
            if not acquired:
                self.api_error(503, "MODEL_BUSY", "Service analysis capacity is busy; retry later")
                return
            result = (analyze_service_request(body) if service else
                      analyze_raw_request(body) if raw else analyze_request(body))
        except (ValueError, TypeError, OverflowError, RecursionError, TimeoutError):
            self.reply(400, b'{"error":"invalid_raw_request"}' if raw else b'{"error":"invalid_summary_request"}')
            return
        except Exception:
            self.reply(500, b'{"error":"model_failure"}')
            return
        finally:
            if service_slots is not None and acquired:
                service_slots.release()
        self.reply(200, result)

    def do_GET(self):
        if self.path == HEALTH_ENDPOINT:
            if self.authorize():
                self.reply(200, canonical({"status": "UP", "model_loaded": True}))
            return
        if getattr(self.server, "authenticate_all", False) and not self.authorize():
            return
        if self.path != "/internal/v3/model-info":
            self.reply(404, b'{"error":"unknown_endpoint"}')
            return
        self.reply(200, canonical({"adapter_version": ADAPTER_VERSION, "algo_version": ALGO_VERSION,
                                   "config_hash": config_hash()}))


def create_server(host="127.0.0.1", port=8091, service_token=None, service_analysis_slots=1):
    loopback = host == "localhost" or ipaddress.ip_address(host).is_loopback
    if service_token is not None and (len(service_token) < 32 or not service_token.isascii()
                                      or any(c.isspace() for c in service_token)):
        raise ValueError("Service token must contain at least 32 non-whitespace ASCII characters")
    if not loopback and not service_token:
        raise ValueError("Remote binding requires PACEON_MODEL_SERVICE_TOKEN")
    if type(service_analysis_slots) is not int or not 1 <= service_analysis_slots <= 4:
        raise ValueError("Service analysis slots must be an integer between 1 and 4")
    server = ThreadingHTTPServer((host, port), Handler)
    server.daemon_threads = True
    server.service_token = service_token
    server.authenticate_all = not loopback
    server.calculation_slots = threading.BoundedSemaphore(4)
    server.service_analysis_slots = threading.BoundedSemaphore(service_analysis_slots)
    return server


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8091)
    parser.add_argument("--host", default="127.0.0.1")
    args = parser.parse_args()
    slots = int(os.environ.get("PACEON_MODEL_SERVICE_ANALYSIS_SLOTS", "1"))
    with create_server(args.host, args.port, os.environ.get("PACEON_MODEL_SERVICE_TOKEN"), slots) as server:
        # Port 0 lets interoperability tests allocate an unused port safely.
        print(json.dumps({"port": server.server_port}), flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
