"""Example 2: Authenticated Sign-then-Encrypt (seal / open_sealed)."""

from pqc_vault import PQCVault


def main() -> None:
    # Alice generates signing keys; Bob generates encryption keys
    alice_sign_priv, alice_sign_pub = PQCVault.generate_signing_keypair()
    bob_enc_priv, bob_enc_pub = PQCVault.generate_encryption_keypair()

    secret_order = b"WIRE_TRANSFER:AMOUNT=50000:TO=IR0000000000"
    context = b"tx_id:99812"

    # Alice seals the message for Bob
    sealed = PQCVault.seal(
        plaintext=secret_order,
        recipient_public_key=bob_enc_pub,
        sender_signing_key=alice_sign_priv,
        aad=context,
    )

    # Bob decrypts and verifies Alice's hybrid signature in one step
    verified_plaintext = PQCVault.open_sealed(
        envelope=sealed,
        recipient_private_key=bob_enc_priv,
        sender_public_key=alice_sign_pub,
        aad=context,
    )
    assert verified_plaintext == secret_order
    print("Sealed message verified & decrypted:", verified_plaintext.decode("utf-8"))


if __name__ == "__main__":
    main()
