"""PQC Vault - Production Hybrid Post-Quantum Cryptography Suite."""

from .core import PQCVault
from .exceptions import (
    DecryptionError,
    KeyFormatError,
    PQCVaultError,
    VerificationError,
)
from .keys import (
    KEM_ALG,
    PROTOCOL_VERSION,
    SIG_ALG,
    HybridEncPrivateKey,
    HybridEncPublicKey,
    HybridSignPrivateKey,
    HybridSignPublicKey,
)

__version__ = "1.0.0"

__all__ = [
    "PQCVault",
    "HybridEncPrivateKey",
    "HybridEncPublicKey",
    "HybridSignPrivateKey",
    "HybridSignPublicKey",
    "PQCVaultError",
    "DecryptionError",
    "VerificationError",
    "KeyFormatError",
    "KEM_ALG",
    "SIG_ALG",
    "PROTOCOL_VERSION",
    "__version__",
]
