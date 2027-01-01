"""Sharded, atomic, per-owner opaque blob storage for Strata Contract A.1.

Disk layout:
    <STORAGE_ROOT>/sandbox_blobs/<sha256(owner_id)>/<id[0:2]>/<id[2:4]>/<id>

Blobs are written to a temp file with mode 0o600 and committed via os.replace.
No cross-owner deduplication is ever performed.
"""

from __future__ import annotations

import hashlib
import os
import re
import uuid
from collections.abc import AsyncIterator
from pathlib import Path

import aiofiles

from app.core.config import settings
from app.services.storage_service import SecurityViolationError, get_storage_root

BLOB_ID_RE = re.compile(r"^[0-9a-f]{64}$")
BLOB_CHUNK_SIZE = 64 * 1024


def get_blobs_root() -> Path:
    root = get_storage_root()
    blobs_root = (root / "sandbox_blobs").resolve()
    if not blobs_root.is_relative_to(root):
        raise SecurityViolationError("sandbox_blobs root escaped the vault")
    blobs_root.mkdir(parents=True, exist_ok=True, mode=0o750)
    return blobs_root


def owner_shard_hash(owner_id: str) -> str:
    return hashlib.sha256(owner_id.encode("utf-8")).hexdigest()


def relative_blob_path(owner_id: str, blob_id: str) -> str:
    if not BLOB_ID_RE.fullmatch(blob_id):
        raise ValueError("Invalid blob_id: must be 64-character lowercase hex")
    owner_hash = owner_shard_hash(owner_id)
    return f"sandbox_blobs/{owner_hash}/{blob_id[:2]}/{blob_id[2:4]}/{blob_id}"


def resolve_blob_path(owner_id: str, blob_id: str) -> tuple[Path, str]:
    rel = relative_blob_path(owner_id, blob_id)
    storage_root = get_storage_root()
    blobs_root = get_blobs_root()
    target = (storage_root / rel).resolve()
    if not target.is_relative_to(blobs_root):
        raise SecurityViolationError("Blob path escaped sandbox_blobs root")
    return target, rel


def create_temp_blob_path(target: Path) -> Path:
    target.parent.mkdir(parents=True, exist_ok=True, mode=0o750)
    return target.with_name(f".{target.name}.{uuid.uuid4().hex}.part")


def commit_temp_blob(temp_path: Path, target_path: Path) -> None:
    os.chmod(temp_path, 0o600)
    os.replace(temp_path, target_path)
    os.chmod(target_path, 0o600)


def delete_blob_file(relative_path: str) -> None:
    storage_root = get_storage_root()
    blobs_root = get_blobs_root()
    target = (storage_root / relative_path).resolve()
    if not target.is_relative_to(blobs_root):
        raise SecurityViolationError("Blob delete path escaped sandbox_blobs root")
    target.unlink(missing_ok=True)


def iter_blob_file(path: Path) -> AsyncIterator[bytes]:
    async def _gen() -> AsyncIterator[bytes]:
        async with aiofiles.open(path, "rb") as handle:
            while chunk := await handle.read(BLOB_CHUNK_SIZE):
                yield chunk

    return _gen()


def blob_max_bytes() -> int:
    return settings.SANDBOX_BLOB_MAX_BYTES
