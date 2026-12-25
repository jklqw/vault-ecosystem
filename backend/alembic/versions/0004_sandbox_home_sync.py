"""sandbox_home sync version and append-only change feed tables

Revision ID: 0004_sandbox_home_sync
Revises: 0003_sandbox_home_folder
Create Date: 2026-12-25
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0004_sandbox_home_sync"
down_revision: str | None = "0003_sandbox_home_folder"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.create_table(
        "sandbox_home_sync_versions",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("sandbox_id", sa.String(length=128), nullable=False),
        sa.Column("owner_id", sa.String(length=128), nullable=False),
        sa.Column("version", sa.BigInteger(), nullable=False, server_default="0"),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("sandbox_id"),
    )
    op.create_index(
        "ix_sandbox_home_sync_versions_sandbox_id",
        "sandbox_home_sync_versions",
        ["sandbox_id"],
        unique=True,
    )
    op.create_index(
        "ix_sandbox_home_sync_versions_owner_id",
        "sandbox_home_sync_versions",
        ["owner_id"],
        unique=False,
    )

    op.create_table(
        "sandbox_home_changes",
        sa.Column("seq", sa.Integer(), autoincrement=True, nullable=False),
        sa.Column("sandbox_id", sa.String(length=128), nullable=False),
        sa.Column("owner_id", sa.String(length=128), nullable=False),
        sa.Column("version", sa.BigInteger(), nullable=False),
        sa.Column("rel_path", sa.String(length=1024), nullable=False),
        sa.Column("op", sa.String(length=16), nullable=False),
        sa.Column("size_bytes", sa.BigInteger(), nullable=False, server_default="0"),
        sa.Column("sha256", sa.String(length=64), nullable=True),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("seq"),
    )
    op.create_index(
        "ix_sandbox_home_changes_sandbox_seq",
        "sandbox_home_changes",
        ["sandbox_id", "seq"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_index("ix_sandbox_home_changes_sandbox_seq", table_name="sandbox_home_changes")
    op.drop_table("sandbox_home_changes")
    op.drop_index(
        "ix_sandbox_home_sync_versions_owner_id", table_name="sandbox_home_sync_versions"
    )
    op.drop_index(
        "ix_sandbox_home_sync_versions_sandbox_id", table_name="sandbox_home_sync_versions"
    )
    op.drop_table("sandbox_home_sync_versions")
