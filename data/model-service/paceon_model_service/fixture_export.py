"""Write only a sanitized HDFS-style fixture for Java/Python local interoperability."""

import argparse
from pathlib import Path

from paceon_contracts.summary import canonical
from paceon_hadoop.raw_lake import RawRunLake
from paceon_hadoop.storage import LocalStore

from .raw_fixture import request_fixture


def export(root: Path):
    if root.exists() and any(root.iterdir()):
        raise ValueError("Fixture output directory must be empty")
    root.mkdir(parents=True, exist_ok=True)
    request = request_fixture()
    lake = RawRunLake(LocalStore(root / "lake"))
    for event in request["batches"]:
        lake.ingest(event)
    batch_ids = [batch["batch_id"] for batch in request["batches"]]
    binding = {"run_id": request["run_id"], "user_id": request["user_id"],
               "run_session_id": request["run_session_id"], "input_revision": request["input_revision"],
               "processed_at": request["processed_at"],
               # Legacy binding property name; values are current backend batch IDs.
               "chunk_ids": batch_ids,
               "context": request["context"]}
    (root / "binding.json").write_bytes(canonical(binding))
    (root / "run.ended.json").write_bytes(canonical(request["ended"]))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("output", type=Path)
    export(parser.parse_args().output)


if __name__ == "__main__":
    main()
