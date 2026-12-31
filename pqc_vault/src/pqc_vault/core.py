"""
Core Post-Quantum Hybrid Cryptography Engine.

Algorithms:
  - Hybrid KEM:      ML-KEM-1024 (NIST FIPS 203) + X25519 (RFC 7748)
  - KDF Combiner:    HKDF-SHA3-256 with full transcript binding
  - Symmetric AEAD:  AES-256-GCM (messages & chunked file streaming)
  - Hybrid Sig:      ML-DSA-87 (NIST FIPS 204) + Ed25519 (RFC 8032)
  - Sign-then-Enc:   seal() / open_sealed() with AAD binding
  - Keystore:        Scrypt + AES-256-GCM encrypted private key storage
"""

from __future__ import annotations

import base64
import hashlib
import json
import os
import shutil
import struct
import tempfile
from pathlib import Path
from typing import Tuple

try:
    import oqs  # type: ignore[import-not-found]
except ImportError:
    oqs = None

try:
    from cryptography.hazmat.primitives.asymmetric import (
        mldsa as _crypto_mldsa,
        mlkem as _crypto_mlkem,
    )
except ImportError:
    _crypto_mlkem = None
    _crypto_mldsa = None

from cryptography.exceptions import InvalidSignature, InvalidTag
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric.ed25519 import (
    Ed25519PrivateKey,
    Ed25519PublicKey,
)
from cryptography.hazmat.primitives.asymmetric.x25519 import (
    X25519PrivateKey,
    X25519PublicKey,
)
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.hkdf import HKDF
from cryptography.hazmat.primitives.kdf.scrypt import Scrypt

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

# --- Protocol Constants ---
MAGIC_BYTES = b"PQCV"

MODE_MESSAGE = 1
MODE_STREAM_FILE = 2
MODE_SEALED_MESSAGE = 3

DOMAIN_KEM = b"PQC-VAULT-v1-HYBRID-KEM"
DOMAIN_SIG = b"PQC-VAULT-v1-HYBRID-SIG"
DOMAIN_SEAL = b"PQC-VAULT-v1-SEALED-MSG"

DEFAULT_CHUNK_SIZE = 64 * 1024  # 64 KiB


def _use_oqs() -> bool:
    return oqs is not None


def _kem_backend_name() -> str:
    if _use_oqs():
        return "liboqs"
    if _crypto_mlkem is not None:
        return "cryptography-openssl"
    raise PQCVaultError("No ML-KEM-1024 backend available (install liboqs-python or cryptography>=49 with OpenSSL 3.5+).")


def _sig_backend_name() -> str:
    if _use_oqs():
        return "liboqs"
    if _crypto_mldsa is not None:
        return "cryptography-openssl"
    raise PQCVaultError("No ML-DSA-87 backend available (install liboqs-python or cryptography>=49 with OpenSSL 3.5+).")


def _ml_kem_generate() -> Tuple[bytes, bytes]:
    if _use_oqs():
        with oqs.KeyEncapsulation(KEM_ALG) as kem:
            pk = kem.generate_keypair()
            sk = kem.export_secret_key()
        return pk, sk
    if _crypto_mlkem is not None:
        priv = _crypto_mlkem.MLKEM1024PrivateKey.generate()
        return priv.public_key().public_bytes_raw(), priv.private_bytes_raw()
    raise PQCVaultError("No ML-KEM-1024 backend available.")


def _ml_kem_encap(public_key: bytes) -> Tuple[bytes, bytes]:
    """Return (ciphertext, shared_secret)."""
    if _use_oqs():
        with oqs.KeyEncapsulation(KEM_ALG) as kem:
            return kem.encap_secret(public_key)
    if _crypto_mlkem is not None:
        pub = _crypto_mlkem.MLKEM1024PublicKey.from_public_bytes(public_key)
        ss, ct = pub.encapsulate()
        return ct, ss
    raise PQCVaultError("No ML-KEM-1024 backend available.")


def _ml_kem_decap(secret_key: bytes, ciphertext: bytes) -> bytes:
    """Return shared_secret."""
    if _use_oqs() and len(secret_key) != 64:
        with oqs.KeyEncapsulation(KEM_ALG, secret_key=secret_key) as kem:
            return kem.decap_secret(ciphertext)
    if _crypto_mlkem is not None and len(secret_key) == 64:
        priv = _crypto_mlkem.MLKEM1024PrivateKey.from_seed_bytes(secret_key)
        return priv.decapsulate(ciphertext)
    if _use_oqs():
        with oqs.KeyEncapsulation(KEM_ALG, secret_key=secret_key) as kem:
            return kem.decap_secret(ciphertext)
    raise PQCVaultError("Unsupported ML-KEM-1024 private key format for active backend.")


def _ml_dsa_generate() -> Tuple[bytes, bytes]:
    if _use_oqs():
        with oqs.Signature(SIG_ALG) as signer:
            pk = signer.generate_keypair()
            sk = signer.export_secret_key()
        return pk, sk
    if _crypto_mldsa is not None:
        priv = _crypto_mldsa.MLDSA87PrivateKey.generate()
        return priv.public_key().public_bytes_raw(), priv.private_bytes_raw()
    raise PQCVaultError("No ML-DSA-87 backend available.")


def _ml_dsa_sign(secret_key: bytes, message: bytes) -> bytes:
    if _use_oqs() and len(secret_key) != 32:
        with oqs.Signature(SIG_ALG, secret_key=secret_key) as signer:
            return signer.sign(message)
    if _crypto_mldsa is not None and len(secret_key) == 32:
        priv = _crypto_mldsa.MLDSA87PrivateKey.from_seed_bytes(secret_key)
        return priv.sign(message)
    if _use_oqs():
        with oqs.Signature(SIG_ALG, secret_key=secret_key) as signer:
            return signer.sign(message)
    raise PQCVaultError("Unsupported ML-DSA-87 private key format for active backend.")


def _ml_dsa_verify(public_key: bytes, message: bytes, signature: bytes) -> bool:
    if _use_oqs():
        with oqs.Signature(SIG_ALG) as verifier:
            return bool(verifier.verify(message, signature, public_key))
    if _crypto_mldsa is not None:
        try:
            pub = _crypto_mldsa.MLDSA87PublicKey.from_public_bytes(public_key)
            pub.verify(signature, message)
            return True
        except InvalidSignature:
            return False
    raise PQCVaultError("No ML-DSA-87 backend available.")


class PQCVault:
    """Main cryptographic engine for hybrid post-quantum encryption and signatures."""

    # =========================================================================
    # 1. KEY GENERATION
    # =========================================================================
    @staticmethod
    def generate_encryption_keypair() -> Tuple[HybridEncPrivateKey, HybridEncPublicKey]:
        """Generate a hybrid encryption keypair (X25519 + ML-KEM-1024)."""
        x_priv = X25519PrivateKey.generate()
        x_priv_raw = x_priv.private_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PrivateFormat.Raw,
            encryption_algorithm=serialization.NoEncryption(),
        )
        x_pub_raw = x_priv.public_key().public_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PublicFormat.Raw,
        )

        pq_pub, pq_priv = _ml_kem_generate()

        priv = HybridEncPrivateKey(
            x25519_private=x_priv_raw,
            x25519_public=x_pub_raw,
            ml_kem_private=pq_priv,
            ml_kem_public=pq_pub,
        )
        return priv, priv.public_key

    @staticmethod
    def generate_signing_keypair() -> Tuple[HybridSignPrivateKey, HybridSignPublicKey]:
        """Generate a hybrid signing keypair (Ed25519 + ML-DSA-87)."""
        ed_priv = Ed25519PrivateKey.generate()
        ed_priv_raw = ed_priv.private_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PrivateFormat.Raw,
            encryption_algorithm=serialization.NoEncryption(),
        )
        ed_pub_raw = ed_priv.public_key().public_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PublicFormat.Raw,
        )

        pq_pub, pq_priv = _ml_dsa_generate()

        priv = HybridSignPrivateKey(
            ed25519_private=ed_priv_raw,
            ed25519_public=ed_pub_raw,
            ml_dsa_private=pq_priv,
            ml_dsa_public=pq_pub,
        )
        return priv, priv.public_key

    # =========================================================================
    # 2. HYBRID KEM COMBINER (Internal)
    # =========================================================================
    @staticmethod
    def _derive_hybrid_key(
        ss_pqc: bytes,
        ss_classic: bytes,
        salt: bytes,
        eph_x25519_pk: bytes,
        recipient_x25519_pk: bytes,
        ml_kem_ct: bytes,
        recipient_ml_kem_pk: bytes,
    ) -> bytes:
        """
        IND-CCA2-preserving hybrid KEM combiner via HKDF-SHA3-256 with full
        transcript binding of both classical and post-quantum keys/ciphertexts.
        """
        ikm = ss_pqc + ss_classic
        context_info = (
            DOMAIN_KEM
            + eph_x25519_pk
            + recipient_x25519_pk
            + hashlib.sha3_256(ml_kem_ct).digest()
            + hashlib.sha3_256(recipient_ml_kem_pk).digest()
        )
        hkdf = HKDF(
            algorithm=hashes.SHA3_256(),
            length=32,
            salt=salt,
            info=context_info,
        )
        return hkdf.derive(ikm)

    @classmethod
    def _encapsulate(
        cls, recipient_pk: HybridEncPublicKey
    ) -> Tuple[bytes, bytes, bytes, bytes]:
        """Establish a 256-bit ephemeral symmetric key for recipient_pk."""
        salt = os.urandom(32)

        # Classical X25519 ephemeral ECDH
        eph_priv = X25519PrivateKey.generate()
        eph_pub_raw = eph_priv.public_key().public_bytes(
            encoding=serialization.Encoding.Raw,
            format=serialization.PublicFormat.Raw,
        )
        recipient_x_pub = X25519PublicKey.from_public_bytes(recipient_pk.x25519_public)
        ss_classic = eph_priv.exchange(recipient_x_pub)

        # Post-Quantum ML-KEM-1024
        ml_kem_ct, ss_pqc = _ml_kem_encap(recipient_pk.ml_kem_public)

        sym_key = cls._derive_hybrid_key(
            ss_pqc=ss_pqc,
            ss_classic=ss_classic,
            salt=salt,
            eph_x25519_pk=eph_pub_raw,
            recipient_x25519_pk=recipient_pk.x25519_public,
            ml_kem_ct=ml_kem_ct,
            recipient_ml_kem_pk=recipient_pk.ml_kem_public,
        )
        return sym_key, salt, eph_pub_raw, ml_kem_ct

    @classmethod
    def _decapsulate(
        cls,
        recipient_sk: HybridEncPrivateKey,
        salt: bytes,
        eph_pub_raw: bytes,
        ml_kem_ct: bytes,
    ) -> bytes:
        """Recover the 256-bit symmetric key using recipient_sk."""
        try:
            x_priv = X25519PrivateKey.from_private_bytes(recipient_sk.x25519_private)
            eph_pub = X25519PublicKey.from_public_bytes(eph_pub_raw)
            ss_classic = x_priv.exchange(eph_pub)

            ss_pqc = _ml_kem_decap(recipient_sk.ml_kem_private, ml_kem_ct)

            return cls._derive_hybrid_key(
                ss_pqc=ss_pqc,
                ss_classic=ss_classic,
                salt=salt,
                eph_x25519_pk=eph_pub_raw,
                recipient_x25519_pk=recipient_sk.x25519_public,
                ml_kem_ct=ml_kem_ct,
                recipient_ml_kem_pk=recipient_sk.ml_kem_public,
            )
        except Exception as exc:
            raise DecryptionError("Key decapsulation failed.") from exc

    # =========================================================================
    # 3. MESSAGE ENCRYPTION & DECRYPTION
    # =========================================================================
    @classmethod
    def _encrypt_with_mode(
        cls,
        plaintext: bytes,
        recipient_public_key: HybridEncPublicKey,
        mode: int,
        aad: bytes = b"",
    ) -> bytes:
        sym_key, salt, eph_pub_raw, ml_kem_ct = cls._encapsulate(recipient_public_key)
        nonce = os.urandom(12)

        header = (
            MAGIC_BYTES
            + struct.pack(">BB", PROTOCOL_VERSION, mode)
            + salt
            + nonce
            + eph_pub_raw
            + struct.pack(">H", len(ml_kem_ct))
            + ml_kem_ct
        )

        ciphertext = AESGCM(sym_key).encrypt(nonce, plaintext, header + aad)
        return header + ciphertext

    @classmethod
    def _decrypt_with_mode(
        cls,
        envelope: bytes,
        recipient_private_key: HybridEncPrivateKey,
        expected_mode: int,
        aad: bytes = b"",
    ) -> bytes:
        min_fixed_len = 4 + 2 + 32 + 12 + 32 + 2  # 84 bytes
        if len(envelope) < min_fixed_len:
            raise DecryptionError("Encrypted envelope is truncated or malformed.")

        if envelope[:4] != MAGIC_BYTES:
            raise DecryptionError("Invalid PQC Vault magic header.")

        version, mode = struct.unpack(">BB", envelope[4:6])
        if version != PROTOCOL_VERSION or mode != expected_mode:
            raise DecryptionError(
                f"Unsupported envelope version ({version}) or mode ({mode})."
            )

        offset = 6
        salt = envelope[offset : offset + 32]
        offset += 32
        nonce = envelope[offset : offset + 12]
        offset += 12
        eph_pub_raw = envelope[offset : offset + 32]
        offset += 32
        (kem_ct_len,) = struct.unpack(">H", envelope[offset : offset + 2])
        offset += 2

        if len(envelope) < offset + kem_ct_len + 16:
            raise DecryptionError("Invalid KEM ciphertext length or missing GCM tag.")

        ml_kem_ct = envelope[offset : offset + kem_ct_len]
        header_end = offset + kem_ct_len

        header = envelope[:header_end]
        ciphertext = envelope[header_end:]

        sym_key = cls._decapsulate(recipient_private_key, salt, eph_pub_raw, ml_kem_ct)

        try:
            return AESGCM(sym_key).decrypt(nonce, ciphertext, header + aad)
        except InvalidTag as exc:
            raise DecryptionError(
                "Authentication failed: wrong key, wrong AAD, or tampered ciphertext."
            ) from exc

    @classmethod
    def encrypt(
        cls,
        plaintext: bytes,
        recipient_public_key: HybridEncPublicKey,
        aad: bytes = b"",
    ) -> bytes:
        """Encrypt an in-memory message with authenticated header + optional AAD."""
        return cls._encrypt_with_mode(
            plaintext=plaintext,
            recipient_public_key=recipient_public_key,
            mode=MODE_MESSAGE,
            aad=aad,
        )

    @classmethod
    def decrypt(
        cls,
        envelope: bytes,
        recipient_private_key: HybridEncPrivateKey,
        aad: bytes = b"",
    ) -> bytes:
        """Decrypt an in-memory message and verify full authenticity."""
        return cls._decrypt_with_mode(
            envelope=envelope,
            recipient_private_key=recipient_private_key,
            expected_mode=MODE_MESSAGE,
            aad=aad,
        )

    # =========================================================================
    # 4. SIGN-THEN-ENCRYPT (SEAL / OPEN)
    # =========================================================================
    @classmethod
    def seal(
        cls,
        plaintext: bytes,
        recipient_public_key: HybridEncPublicKey,
        sender_signing_key: HybridSignPrivateKey,
        aad: bytes = b"",
    ) -> bytes:
        """
        Authenticated Sign-then-Encrypt:
        1. Signs (DOMAIN_SEAL || recipient_kid || SHA3-256(aad) || SHA3-256(plaintext))
           to bind sender, recipient, AAD, and message against surreptitious forwarding.
        2. Encrypts (signature || plaintext) to the recipient.
        """
        binding_payload = (
            DOMAIN_SEAL
            + recipient_public_key.kid.encode("ascii")
            + hashlib.sha3_256(aad).digest()
            + hashlib.sha3_256(plaintext).digest()
        )
        signature = cls.sign(binding_payload, sender_signing_key)
        inner_payload = struct.pack(">I", len(signature)) + signature + plaintext

        return cls._encrypt_with_mode(
            plaintext=inner_payload,
            recipient_public_key=recipient_public_key,
            mode=MODE_SEALED_MESSAGE,
            aad=aad,
        )

    @classmethod
    def open_sealed(
        cls,
        envelope: bytes,
        recipient_private_key: HybridEncPrivateKey,
        sender_public_key: HybridSignPublicKey,
        aad: bytes = b"",
    ) -> bytes:
        """
        Decrypt and verify a sealed message produced by seal().
        Raises DecryptionError on tampering or VerificationError on invalid signature.
        """
        inner_payload = cls._decrypt_with_mode(
            envelope=envelope,
            recipient_private_key=recipient_private_key,
            expected_mode=MODE_SEALED_MESSAGE,
            aad=aad,
        )

        if len(inner_payload) < 4:
            raise DecryptionError("Malformed sealed payload.")

        (sig_len,) = struct.unpack(">I", inner_payload[:4])
        if len(inner_payload) < 4 + sig_len:
            raise DecryptionError("Truncated signature in sealed payload.")

        signature = inner_payload[4 : 4 + sig_len]
        plaintext = inner_payload[4 + sig_len :]

        binding_payload = (
            DOMAIN_SEAL
            + recipient_private_key.kid.encode("ascii")
            + hashlib.sha3_256(aad).digest()
            + hashlib.sha3_256(plaintext).digest()
        )

        if not cls.verify(binding_payload, signature, sender_public_key):
            raise VerificationError(
                "Sender hybrid signature verification failed for sealed message."
            )

        return plaintext

    # =========================================================================
    # 5. STREAMING FILE ENCRYPTION (Constant Memory for Large Files)
    # =========================================================================
    @classmethod
    def encrypt_file(
        cls,
        input_path: str | Path,
        output_path: str | Path,
        recipient_public_key: HybridEncPublicKey,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
    ) -> None:
        """
        Stream-encrypt a file using chunked AES-256-GCM.
        Protected against chunk reordering, duplication, deletion, and truncation.
        """
        if chunk_size < 1024:
            raise PQCVaultError("chunk_size must be at least 1024 bytes.")

        sym_key, salt, eph_pub_raw, ml_kem_ct = cls._encapsulate(recipient_public_key)
        nonce_prefix = os.urandom(8)

        header = (
            MAGIC_BYTES
            + struct.pack(">BB", PROTOCOL_VERSION, MODE_STREAM_FILE)
            + salt
            + nonce_prefix
            + eph_pub_raw
            + struct.pack(">H", len(ml_kem_ct))
            + ml_kem_ct
        )
        header_hash = hashlib.sha3_256(header).digest()
        aesgcm = AESGCM(sym_key)

        with open(input_path, "rb") as f_in, open(output_path, "wb") as f_out:
            f_out.write(header)

            current_chunk = f_in.read(chunk_size)
            chunk_idx = 0

            while True:
                next_chunk = f_in.read(chunk_size)
                is_last = 1 if len(next_chunk) == 0 else 0

                if chunk_idx >= 0xFFFFFFFF:
                    raise PQCVaultError("File exceeds maximum supported chunk count.")

                chunk_nonce = nonce_prefix + struct.pack(">I", chunk_idx)
                chunk_aad = header_hash + struct.pack(">IB", chunk_idx, is_last)
                ct_chunk = aesgcm.encrypt(chunk_nonce, current_chunk, chunk_aad)

                f_out.write(struct.pack(">IB", len(ct_chunk), is_last))
                f_out.write(ct_chunk)

                if is_last:
                    break
                current_chunk = next_chunk
                chunk_idx += 1

    @classmethod
    def decrypt_file(
        cls,
        input_path: str | Path,
        output_path: str | Path,
        recipient_private_key: HybridEncPrivateKey,
    ) -> None:
        """
        Stream-decrypt a file atomically via a temporary file.
        No unauthenticated output is left on disk if verification fails.
        """
        output_path = Path(output_path)
        output_path.parent.mkdir(parents=True, exist_ok=True)
        tmp_fd, tmp_name = tempfile.mkstemp(dir=output_path.parent)
        os.close(tmp_fd)

        try:
            with open(input_path, "rb") as f_in, open(tmp_name, "wb") as f_out:
                fixed_head = f_in.read(4 + 2 + 32 + 8 + 32 + 2)
                if len(fixed_head) != 80 or fixed_head[:4] != MAGIC_BYTES:
                    raise DecryptionError("Invalid encrypted file header.")

                version, mode = struct.unpack(">BB", fixed_head[4:6])
                if version != PROTOCOL_VERSION or mode != MODE_STREAM_FILE:
                    raise DecryptionError("File is not a PQC Vault stream archive.")

                salt = fixed_head[6:38]
                nonce_prefix = fixed_head[38:46]
                eph_pub_raw = fixed_head[46:78]
                (kem_ct_len,) = struct.unpack(">H", fixed_head[78:80])

                ml_kem_ct = f_in.read(kem_ct_len)
                if len(ml_kem_ct) != kem_ct_len:
                    raise DecryptionError("Incomplete KEM header in encrypted file.")

                header = fixed_head + ml_kem_ct
                header_hash = hashlib.sha3_256(header).digest()

                sym_key = cls._decapsulate(
                    recipient_private_key, salt, eph_pub_raw, ml_kem_ct
                )
                aesgcm = AESGCM(sym_key)

                chunk_idx = 0
                finished = False

                while True:
                    meta = f_in.read(5)
                    if not meta:
                        break
                    if len(meta) != 5:
                        raise DecryptionError("Corrupted chunk metadata.")

                    ct_len, is_last = struct.unpack(">IB", meta)
                    ct_chunk = f_in.read(ct_len)
                    if len(ct_chunk) != ct_len:
                        raise DecryptionError("Truncated chunk payload.")

                    chunk_nonce = nonce_prefix + struct.pack(">I", chunk_idx)
                    chunk_aad = header_hash + struct.pack(">IB", chunk_idx, is_last)

                    try:
                        pt_chunk = aesgcm.decrypt(chunk_nonce, ct_chunk, chunk_aad)
                    except InvalidTag as exc:
                        raise DecryptionError(
                            f"Integrity check failed at chunk {chunk_idx}."
                        ) from exc

                    f_out.write(pt_chunk)

                    if is_last == 1:
                        if f_in.read(1):
                            raise DecryptionError("Unexpected trailing data after final chunk.")
                        finished = True
                        break

                    chunk_idx += 1

                if not finished:
                    raise DecryptionError("Encrypted file was truncated before final chunk.")

            shutil.move(tmp_name, output_path)
        except Exception:
            if os.path.exists(tmp_name):
                os.remove(tmp_name)
            raise

    # =========================================================================
    # 6. HYBRID DIGITAL SIGNATURES (Ed25519 + ML-DSA-87)
    # =========================================================================
    @staticmethod
    def sign(data: bytes, signing_private_key: HybridSignPrivateKey) -> bytes:
        """Create a hybrid digital signature over SHA3-512(data)."""
        digest = DOMAIN_SIG + hashlib.sha3_512(data).digest()

        ed_priv = Ed25519PrivateKey.from_private_bytes(
            signing_private_key.ed25519_private
        )
        sig_ed = ed_priv.sign(digest)

        sig_pq = _ml_dsa_sign(signing_private_key.ml_dsa_private, digest)

        return (
            MAGIC_BYTES
            + struct.pack(">BHH", PROTOCOL_VERSION, len(sig_ed), len(sig_pq))
            + sig_ed
            + sig_pq
        )

    @staticmethod
    def verify(
        data: bytes, signature: bytes, signing_public_key: HybridSignPublicKey
    ) -> bool:
        """Verify hybrid signature; BOTH Ed25519 and ML-DSA-87 must be valid."""
        try:
            if len(signature) < 9 or signature[:4] != MAGIC_BYTES:
                return False

            version, len_ed, len_pq = struct.unpack(">BHH", signature[4:9])
            if version != PROTOCOL_VERSION or len(signature) != 9 + len_ed + len_pq:
                return False

            sig_ed = signature[9 : 9 + len_ed]
            sig_pq = signature[9 + len_ed :]
            digest = DOMAIN_SIG + hashlib.sha3_512(data).digest()

            ed_pub = Ed25519PublicKey.from_public_bytes(
                signing_public_key.ed25519_public
            )
            ed_pub.verify(sig_ed, digest)

            return _ml_dsa_verify(signing_public_key.ml_dsa_public, digest, sig_pq)
        except (InvalidSignature, ValueError, RuntimeError):
            return False

    # =========================================================================
    # 7. PASSWORD-PROTECTED KEYSTORE (Scrypt + AES-256-GCM)
    # =========================================================================
    @staticmethod
    def export_private_key(
        private_key: HybridEncPrivateKey | HybridSignPrivateKey,
        passphrase: str,
    ) -> str:
        """Encrypt a private key with Scrypt + AES-256-GCM for safe persistence."""
        if not passphrase or len(passphrase) < 8:
            raise KeyFormatError("Passphrase must be at least 8 characters long.")

        if isinstance(private_key, HybridEncPrivateKey):
            key_type = "PQC_VAULT_ENC_PRIVATE_KEY"
            payload = {
                "x25519_priv": base64.b64encode(private_key.x25519_private).decode("ascii"),
                "x25519_pub": base64.b64encode(private_key.x25519_public).decode("ascii"),
                "ml_kem_priv": base64.b64encode(private_key.ml_kem_private).decode("ascii"),
                "ml_kem_pub": base64.b64encode(private_key.ml_kem_public).decode("ascii"),
            }
        elif isinstance(private_key, HybridSignPrivateKey):
            key_type = "PQC_VAULT_SIGN_PRIVATE_KEY"
            payload = {
                "ed25519_priv": base64.b64encode(private_key.ed25519_private).decode("ascii"),
                "ed25519_pub": base64.b64encode(private_key.ed25519_public).decode("ascii"),
                "ml_dsa_priv": base64.b64encode(private_key.ml_dsa_private).decode("ascii"),
                "ml_dsa_pub": base64.b64encode(private_key.ml_dsa_public).decode("ascii"),
            }
        else:
            raise KeyFormatError("Unsupported private key type.")

        salt = os.urandom(32)
        nonce = os.urandom(12)
        scrypt_params = {"n": 2**14, "r": 8, "p": 1}

        kdf = Scrypt(salt=salt, length=32, **scrypt_params)
        kek = kdf.derive(passphrase.encode("utf-8"))

        aad = f"{key_type}:{private_key.kid}".encode("ascii")
        ct = AESGCM(kek).encrypt(nonce, json.dumps(payload).encode("utf-8"), aad)

        return json.dumps(
            {
                "type": key_type,
                "version": PROTOCOL_VERSION,
                "kid": private_key.kid,
                "kdf": "scrypt",
                "kdf_params": scrypt_params,
                "salt": base64.b64encode(salt).decode("ascii"),
                "nonce": base64.b64encode(nonce).decode("ascii"),
                "ciphertext": base64.b64encode(ct).decode("ascii"),
            },
            indent=2,
        )

    @staticmethod
    def import_private_key(
        keystore_json: str | dict, passphrase: str
    ) -> HybridEncPrivateKey | HybridSignPrivateKey:
        """Decrypt and load a private key from an encrypted JSON keystore."""
        try:
            obj = (
                json.loads(keystore_json)
                if isinstance(keystore_json, str)
                else keystore_json
            )
            key_type = obj["type"]
            kid = obj["kid"]
            params = obj["kdf_params"]
            salt = base64.b64decode(obj["salt"])
            nonce = base64.b64decode(obj["nonce"])
            ct = base64.b64decode(obj["ciphertext"])

            kdf = Scrypt(
                salt=salt,
                length=32,
                n=params["n"],
                r=params["r"],
                p=params["p"],
            )
            kek = kdf.derive(passphrase.encode("utf-8"))

            aad = f"{key_type}:{kid}".encode("ascii")
            plaintext = AESGCM(kek).decrypt(nonce, ct, aad)
            payload = json.loads(plaintext.decode("utf-8"))

            if key_type == "PQC_VAULT_ENC_PRIVATE_KEY":
                return HybridEncPrivateKey(
                    x25519_private=base64.b64decode(payload["x25519_priv"]),
                    x25519_public=base64.b64decode(payload["x25519_pub"]),
                    ml_kem_private=base64.b64decode(payload["ml_kem_priv"]),
                    ml_kem_public=base64.b64decode(payload["ml_kem_pub"]),
                )
            if key_type == "PQC_VAULT_SIGN_PRIVATE_KEY":
                return HybridSignPrivateKey(
                    ed25519_private=base64.b64decode(payload["ed25519_priv"]),
                    ed25519_public=base64.b64decode(payload["ed25519_pub"]),
                    ml_dsa_private=base64.b64decode(payload["ml_dsa_priv"]),
                    ml_dsa_public=base64.b64decode(payload["ml_dsa_pub"]),
                )
            raise KeyFormatError(f"Unknown keystore type: {key_type}")
        except InvalidTag as exc:
            raise KeyFormatError("Incorrect passphrase or tampered keystore.") from exc
        except KeyFormatError:
            raise
        except Exception as exc:
            raise KeyFormatError(f"Failed to import private key: {exc}") from exc
