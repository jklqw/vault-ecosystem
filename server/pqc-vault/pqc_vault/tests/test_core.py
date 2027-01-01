"""Unit tests for PQC Vault cryptographic core."""

from pathlib import Path
import pytest

from pqc_vault import (
    DecryptionError,
    HybridEncPublicKey,
    HybridSignPublicKey,
    KeyFormatError,
    PQCVault,
    VerificationError,
)


def test_encrypt_decrypt_roundtrip_and_aad():
    priv, pub = PQCVault.generate_encryption_keypair()
    pt = b"Top secret quantum-resistant message"
    aad = b"user:123|role:admin"

    ct = PQCVault.encrypt(pt, pub, aad=aad)
    assert PQCVault.decrypt(ct, priv, aad=aad) == pt

    # Wrong AAD must fail
    with pytest.raises(DecryptionError):
        PQCVault.decrypt(ct, priv, aad=b"user:123|role:guest")

    # Tampered byte must fail
    tampered = bytearray(ct)
    tampered[-1] ^= 0xFF
    with pytest.raises(DecryptionError):
        PQCVault.decrypt(bytes(tampered), priv, aad=aad)


def test_wrong_key_fails_decryption():
    _, pub1 = PQCVault.generate_encryption_keypair()
    priv2, _ = PQCVault.generate_encryption_keypair()

    ct = PQCVault.encrypt(b"hello", pub1)
    with pytest.raises(DecryptionError):
        PQCVault.decrypt(ct, priv2)


def test_hybrid_sign_and_verify():
    priv, pub = PQCVault.generate_signing_keypair()
    data = b"Important legal document"

    sig = PQCVault.sign(data, priv)
    assert PQCVault.verify(data, sig, pub) is True
    assert PQCVault.verify(data + b"!", sig, pub) is False

    # Tampered signature must fail
    bad_sig = bytearray(sig)
    bad_sig[-10] ^= 0x01
    assert PQCVault.verify(data, bytes(bad_sig), pub) is False


def test_seal_and_open_prevents_forwarding_and_aad_swap():
    alice_priv, alice_pub = PQCVault.generate_signing_keypair()
    bob_priv, bob_pub = PQCVault.generate_encryption_keypair()
    charlie_priv, charlie_pub = PQCVault.generate_signing_keypair()

    msg = b"Authorized payment"
    aad = b"invoice:77"

    sealed = PQCVault.seal(msg, bob_pub, alice_priv, aad=aad)
    assert PQCVault.open_sealed(sealed, bob_priv, alice_pub, aad=aad) == msg

    # Wrong expected sender must raise VerificationError
    with pytest.raises(VerificationError):
        PQCVault.open_sealed(sealed, bob_priv, charlie_pub, aad=aad)

    # Wrong AAD must fail decryption
    with pytest.raises(DecryptionError):
        PQCVault.open_sealed(sealed, bob_priv, alice_pub, aad=b"invoice:88")


def test_streaming_file_encryption_and_truncation_detection(tmp_path: Path):
    priv, pub = PQCVault.generate_encryption_keypair()

    src = tmp_path / "large.bin"
    enc = tmp_path / "large.bin.pqc"
    dec = tmp_path / "large_restored.bin"

    payload = b"0123456789ABCDEF" * 20_000  # 320 KB (multiple chunks)
    src.write_bytes(payload)

    PQCVault.encrypt_file(src, enc, pub, chunk_size=32 * 1024)
    PQCVault.decrypt_file(enc, dec, priv)
    assert dec.read_bytes() == payload

    # Truncation attack must fail and leave no output file
    trunc = tmp_path / "truncated.pqc"
    trunc_out = tmp_path / "truncated_out.bin"
    trunc.write_bytes(enc.read_bytes()[:-50])
    with pytest.raises(DecryptionError):
        PQCVault.decrypt_file(trunc, trunc_out, priv)
    assert not trunc_out.exists()


def test_keystore_export_import_and_json_keys():
    enc_priv, enc_pub = PQCVault.generate_encryption_keypair()
    sign_priv, sign_pub = PQCVault.generate_signing_keypair()

    # Public key JSON roundtrip
    assert HybridEncPublicKey.from_json(enc_pub.to_json()) == enc_pub
    assert HybridSignPublicKey.from_json(sign_pub.to_json()) == sign_pub

    # Keystore roundtrip
    ks_enc = PQCVault.export_private_key(enc_priv, "SuperSecret!99")
    assert PQCVault.import_private_key(ks_enc, "SuperSecret!99") == enc_priv

    ks_sign = PQCVault.export_private_key(sign_priv, "SuperSecret!99")
    assert PQCVault.import_private_key(ks_sign, "SuperSecret!99") == sign_priv

    # Wrong passphrase fails
    with pytest.raises(KeyFormatError):
        PQCVault.import_private_key(ks_enc, "WrongPassphrase")

    # Short passphrase fails
    with pytest.raises(KeyFormatError):
        PQCVault.export_private_key(enc_priv, "short")
