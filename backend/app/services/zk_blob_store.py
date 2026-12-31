"""Sharded, atomic, per-user opaque Zero-Knowledge blob storage (`/api/v1/blobs/*`).

Disk layout:
    <STORAGE_ROOT>/zk_blobs/<sha256(user_id)>/<sha256(blob_id)[:2]>/<sha256(blob_id)>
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

ZK_BLOB_ID_RE = re.compile(
    r"^(cal|mem|sbd|gal|cnt|sms|call|bmk|ai)/(manifest|rec_[0-9a-f]{32}|chunk_[0-9a-f]{24}_[0-9]+)\.enc$"
)
ZK_BLOB_CHUNK_SIZE = 64 * 1024


def validate_zk_blob_id(blob_id: str) -> bool:
    if not blob_id or "\\" in blob_id or ".." in blob_id or blob_id.startswith("/"):
        return False
    return ZK_BLOB_ID_RE.fullmatch(blob_id) is not None


def get_zk_blobs_root() -> Path:
    root = get_storage_root()
    zk_root = (root / "zk_blobs").resolve()
    if not zk_root.is_relative_to(root):
        raise SecurityViolationError("zk_blobs root escaped the vault")
    zk_root.mkdir(parents=True, exist_ok=True, mode=0o750)
    return zk_root


def relative_zk_blob_path(user_id: uuid.UUID, blob_id: str) -> str:
    if not validate_zk_blob_id(blob_id):
        raise ValueError("Invalid ZK blob_id format")
    user_hash = hashlib.sha256(str(user_id).encode("utf-8")).hexdigest()
    blob_hash = hashlib.sha256(blob_id.encode("utf-8")).hexdigest()
    return f"zk_blobs/{user_hash}/{blob_hash[:2]}/{blob_hash}"


def resolve_zk_blob_path(user_id: uuid.UUID, blob_id: str) -> tuple[Path, str]:
    rel = relative_zk_blob_path(user_id, blob_id)
    storage_root = get_storage_root()
    zk_root = get_zk_blobs_root()
    target = (storage_root / rel).resolve()
    if not target.is_relative_to(zk_root):
        raise SecurityViolationError("ZK blob path escaped zk_blobs root")
    return target, rel


def create_temp_zk_blob_path(target: Path) -> Path:
    target.parent.mkdir(parents=True, exist_ok=True, mode=0o750)
    return target.with_name(f".{target.name}.{uuid.uuid4().hex}.part")


def commit_temp_zk_blob(temp_path: Path, target_path: Path) -> None:
    os.chmod(temp_path, 0o600)
    os.replace(temp_path, target_path)
    os.chmod(target_path, 0o600)


def delete_zk_blob_file(relative_path: str) -> None:
    storage_root = get_storage_root()
    zk_root = get_zk_blobs_root()
    target = (storage_root / relative_path).resolve()
    if not target.is_relative_to(zk_root):
        raise SecurityViolationError("ZK blob delete path escaped zk_blobs root")
    target.unlink(missing_ok=True)


def iter_zk_blob_file(path: Path) -> AsyncIterator[bytes]:
    async def _gen() -> AsyncIterator[bytes]:
        async with aiofiles.open(path, "rb") as handle:
            while chunk := await handle.read(ZK_BLOB_CHUNK_SIZE):
                yield chunk

    return _gen()


def zk_blob_max_bytes() -> int:
    return settings.ZK_BLOB_MAX_BYTES
