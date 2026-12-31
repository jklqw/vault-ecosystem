"""zero-knowledge user vault bootstraps and encrypted blobs tables

Revision ID: 0005_zk_vault_and_blobs
Revises: 0004_sandbox_home_sync
Create Date: 2026-12-31
"""

from collections.abc import Sequence

import sqlalchemy as sa
from sqlalchemy.dialects import postgresql

from alembic import op

revision: str = "0005_zk_vault_and_blobs"
down_revision: str | None = "0004_sandbox_home_sync"
branch_labels: str | Sequence[str] | None = None
depends_on: str | Sequence[str] | None = None

JSON_TYPE = sa.JSON().with_variant(postgresql.JSONB(), "postgresql")


def upgrade() -> None:
    op.create_table(
        "user_vault_bootstraps",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("vault_id", sa.String(length=128), nullable=False),
        sa.Column("schema_version", sa.Integer(), nullable=False, server_default="2"),
        sa.Column("kdf_json", JSON_TYPE, nullable=False),
        sa.Column("kdf_salt", sa.String(length=128), nullable=False),
        sa.Column("recovery_salt", sa.String(length=128), nullable=False),
        sa.Column("recovery_fingerprint", sa.String(length=32), nullable=False, server_default=""),
        sa.Column("wrapped_dek", sa.Text(), nullable=False),
        sa.Column("wrapped_dek_nonce", sa.String(length=64), nullable=False, server_default=""),
        sa.Column("recovery_wrapped_dek", sa.Text(), nullable=False),
        sa.Column("recovery_nonce", sa.String(length=64), nullable=False, server_default=""),
        sa.Column("enc_public_key_json", JSON_TYPE, nullable=False),
        sa.Column("sign_public_key_json", JSON_TYPE, nullable=False),
        sa.Column("wrapped_key_bundle", sa.Text(), nullable=False),
        sa.Column("wrapped_key_bundle_nonce", sa.String(length=64), nullable=False, server_default=""),
        sa.Column("verifier_envelope_json", JSON_TYPE, nullable=True),
        sa.Column("etag", sa.String(length=64), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("user_id"),
    )
    op.create_index(
        "ix_user_vault_bootstraps_user_id",
        "user_vault_bootstraps",
        ["user_id"],
        unique=True,
    )

    op.create_table(
        "user_zk_blobs",
        sa.Column("id", sa.Uuid(), nullable=False),
        sa.Column("user_id", sa.Uuid(), nullable=False),
        sa.Column("blob_id", sa.String(length=160), nullable=False),
        sa.Column("data_type", sa.String(length=32), nullable=False),
        sa.Column("blob_kind", sa.String(length=16), nullable=False),
        sa.Column("ciphertext_sha256", sa.String(length=64), nullable=False),
        sa.Column("etag", sa.String(length=64), nullable=False),
        sa.Column("size_bytes", sa.BigInteger(), nullable=False),
        sa.Column("storage_path", sa.String(length=255), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
        sa.ForeignKeyConstraint(["user_id"], ["users.id"], ondelete="CASCADE"),
        sa.PrimaryKeyConstraint("id"),
        sa.UniqueConstraint("user_id", "blob_id", name="uq_user_zk_blob_user_blob"),
    )
    op.create_index("ix_user_zk_blobs_user_id", "user_zk_blobs", ["user_id"], unique=False)
    op.create_index(
        "ix_user_zk_blobs_user_data_type",
        "user_zk_blobs",
        ["user_id", "data_type"],
        unique=False,
    )


def downgrade() -> None:
    op.drop_index("ix_user_zk_blobs_user_data_type", table_name="user_zk_blobs")
    op.drop_index("ix_user_zk_blobs_user_id", table_name="user_zk_blobs")
    op.drop_table("user_zk_blobs")
    op.drop_index("ix_user_vault_bootstraps_user_id", table_name="user_vault_bootstraps")
    op.drop_table("user_vault_bootstraps")
