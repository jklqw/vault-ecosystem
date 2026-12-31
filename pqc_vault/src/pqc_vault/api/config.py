"""Configuration loaded from environment variables."""

from __future__ import annotations

import os
from dataclasses import dataclass, field


@dataclass(frozen=True)
class APISettings:
    api_key: str = field(default_factory=lambda: os.getenv("PQC_VAULT_API_KEY", "").strip())
    cors_origins: list[str] = field(
        default_factory=lambda: [
            o.strip()
            for o in os.getenv("PQC_VAULT_CORS_ORIGINS", "*").split(",")
            if o.strip()
        ]
    )
    max_payload_bytes: int = field(
        default_factory=lambda: int(os.getenv("PQC_VAULT_MAX_PAYLOAD_BYTES", str(10 * 1024 * 1024)))
    )
    max_file_bytes: int = field(
        default_factory=lambda: int(os.getenv("PQC_VAULT_MAX_FILE_BYTES", str(100 * 1024 * 1024)))
    )


def get_settings() -> APISettings:
    return APISettings()
