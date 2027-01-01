import uuid
from datetime import datetime

from sqlalchemy import BigInteger, DateTime, Index, String, UniqueConstraint, Uuid
from sqlalchemy.orm import Mapped, mapped_column

from app.db.base import Base
from app.models.user import utcnow


class SandboxBlob(Base):
    """Opaque encrypted blob stored for Strata Contract A.1.

    Strictly partitioned per owner_id with ZERO cross-owner deduplication.
    """

    __tablename__ = "sandbox_blobs"
    __table_args__ = (
        UniqueConstraint("owner_id", "blob_id", name="uq_sandbox_blob_owner_blob"),
        Index("ix_sandbox_blobs_owner_id", "owner_id"),
    )

    id: Mapped[uuid.UUID] = mapped_column(Uuid(as_uuid=True), primary_key=True, default=uuid.uuid4)
    owner_id: Mapped[str] = mapped_column(String(128), nullable=False)
    blob_id: Mapped[str] = mapped_column(String(64), nullable=False)
    size_bytes: Mapped[int] = mapped_column(BigInteger, nullable=False)
    storage_path: Mapped[str] = mapped_column(String(255), nullable=False)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), default=utcnow, nullable=False)
