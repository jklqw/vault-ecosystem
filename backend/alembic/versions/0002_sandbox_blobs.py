"""sandbox_blobs

Revision ID: 0002_sandbox_blobs
Revises: 0001_initial_schema
Create Date: 2026-12-25
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0002_sandbox_blobs"
down_revision: str | None = "0001_initial_schema"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "sandbox_blobs",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("owner_id", sa.String(length=128), nullable=False),
        sa.Column("blob_id", sa.String(length=64), nullable=False),
        sa.Column("size_bytes", sa.BigInteger(), nullable=False),
        sa.Column("storage_path", sa.String(length=255), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("owner_id", "blob_id", name="uq_sandbox_blob_owner_blob"),
    )
    op.create_index("ix_sandbox_blobs_owner_id", "sandbox_blobs", ["owner_id"], unique=False)


def downgrade() -> None:
    op.drop_index("ix_sandbox_blobs_owner_id", table_name="sandbox_blobs")
    op.drop_table("sandbox_blobs")
