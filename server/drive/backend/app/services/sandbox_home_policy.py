"""Dedicated file upload policy for `sandbox_home` folders (H011).

Standard Drive folders ALWAYS use `app.services.file_validator` (all 7 existing
document security controls intact). ONLY folders whose own `kind` or any
ancestor's `kind` is `"sandbox_home"` use `SandboxHomeFilePolicy`.

Security invariants preserved inside `sandbox_home`:
- Reject null bytes, control chars, absolute paths, `..` traversal, backslashes.
- Keep extensionless UUIDv4 physical storage keys & vault path confinement.
- Keep streaming MAX_FILE_SIZE_BYTES cap and atomic per-user quota checks.
- Always serve downloads as `application/octet-stream` with `nosniff`,
  `Content-Disposition: attachment`, and `Content-Security-Policy: default-src 'none'; sandbox`
  so uploaded HTML/JS/SVG can never execute on Drive's origin.
"""

from __future__ import annotations

import re
import unicodedata
import uuid
from dataclasses import dataclass
from pathlib import Path

from sqlalchemy import select
from sqlalchemy.ext.asyncio import AsyncSession

from app.models import Folder

_CONTROL_CHARS = re.compile(r"[\x00-\x1f\x7f]")
_DRIVE_PREFIX = re.compile(r"^[A-Za-z]:")
_WINDOWS_RESERVED = re.compile(
    r"^(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\..*)?$",
    re.IGNORECASE,
)
MAX_SANDBOX_FILENAME_LENGTH = 150

# Documented source-code, config, and dotfile names permitted in sandbox_home.
ALLOWED_SANDBOX_EXTENSIONS: frozenset[str] = frozenset(
    {
        ".py", ".pyi", ".js", ".mjs", ".cjs", ".jsx", ".ts", ".mts", ".cts", ".tsx",
        ".go", ".mod", ".sum", ".rs", ".c", ".h", ".cc", ".cpp", ".hpp", ".java", ".kt",
        ".sh", ".bash", ".zsh", ".fish", ".json", ".jsonc", ".yaml", ".yml", ".toml",
        ".ini", ".cfg", ".conf", ".md", ".txt", ".rst", ".csv", ".sql", ".xml", ".html",
        ".htm", ".css", ".scss", ".svg", ".env", ".example", ".lock", ".prisma",
        ".proto", ".graphql", ".pdf", ".png", ".jpg", ".jpeg", ".webp", ".zip", ".gz",
        ".tar", ".wasm",
    }
)

ALLOWED_SANDBOX_BASENAMES: frozenset[str] = frozenset(
    {
        "makefile", "dockerfile", "containerfile", "procfile", "justfile",
        "license", "readme", "notice", "authors", "changelog", "codeowners",
        ".gitignore", ".gitattributes", ".gitconfig", ".gitmodules", ".gitkeep",
        ".bashrc", ".bash_profile", ".profile", ".zshrc", ".vimrc", ".editorconfig",
        ".npmrc", ".nvmrc", ".prettierrc", ".eslintrc", ".env", ".env.example",
        ".dockerignore", ".python-version", ".node-version",
    }
)


@dataclass(frozen=True)
class ValidatedSandboxHomeUpload:
    filename: str
    extension: str
    is_dotfile: bool


async def is_in_sandbox_home(
    db: AsyncSession,
    owner_id: uuid.UUID,
    folder_id: uuid.UUID | None,
) -> bool:
    """Return True iff folder_id (or any owned ancestor) has kind == 'sandbox_home'."""
    cursor = folder_id
    visited: set[uuid.UUID] = set()
    while cursor is not None and cursor not in visited:
        visited.add(cursor)
        folder = await db.scalar(
            select(Folder).where(Folder.id == cursor, Folder.owner_id == owner_id)
        )
        if folder is None:
            return False
        if folder.kind == "sandbox_home":
            return True
        cursor = folder.parent_id
    return False


def validate_sandbox_home_filename(raw_filename: str) -> ValidatedSandboxHomeUpload:
    """Validate a filename uploaded into a `sandbox_home` folder."""
    if not isinstance(raw_filename, str) or not raw_filename:
        raise ValueError("Invalid filename")
    if "\x00" in raw_filename or _CONTROL_CHARS.search(raw_filename):
        raise ValueError("Invalid control characters in filename")
    if raw_filename.startswith(("/", "\\")) or _DRIVE_PREFIX.match(raw_filename):
        raise ValueError("Absolute paths are not allowed")
    if "\\" in raw_filename or "/" in raw_filename:
        raise ValueError("Path separators are not allowed in filenames")
    if raw_filename in {".", ".."} or ".." in raw_filename:
        raise ValueError("Path traversal sequences are not allowed")

    name = unicodedata.normalize("NFC", raw_filename).strip()
    if not name or name in {".", ".."}:
        raise ValueError("Invalid filename")
    if len(name) > MAX_SANDBOX_FILENAME_LENGTH:
        raise ValueError(f"Filename exceeds {MAX_SANDBOX_FILENAME_LENGTH} characters")
    if _WINDOWS_RESERVED.fullmatch(name):
        raise ValueError("Reserved device names are not allowed")

    lower = name.lower()
    is_dotfile = name.startswith(".")
    suffix = Path(lower).suffix

    dotfile_allowed = is_dotfile and (not suffix or suffix in ALLOWED_SANDBOX_EXTENSIONS)
    if (
        lower not in ALLOWED_SANDBOX_BASENAMES
        and suffix not in ALLOWED_SANDBOX_EXTENSIONS
        and not dotfile_allowed
    ):
        raise ValueError(f"File name or extension '{name}' is not permitted in sandbox_home")

    ext = suffix.lstrip(".")[:16]
    return ValidatedSandboxHomeUpload(filename=name, extension=ext, is_dotfile=is_dotfile)
