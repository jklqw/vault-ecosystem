"""sandbox_home folder kind and lock columns

Revision ID: 0003_sandbox_home_folder
Revises: 0002_sandbox_blobs
Create Date: 2026-12-25
"""

from collections.abc import Sequence

import sqlalchemy as sa

from alembic import op

revision: str = "0003_sandbox_home_folder"
down_revision: str | None = "0002_sandbox_blobs"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None


def upgrade() -> None:
    op.add_column(
        "folders",
        sa.Column("kind", sa.String(length=32), nullable=False, server_default="standard"),
    )
    op.add_column("folders", sa.Column("sandbox_id", sa.String(length=128), nullable=True))
    op.add_column(
        "folders",
        sa.Column(
            "locked_by_sandbox", sa.Boolean(), nullable=False, server_default=sa.text("false")
        ),
    )
    op.create_index("ix_folders_sandbox_id", "folders", ["sandbox_id"], unique=False)


def downgrade() -> None:
    op.drop_index("ix_folders_sandbox_id", table_name="folders")
    op.drop_column("folders", "locked_by_sandbox")
    op.drop_column("folders", "sandbox_id")
    op.drop_column("folders", "kind")
