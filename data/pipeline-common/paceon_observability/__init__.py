"""Process-local operational counters; logs contain no running/health payloads."""

from collections import Counter
from datetime import datetime, timezone
import json
import sys
from threading import Lock
from uuid import uuid4


class Reporter:
    def __init__(self, component, writer=None):
        self.component = component
        self.instance = uuid4().hex
        self.counts = Counter()
        self.writer = writer or (lambda line: print(line, file=sys.stderr, flush=True))
        self.lock = Lock()

    def emit(self, event, **details):
        # Telemetry must not turn a durable data success into an ingestion failure.
        with self.lock:
            self.counts[event] += 1
            record = {"kind": "pipeline_event", "component": self.component, "instance": self.instance,
                      "at": datetime.now(timezone.utc).isoformat(), "event": event,
                      "counters": dict(self.counts), "details": details}
            try:
                self.writer(json.dumps(record, ensure_ascii=False, allow_nan=False))
            except Exception:
                pass
