"""Command-Line Interface for PQC Vault (pqc-vault)."""

from __future__ import annotations

import argparse
import getpass
import sys
from pathlib import Path

from .core import PQCVault
from .keys import (
    HybridEncPrivateKey,
    HybridEncPublicKey,
    HybridSignPrivateKey,
    HybridSignPublicKey,
)


def _prompt_passphrase(confirm: bool = False) -> str:
    pw = getpass.getpass("Passphrase (min 8 chars): ")
    if confirm:
        pw2 = getpass.getpass("Confirm passphrase: ")
        if pw != pw2:
            print("Error: passphrases do not match.", file=sys.stderr)
            sys.exit(1)
    return pw


def cmd_keygen(args: argparse.Namespace) -> None:
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    passphrase = args.passphrase or _prompt_passphrase(confirm=True)

    if args.type == "enc":
        priv, pub = PQCVault.generate_encryption_keypair()
        prefix = args.name or "enc"
    else:
        priv, pub = PQCVault.generate_signing_keypair()
        prefix = args.name or "sign"

    pub_file = out_dir / f"{prefix}.pub.json"
    priv_file = out_dir / f"{prefix}.key.json"

    pub_file.write_text(pub.to_json(), encoding="utf-8")
    priv_file.write_text(PQCVault.export_private_key(priv, passphrase), encoding="utf-8")

    print(f"Generated {args.type} keypair (kid={pub.kid}):")
    print(f"  Public key:  {pub_file}")
    print(f"  Private key: {priv_file} (Scrypt + AES-256-GCM encrypted)")


def cmd_encrypt(args: argparse.Namespace) -> None:
    pub = HybridEncPublicKey.from_json(Path(args.pub).read_text(encoding="utf-8"))
    PQCVault.encrypt_file(args.input, args.output, pub)
    print(f"Encrypted '{args.input}' -> '{args.output}' (recipient kid={pub.kid})")


def cmd_decrypt(args: argparse.Namespace) -> None:
    passphrase = args.passphrase or _prompt_passphrase(confirm=False)
    priv = PQCVault.import_private_key(
        Path(args.key).read_text(encoding="utf-8"), passphrase
    )
    if not isinstance(priv, HybridEncPrivateKey):
        print("Error: key file is not an encryption private key.", file=sys.stderr)
        sys.exit(1)
    PQCVault.decrypt_file(args.input, args.output, priv)
    print(f"Decrypted '{args.input}' -> '{args.output}'")


def cmd_sign(args: argparse.Namespace) -> None:
    passphrase = args.passphrase or _prompt_passphrase(confirm=False)
    priv = PQCVault.import_private_key(
        Path(args.key).read_text(encoding="utf-8"), passphrase
    )
    if not isinstance(priv, HybridSignPrivateKey):
        print("Error: key file is not a signing private key.", file=sys.stderr)
        sys.exit(1)
    data = Path(args.input).read_bytes()
    sig = PQCVault.sign(data, priv)
    Path(args.output).write_bytes(sig)
    print(f"Signed '{args.input}' -> '{args.output}' (signer kid={priv.kid})")


def cmd_verify(args: argparse.Namespace) -> None:
    pub = HybridSignPublicKey.from_json(Path(args.pub).read_text(encoding="utf-8"))
    data = Path(args.input).read_bytes()
    sig = Path(args.sig).read_bytes()
    valid = PQCVault.verify(data, sig, pub)
    if valid:
        print(f"VALID signature (signer kid={pub.kid})")
        sys.exit(0)
    else:
        print("INVALID signature!", file=sys.stderr)
        sys.exit(2)


def cmd_serve(args: argparse.Namespace) -> None:
    import uvicorn

    uvicorn.run(
        "pqc_vault.api.app:app",
        host=args.host,
        port=args.port,
        reload=args.reload,
    )


def main() -> None:
    parser = argparse.ArgumentParser(
        prog="pqc-vault",
        description="Hybrid Post-Quantum Cryptography Suite CLI",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_kg = sub.add_parser("keygen", help="Generate hybrid encryption or signing keypair")
    p_kg.add_argument("--type", choices=["enc", "sign"], default="enc")
    p_kg.add_argument("--name", default=None, help="Output file prefix")
    p_kg.add_argument("--out-dir", default=".", help="Directory to save keys")
    p_kg.add_argument("--passphrase", default=None, help="Keystore passphrase (prompts if omitted)")
    p_kg.set_defaults(func=cmd_keygen)

    p_enc = sub.add_parser("encrypt", help="Stream-encrypt a file")
    p_enc.add_argument("-i", "--input", required=True)
    p_enc.add_argument("-o", "--output", required=True)
    p_enc.add_argument("--pub", required=True, help="Recipient public key JSON")
    p_enc.set_defaults(func=cmd_encrypt)

    p_dec = sub.add_parser("decrypt", help="Stream-decrypt a file")
    p_dec.add_argument("-i", "--input", required=True)
    p_dec.add_argument("-o", "--output", required=True)
    p_dec.add_argument("--key", required=True, help="Encrypted private key JSON")
    p_dec.add_argument("--passphrase", default=None)
    p_dec.set_defaults(func=cmd_decrypt)

    p_sig = sub.add_parser("sign", help="Create a hybrid signature for a file")
    p_sig.add_argument("-i", "--input", required=True)
    p_sig.add_argument("-o", "--output", required=True, help="Output .sig file")
    p_sig.add_argument("--key", required=True, help="Encrypted signing private key JSON")
    p_sig.add_argument("--passphrase", default=None)
    p_sig.set_defaults(func=cmd_sign)

    p_ver = sub.add_parser("verify", help="Verify a hybrid signature")
    p_ver.add_argument("-i", "--input", required=True)
    p_ver.add_argument("--sig", required=True, help="Signature file")
    p_ver.add_argument("--pub", required=True, help="Signer public key JSON")
    p_ver.set_defaults(func=cmd_verify)

    p_srv = sub.add_parser("serve", help="Run the FastAPI REST API server")
    p_srv.add_argument("--host", default="0.0.0.0")
    p_srv.add_argument("--port", type=int, default=8000)
    p_srv.add_argument("--reload", action="store_true")
    p_srv.set_defaults(func=cmd_serve)

    args = parser.parse_args()
    args.func(args)


if __name__ == "__main__":
    main()
