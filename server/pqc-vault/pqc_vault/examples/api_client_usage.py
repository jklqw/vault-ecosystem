"""Example 3: Using PQCVaultClient SDK against a running PQC Vault REST API.

Start the API server first:
    pqc-vault serve --port 8000
"""

from pqc_vault.client import PQCVaultClient


def main() -> None:
    with PQCVaultClient(base_url="http://127.0.0.1:8000", api_key=None) as client:
        print("Server health:", client.health())

        # Generate password-protected keys via API
        enc_keys = client.generate_encryption_keys(passphrase="MySecretPass!2026")
        sign_keys = client.generate_signing_keys(passphrase="SignSecretPass!2026")

        # Encrypt & decrypt
        secret = b"Hello from another microservice!"
        ct = client.encrypt(secret, enc_keys["public_key"], aad=b"svc:orders")
        pt = client.decrypt(
            ct,
            keystore=enc_keys["private_key_keystore"],
            passphrase="MySecretPass!2026",
            aad=b"svc:orders",
        )
        assert pt == secret
        print("API Encrypt/Decrypt OK:", pt.decode())

        # Seal & Open (Sign-then-Encrypt)
        sealed = client.seal(
            secret,
            recipient_public_key=enc_keys["public_key"],
            sender_keystore=sign_keys["private_key_keystore"],
            sender_passphrase="SignSecretPass!2026",
            aad=b"svc:orders",
        )
        opened = client.open_sealed(
            sealed,
            sender_public_key=sign_keys["public_key"],
            recipient_keystore=enc_keys["private_key_keystore"],
            recipient_passphrase="MySecretPass!2026",
            aad=b"svc:orders",
        )
        assert opened == secret
        print("API Seal/Open OK:", opened.decode())


if __name__ == "__main__":
    main()
