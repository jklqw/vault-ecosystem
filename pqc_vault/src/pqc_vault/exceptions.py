"""Custom exceptions for PQC Vault."""


class PQCVaultError(Exception):
    """Base exception for all PQC Vault errors."""


class DecryptionError(PQCVaultError):
    """Raised when decryption or AEAD authentication fails."""


class VerificationError(PQCVaultError):
    """Raised when hybrid digital signature verification fails."""


class KeyFormatError(PQCVaultError):
    """Raised when a key or keystore has invalid format, version, or passphrase."""
