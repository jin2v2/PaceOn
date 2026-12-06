"""Small storage abstraction. Atomic, no-overwrite file publication is required."""

import hashlib
import os
import uuid
from pathlib import Path, PurePosixPath
from urllib.parse import quote, urlparse

import requests


def safe_relative(path: str) -> str:
    parsed = PurePosixPath(path)
    if not path or parsed.is_absolute() or ".." in parsed.parts or "\\" in path:
        raise ValueError("Unsafe lake-relative path")
    return str(parsed)


class LocalStore:
    """Filesystem test backend; does not simulate Kafka or HDFS."""

    def __init__(self, root):
        self.root = Path(root).resolve()
        self.root.mkdir(parents=True, exist_ok=True)

    def _path(self, path):
        relative = PurePosixPath(safe_relative(path))
        target = self.root.joinpath(*relative.parts)
        # Resolve the directory chain to reject an escaping directory symlink.
        # Do not resolve the leaf: on Windows an atomic hard-link publication can
        # make Path.resolve() observe a transient file identity under contention.
        parent = target.parent.resolve()
        if not parent.is_relative_to(self.root):
            raise ValueError("Path escaped lake root")
        target = parent / target.name
        if target.is_symlink():
            raise ValueError("Path escaped lake root")
        return target

    def read(self, path):
        return self._path(path).read_bytes()

    def read_range(self, path, offset, length):
        if offset < 0 or length < 0:
            raise ValueError("Invalid file range")
        with self._path(path).open("rb") as file:
            file.seek(offset)
            return file.read(length)

    def file_status(self, path):
        status = self._path(path).stat()
        return {"bytes": status.st_size, "modification_time_ms": status.st_mtime_ns // 1_000_000}

    def checksum(self, path):
        digest = hashlib.sha256()
        with self._path(path).open("rb") as file:
            for chunk in iter(lambda: file.read(1024 * 1024), b""):
                digest.update(chunk)
        return {"algorithm": "SHA-256", "value": digest.hexdigest()}

    def list(self, path):
        target = self._path(path)
        if not target.exists():
            return []
        return sorted(p.name for p in target.iterdir() if p.is_file())

    def publish(self, path, data):
        target = self._path(path)
        target.parent.mkdir(parents=True, exist_ok=True)
        temp = target.with_name(target.name + "." + uuid.uuid4().hex + ".tmp")
        try:
            with temp.open("xb") as file:
                file.write(data)
                file.flush()
                os.fsync(file.fileno())
            try:
                os.link(temp, target)  # Atomic create-if-absent, never expose an incomplete JSON.
            except FileExistsError:
                return False
            return True
        finally:
            temp.unlink(missing_ok=True)


class WebHDFSStore:
    """Development WebHDFS client; use only on a trusted, isolated network."""

    def __init__(self, endpoint, root="/paceon/raw-v1", user="hadoop", timeout=20):
        if urlparse(endpoint).scheme not in ("http", "https"):
            raise ValueError("WebHDFS endpoint must use HTTP(S)")
        if not root.startswith("/") or ".." in PurePosixPath(root).parts:
            raise ValueError("Invalid HDFS root")
        self.endpoint = endpoint.rstrip("/")
        self.root = root.rstrip("/")
        self.user = user
        self.timeout = timeout
        self.session = requests.Session()

    def _absolute(self, path):
        return self.root + "/" + safe_relative(path)

    def _request(self, method, path, op, **kwargs):
        params = {"op": op, "user.name": self.user, **kwargs.pop("params", {})}
        return self.session.request(method, self.endpoint + "/webhdfs/v1" + quote(self._absolute(path), safe="/"),
                                    params=params, timeout=self.timeout, **kwargs)

    def read(self, path):
        response = self._request("GET", path, "OPEN")
        if response.status_code == 404:
            raise FileNotFoundError(path)
        response.raise_for_status()
        return response.content

    def read_range(self, path, offset, length):
        if offset < 0 or length < 0:
            raise ValueError("Invalid file range")
        response = self._request("GET", path, "OPEN", params={"offset": str(offset), "length": str(length)})
        if response.status_code == 404:
            raise FileNotFoundError(path)
        response.raise_for_status()
        if len(response.content) > length:
            raise OSError("WebHDFS range exceeded requested length")
        return response.content

    def file_status(self, path):
        response = self._request("GET", path, "GETFILESTATUS")
        if response.status_code == 404:
            raise FileNotFoundError(path)
        response.raise_for_status()
        status = response.json().get("FileStatus", {})
        if status.get("type") != "FILE" or type(status.get("length")) is not int:
            raise OSError("Invalid WebHDFS file status")
        return {"bytes": status["length"], "modification_time_ms": status.get("modificationTime")}

    def checksum(self, path):
        response = self._request("GET", path, "GETFILECHECKSUM")
        if response.status_code == 404:
            raise FileNotFoundError(path)
        response.raise_for_status()
        checksum = response.json().get("FileChecksum", {})
        algorithm, value = checksum.get("algorithm"), checksum.get("bytes")
        if not isinstance(algorithm, str) or not algorithm or not isinstance(value, str) or not value:
            raise OSError("Invalid WebHDFS checksum")
        return {"algorithm": algorithm, "value": value}

    def list(self, path):
        response = self._request("GET", path, "LISTSTATUS")
        if response.status_code == 404:
            return []
        response.raise_for_status()
        return sorted(s["pathSuffix"] for s in response.json()["FileStatuses"]["FileStatus"] if s["type"] == "FILE")

    def publish(self, path, data):
        parent = str(PurePosixPath(safe_relative(path)).parent)
        response = self._request("PUT", parent, "MKDIRS")
        response.raise_for_status()
        if not response.json()["boolean"]:
            raise OSError("HDFS mkdir failed")
        temp = path + "." + uuid.uuid4().hex + ".tmp"
        # Two-step CREATE: only send the body to the selected DataNode.
        response = self._request("PUT", temp, "CREATE", params={"overwrite": "false"}, allow_redirects=False)
        if response.status_code != 307:
            response.raise_for_status()
            raise OSError("WebHDFS CREATE must redirect to DataNode")
        response = self.session.put(response.headers["Location"], data=data, timeout=self.timeout,
                                    headers={"Content-Type": "application/octet-stream"})
        response.raise_for_status()
        try:
            response = self._request("PUT", temp, "RENAME", params={"destination": self._absolute(path)})
            response.raise_for_status()
            if response.json()["boolean"]:
                return True
            # Existing destination must be a file. Never overwrite its committed contents.
            self.read(path)
            return False
        finally:
            # Clean only this unique temporary file; never recursively delete data.
            response = self._request("DELETE", temp, "DELETE", params={"recursive": "false"})
            response.raise_for_status()
