"""ORM models for Zero-Knowledge Vault Bootstraps and Encrypted Blobs."""

from __future__ import annotations

import uuid
from datetime import datetime
from typing import Any

from sqlalchemy import (
    BigInteger,
    DateTime,
    ForeignKey,
    Index,
    Integer,
    JSON,
    String,
    Text,
    UniqueConstraint,
    Uuid,
)
from sqlalchemy.dialects.postgresql import JSONB
from sqlalchemy.orm import Mapped, mapped_column

from app.db.base import Base
from app.models.user import utcnow

JSONType = JSON().with_variant(JSONB(), "postgresql")


class UserVaultBootstrap(Base):
    __tablename__ = "user_vault_bootstraps"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), unique=True, index=True, nullable=False
    )
    vault_id: Mapped[str] = mapped_column(String(128), nullable=False)
    schema_version: Mapped[int] = mapped_column(Integer, nullable=False, default=2)
    kdf_json: Mapped[dict[str, Any]] = mapped_column(JSONType, nullable=False)
    kdf_salt: Mapped[str] = mapped_column(String(128), nullable=False)
    recovery_salt: Mapped[str] = mapped_column(String(128), nullable=False)
    recovery_fingerprint: Mapped[str] = mapped_column(String(32), nullable=False, default="")
    wrapped_dek: Mapped[str] = mapped_column(Text, nullable=False)
    wrapped_dek_nonce: Mapped[str] = mapped_column(String(64), nullable=False, default="")
    recovery_wrapped_dek: Mapped[str] = mapped_column(Text, nullable=False)
    recovery_nonce: Mapped[str] = mapped_column(String(64), nullable=False, default="")
    enc_public_key_json: Mapped[dict[str, Any]] = mapped_column(JSONType, nullable=False)
    sign_public_key_json: Mapped[dict[str, Any]] = mapped_column(JSONType, nullable=False)
    wrapped_key_bundle: Mapped[str] = mapped_column(Text, nullable=False)
    wrapped_key_bundle_nonce: Mapped[str] = mapped_column(String(64), nullable=False, default="")
    verifier_envelope_json: Mapped[dict[str, Any] | None] = mapped_column(JSONType, nullable=True)
    etag: Mapped[str] = mapped_column(String(64), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utcnow, onupdate=utcnow, nullable=False
    )


class UserZkBlob(Base):
    __tablename__ = "user_zk_blobs"
    __table_args__ = (
        UniqueConstraint("user_id", "blob_id", name="uq_user_zk_blob_user_blob"),
        Index("ix_user_zk_blobs_user_data_type", "user_id", "data_type"),
    )

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True, default=uuid.uuid4)
    user_id: Mapped[uuid.UUID] = mapped_column(
        Uuid, ForeignKey("users.id", ondelete="CASCADE"), index=True, nullable=False
    )
    blob_id: Mapped[str] = mapped_column(String(160), nullable=False)
    data_type: Mapped[str] = mapped_column(String(32), nullable=False)
    blob_kind: Mapped[str] = mapped_column(String(16), nullable=False)
    ciphertext_sha256: Mapped[str] = mapped_column(String(64), nullable=False)
    etag: Mapped[str] = mapped_column(String(64), nullable=False)
    size_bytes: Mapped[int] = mapped_column(BigInteger, nullable=False)
    storage_path: Mapped[str] = mapped_column(String(255), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(
        DateTime(timezone=True), default=utcnow, onupdate=utcnow, nullable=False
    )
