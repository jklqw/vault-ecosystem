"""FastAPI REST API application for PQC Vault."""

from __future__ import annotations

import base64
import json
import logging
import os
import tempfile
from pathlib import Path
from typing import Union

from fastapi import (
    BackgroundTasks,
    Depends,
    FastAPI,
    File,
    Form,
    HTTPException,
    UploadFile,
    status,
)
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse

from .. import __version__
from ..core import PQCVault
from ..exceptions import (
    DecryptionError,
    KeyFormatError,
    PQCVaultError,
    VerificationError,
)
from ..keys import (
    KEM_ALG,
    SIG_ALG,
    HybridEncPrivateKey,
    HybridEncPublicKey,
    HybridSignPrivateKey,
    HybridSignPublicKey,
)
from .config import APISettings, get_settings
from .schemas import (
    DecryptRequest,
    DecryptResponse,
    EncryptRequest,
    EncryptResponse,
    HealthResponse,
    KeyGenRequest,
    KeyGenResponse,
    OpenSealedRequest,
    OpenSealedResponse,
    PrivateKeyInput,
    SealRequest,
    SealResponse,
    SignRequest,
    SignResponse,
    VerifyRequest,
    VerifyResponse,
)
from .security import verify_api_key

logger = logging.getLogger("pqc_vault.api")


def _b64_decode(value: str, field_name: str, max_bytes: int) -> bytes:
    try:
        raw = base64.b64decode(value, validate=True)
    except Exception as exc:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail=f"Invalid Base64 in '{field_name}'.",
        ) from exc
    if len(raw) > max_bytes:
        raise HTTPException(
            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
            detail=f"Field '{field_name}' exceeds maximum size ({max_bytes} bytes).",
        )
    return raw


def _resolve_private_key(
    key_input: PrivateKeyInput, expected_cls: type
) -> Union[HybridEncPrivateKey, HybridSignPrivateKey]:
    try:
        if key_input.keystore is not None:
            if not key_input.passphrase:
                raise KeyFormatError("Passphrase is required when providing an encrypted keystore.")
            key = PQCVault.import_private_key(key_input.keystore, key_input.passphrase)
        elif key_input.raw_private_key is not None:
            if expected_cls is HybridEncPrivateKey:
                key = HybridEncPrivateKey.from_dict_unencrypted(key_input.raw_private_key)
            else:
                key = HybridSignPrivateKey.from_dict_unencrypted(key_input.raw_private_key)
        else:
            raise KeyFormatError("Provide either 'keystore' + 'passphrase' or 'raw_private_key'.")

        if not isinstance(key, expected_cls):
            raise KeyFormatError(f"Expected {expected_cls.__name__}, got {type(key).__name__}.")
        return key
    except KeyFormatError as exc:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc


def _cleanup_files(*paths: str) -> None:
    for p in paths:
        try:
            if p and os.path.exists(p):
                os.remove(p)
        except OSError:
            pass


def create_app() -> FastAPI:
    settings = get_settings()

    application = FastAPI(
        title="PQC Vault API",
        description=(
            "Production-ready Hybrid Post-Quantum Cryptography REST API "
            "(ML-KEM-1024 + X25519 + AES-256-GCM + ML-DSA-87 + Ed25519)."
        ),
        version=__version__,
    )

    application.add_middleware(
        CORSMiddleware,
        allow_origins=settings.cors_origins,
        allow_credentials=False,
        allow_methods=["*"],
        allow_headers=["*"],
    )

    if not settings.api_key:
        logger.warning(
            "PQC_VAULT_API_KEY is not set. API is running without authentication (development mode)."
        )

    # -------------------------------------------------------------------------
    # Health
    # -------------------------------------------------------------------------
    @application.get("/health", response_model=HealthResponse, tags=["System"])
    def health(cfg: APISettings = Depends(get_settings)) -> HealthResponse:
        return HealthResponse(
            version=__version__,
            kem_algorithm=f"{KEM_ALG} + X25519",
            signature_algorithm=f"{SIG_ALG} + Ed25519",
            auth_enabled=bool(cfg.api_key),
        )

    # -------------------------------------------------------------------------
    # Key Generation
    # -------------------------------------------------------------------------
    @application.post(
        "/v1/keys/encryption/generate",
        response_model=KeyGenResponse,
        tags=["Keys"],
        dependencies=[Depends(verify_api_key)],
    )
    def generate_encryption_keys(req: KeyGenRequest = KeyGenRequest()) -> KeyGenResponse:
        priv, pub = PQCVault.generate_encryption_keypair()
        if req.passphrase:
            keystore = json.loads(PQCVault.export_private_key(priv, req.passphrase))
            return KeyGenResponse(
                kid=pub.kid,
                public_key=pub.to_dict(),
                private_key_keystore=keystore,
            )
        return KeyGenResponse(
            kid=pub.kid,
            public_key=pub.to_dict(),
            private_key_raw=priv.to_dict_unencrypted(),
        )

    @application.post(
        "/v1/keys/signing/generate",
        response_model=KeyGenResponse,
        tags=["Keys"],
        dependencies=[Depends(verify_api_key)],
    )
    def generate_signing_keys(req: KeyGenRequest = KeyGenRequest()) -> KeyGenResponse:
        priv, pub = PQCVault.generate_signing_keypair()
        if req.passphrase:
            keystore = json.loads(PQCVault.export_private_key(priv, req.passphrase))
            return KeyGenResponse(
                kid=pub.kid,
                public_key=pub.to_dict(),
                private_key_keystore=keystore,
            )
        return KeyGenResponse(
            kid=pub.kid,
            public_key=pub.to_dict(),
            private_key_raw=priv.to_dict_unencrypted(),
        )

    # -------------------------------------------------------------------------
    # Message Encryption & Decryption
    # -------------------------------------------------------------------------
    @application.post(
        "/v1/encrypt",
        response_model=EncryptResponse,
        tags=["Encryption"],
        dependencies=[Depends(verify_api_key)],
    )
    def encrypt_message(
        req: EncryptRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> EncryptResponse:
        try:
            pub = HybridEncPublicKey.from_dict(req.recipient_public_key)
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        plaintext = _b64_decode(req.plaintext_b64, "plaintext_b64", cfg.max_payload_bytes)
        aad = _b64_decode(req.aad_b64, "aad_b64", 65536) if req.aad_b64 else b""

        try:
            envelope = PQCVault.encrypt(plaintext, pub, aad=aad)
        except PQCVaultError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        return EncryptResponse(
            envelope_b64=base64.b64encode(envelope).decode("ascii"),
            recipient_kid=pub.kid,
        )

    @application.post(
        "/v1/decrypt",
        response_model=DecryptResponse,
        tags=["Encryption"],
        dependencies=[Depends(verify_api_key)],
    )
    def decrypt_message(
        req: DecryptRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> DecryptResponse:
        priv = _resolve_private_key(req.private_key, HybridEncPrivateKey)
        envelope = _b64_decode(req.envelope_b64, "envelope_b64", cfg.max_payload_bytes + 8192)
        aad = _b64_decode(req.aad_b64, "aad_b64", 65536) if req.aad_b64 else b""

        try:
            plaintext = PQCVault.decrypt(envelope, priv, aad=aad)
        except DecryptionError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        return DecryptResponse(plaintext_b64=base64.b64encode(plaintext).decode("ascii"))

    # -------------------------------------------------------------------------
    # Hybrid Digital Signatures
    # -------------------------------------------------------------------------
    @application.post(
        "/v1/sign",
        response_model=SignResponse,
        tags=["Signatures"],
        dependencies=[Depends(verify_api_key)],
    )
    def sign_data(
        req: SignRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> SignResponse:
        priv = _resolve_private_key(req.signing_key, HybridSignPrivateKey)
        data = _b64_decode(req.data_b64, "data_b64", cfg.max_payload_bytes)
        sig = PQCVault.sign(data, priv)
        return SignResponse(
            signature_b64=base64.b64encode(sig).decode("ascii"),
            signer_kid=priv.kid,
        )

    @application.post(
        "/v1/verify",
        response_model=VerifyResponse,
        tags=["Signatures"],
        dependencies=[Depends(verify_api_key)],
    )
    def verify_signature(
        req: VerifyRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> VerifyResponse:
        try:
            pub = HybridSignPublicKey.from_dict(req.signer_public_key)
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        data = _b64_decode(req.data_b64, "data_b64", cfg.max_payload_bytes)
        sig = _b64_decode(req.signature_b64, "signature_b64", 32768)

        valid = PQCVault.verify(data, sig, pub)
        return VerifyResponse(valid=valid, signer_kid=pub.kid)

    # -------------------------------------------------------------------------
    # Sign-then-Encrypt (Seal & Open)
    # -------------------------------------------------------------------------
    @application.post(
        "/v1/seal",
        response_model=SealResponse,
        tags=["Sealed Messages"],
        dependencies=[Depends(verify_api_key)],
    )
    def seal_message(
        req: SealRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> SealResponse:
        try:
            rec_pub = HybridEncPublicKey.from_dict(req.recipient_public_key)
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        sender_priv = _resolve_private_key(req.sender_signing_key, HybridSignPrivateKey)
        plaintext = _b64_decode(req.plaintext_b64, "plaintext_b64", cfg.max_payload_bytes)
        aad = _b64_decode(req.aad_b64, "aad_b64", 65536) if req.aad_b64 else b""

        envelope = PQCVault.seal(plaintext, rec_pub, sender_priv, aad=aad)
        return SealResponse(
            envelope_b64=base64.b64encode(envelope).decode("ascii"),
            recipient_kid=rec_pub.kid,
            sender_kid=sender_priv.kid,
        )

    @application.post(
        "/v1/open",
        response_model=OpenSealedResponse,
        tags=["Sealed Messages"],
        dependencies=[Depends(verify_api_key)],
    )
    def open_sealed_message(
        req: OpenSealedRequest,
        cfg: APISettings = Depends(get_settings),
    ) -> OpenSealedResponse:
        rec_priv = _resolve_private_key(req.recipient_private_key, HybridEncPrivateKey)
        try:
            sender_pub = HybridSignPublicKey.from_dict(req.sender_public_key)
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        envelope = _b64_decode(req.envelope_b64, "envelope_b64", cfg.max_payload_bytes + 16384)
        aad = _b64_decode(req.aad_b64, "aad_b64", 65536) if req.aad_b64 else b""

        try:
            plaintext = PQCVault.open_sealed(envelope, rec_priv, sender_pub, aad=aad)
        except (DecryptionError, VerificationError) as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        return OpenSealedResponse(
            plaintext_b64=base64.b64encode(plaintext).decode("ascii"),
            verified=True,
            sender_kid=sender_pub.kid,
        )

    # -------------------------------------------------------------------------
    # Streaming File Encryption & Decryption
    # -------------------------------------------------------------------------
    @application.post(
        "/v1/files/encrypt",
        tags=["Files"],
        dependencies=[Depends(verify_api_key)],
    )
    async def encrypt_uploaded_file(
        background_tasks: BackgroundTasks,
        file: UploadFile = File(...),
        recipient_public_key_json: str = Form(...),
        cfg: APISettings = Depends(get_settings),
    ) -> FileResponse:
        try:
            pub = HybridEncPublicKey.from_json(recipient_public_key_json)
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        in_fd, in_path = tempfile.mkstemp(prefix="pqcv_in_")
        out_fd, out_path = tempfile.mkstemp(prefix="pqcv_out_", suffix=".pqc")
        os.close(in_fd)
        os.close(out_fd)

        try:
            written = 0
            with open(in_path, "wb") as f_in:
                while chunk := await file.read(65536):
                    written += len(chunk)
                    if written > cfg.max_file_bytes:
                        raise HTTPException(
                            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                            detail=f"File exceeds maximum allowed size ({cfg.max_file_bytes} bytes).",
                        )
                    f_in.write(chunk)

            PQCVault.encrypt_file(in_path, out_path, pub)
        except HTTPException:
            _cleanup_files(in_path, out_path)
            raise
        except Exception as exc:
            _cleanup_files(in_path, out_path)
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        _cleanup_files(in_path)
        background_tasks.add_task(_cleanup_files, out_path)
        safe_name = Path(file.filename or "file").name + ".pqc"
        return FileResponse(
            path=out_path,
            filename=safe_name,
            media_type="application/octet-stream",
        )

    @application.post(
        "/v1/files/decrypt",
        tags=["Files"],
        dependencies=[Depends(verify_api_key)],
    )
    async def decrypt_uploaded_file(
        background_tasks: BackgroundTasks,
        file: UploadFile = File(...),
        private_key_keystore_json: str = Form(...),
        passphrase: str = Form(...),
        cfg: APISettings = Depends(get_settings),
    ) -> FileResponse:
        try:
            priv = PQCVault.import_private_key(private_key_keystore_json, passphrase)
            if not isinstance(priv, HybridEncPrivateKey):
                raise KeyFormatError("Provided keystore is not an encryption private key.")
        except KeyFormatError as exc:
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        in_fd, in_path = tempfile.mkstemp(prefix="pqcv_enc_")
        out_fd, out_path = tempfile.mkstemp(prefix="pqcv_dec_")
        os.close(in_fd)
        os.close(out_fd)

        try:
            written = 0
            with open(in_path, "wb") as f_in:
                while chunk := await file.read(65536):
                    written += len(chunk)
                    if written > cfg.max_file_bytes + 1024 * 1024:
                        raise HTTPException(
                            status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                            detail="Encrypted file exceeds maximum allowed size.",
                        )
                    f_in.write(chunk)

            PQCVault.decrypt_file(in_path, out_path, priv)
        except HTTPException:
            _cleanup_files(in_path, out_path)
            raise
        except DecryptionError as exc:
            _cleanup_files(in_path, out_path)
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc
        except Exception as exc:
            _cleanup_files(in_path, out_path)
            raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail=str(exc)) from exc

        _cleanup_files(in_path)
        background_tasks.add_task(_cleanup_files, out_path)
        orig_name = Path(file.filename or "decrypted.bin").name
        if orig_name.endswith(".pqc"):
            orig_name = orig_name[:-4]
        return FileResponse(
            path=out_path,
            filename=orig_name or "decrypted.bin",
            media_type="application/octet-stream",
        )

    return application


app = create_app()
