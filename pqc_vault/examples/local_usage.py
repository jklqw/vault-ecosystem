"""Example 1: Using PQCVault directly as a local Python library."""

from pathlib import Path
from pqc_vault import HybridEncPublicKey, PQCVault


def main() -> None:
    # 1. Generate encryption keypair
    priv, pub = PQCVault.generate_encryption_keypair()
    print(f"Encryption Keypair generated. KID = {pub.kid}")

    # 2. Export & reload encrypted keystore
    keystore_json = PQCVault.export_private_key(priv, passphrase="StrongPassword!2026")
    pub_json = pub.to_json()

    loaded_pub = HybridEncPublicKey.from_json(pub_json)
    loaded_priv = PQCVault.import_private_key(keystore_json, passphrase="StrongPassword!2026")

    # 3. Encrypt & decrypt a message with AAD
    msg = "پیام فوق محرمانه با امنیت پساکوانتوم".encode("utf-8")
    aad = b"tenant:acme|channel:billing"

    envelope = PQCVault.encrypt(msg, loaded_pub, aad=aad)
    recovered = PQCVault.decrypt(envelope, loaded_priv, aad=aad)
    assert recovered == msg
    print("Message decrypted successfully:", recovered.decode("utf-8"))

    # 4. Stream-encrypt & decrypt a file
    src = Path("demo_input.bin")
    enc = Path("demo_input.bin.pqc")
    dec = Path("demo_output.bin")
    try:
        src.write_bytes(b"Post-Quantum Secure Data! " * 20_000)
        PQCVault.encrypt_file(src, enc, loaded_pub)
        PQCVault.decrypt_file(enc, dec, loaded_priv)
        assert src.read_bytes() == dec.read_bytes()
        print("Streaming file encryption/decryption succeeded.")
    finally:
        for p in (src, enc, dec):
            if p.exists():
                p.unlink()


if __name__ == "__main__":
    main()
