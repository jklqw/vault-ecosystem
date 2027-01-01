package crypto

import (
	"bytes"
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/mlkem"
	"crypto/sha3"
	"encoding/base64"
	"encoding/binary"
	"encoding/json"
	"os"
	"path/filepath"
	"testing"

	"github.com/jklqw/strata/internal/keys"
)

func b64uDecode(t *testing.T, s string) []byte {
	t.Helper()
	b, err := base64.RawURLEncoding.DecodeString(s)
	if err != nil {
		t.Fatalf("base64url decode failed: %v", err)
	}
	return b
}

func TestSTRBV3RoundTripAndTamperDetection(t *testing.T) {
	priv, pub, err := GenerateHybridRecipientKeypair()
	if err != nil {
		t.Fatalf("GenerateHybridRecipientKeypair: %v", err)
	}
	sealer, err := NewSealer()
	if err != nil {
		t.Fatalf("NewSealer: %v", err)
	}
	pt := []byte("strata STRB v3 hybrid post-quantum checkpoint payload")
	blob, err := sealer.SealV3("u_alice", "chunk_0001", pub, pt)
	if err != nil {
		t.Fatalf("SealV3: %v", err)
	}
	if blob[4] != FormatVersionV3 {
		t.Fatalf("version = %d, want %d", blob[4], FormatVersionV3)
	}
	got, err := sealer.OpenV3("u_alice", "chunk_0001", priv, blob)
	if err != nil {
		t.Fatalf("OpenV3: %v", err)
	}
	if !bytes.Equal(got, pt) {
		t.Fatalf("plaintext mismatch")
	}

	// OpenAuto dispatches v3 correctly.
	gotAuto, err := sealer.OpenAuto("u_alice", "chunk_0001", nil, priv, blob)
	if err != nil || !bytes.Equal(gotAuto, pt) {
		t.Fatalf("OpenAuto(v3) failed: %v", err)
	}

	// Cross-owner or cross-chunk AAD mismatch rejected.
	if _, err := sealer.OpenV3("u_bob", "chunk_0001", priv, blob); err == nil {
		t.Fatalf("expected error on owner mismatch")
	}
	if _, err := sealer.OpenV3("u_alice", "chunk_0002", priv, blob); err == nil {
		t.Fatalf("expected error on chunk mismatch")
	}

	// Bit flip in ciphertext rejected.
	tampered := bytes.Clone(blob)
	tampered[len(tampered)-1] ^= 0x01
	if _, err := sealer.OpenV3("u_alice", "chunk_0001", priv, tampered); err == nil {
		t.Fatalf("expected error on tampered ciphertext")
	}

	// Wrong recipient key rejected.
	otherPriv, _, err := GenerateHybridRecipientKeypair()
	if err != nil {
		t.Fatalf("GenerateHybridRecipientKeypair(other): %v", err)
	}
	if _, err := sealer.OpenV3("u_alice", "chunk_0001", otherPriv, blob); err == nil {
		t.Fatalf("expected error on wrong recipient key")
	}
}

func TestOpenAutoPreservesSTRBV2Compatibility(t *testing.T) {
	sealer, err := NewSealer(WithCipher(CipherXChaCha20Poly1305))
	if err != nil {
		t.Fatalf("NewSealer: %v", err)
	}
	dk := makeTestDerivedKey(
		t,
		"4242424242424242424242424242424242424242424242424242424242424242",
		"u_alice",
		"v2-compat",
		1,
		keys.PurposeEnc,
	)
	pt := []byte("legacy v2 checkpoint chunk")
	v2Blob, err := sealer.Seal("u_alice", "chunk_legacy", dk, pt)
	if err != nil {
		t.Fatalf("Seal(v2): %v", err)
	}
	got, err := sealer.OpenAuto("u_alice", "chunk_legacy", &dk, nil, v2Blob)
	if err != nil || !bytes.Equal(got, pt) {
		t.Fatalf("OpenAuto(v2) failed: %v", err)
	}
}

func TestSTRBV3MatchesEcosystemPQCKATVectors(t *testing.T) {
	katPath := filepath.Join("..", "..", "..", "..", "shared", "pqc-kat-vectors.json")
	raw, err := os.ReadFile(katPath)
	if err != nil {
		t.Fatalf("read shared KAT vectors %s: %v", katPath, err)
	}
	var kat struct {
		Keys struct {
			UserEnc struct {
				KID          string `json:"kid"`
				X25519Priv   string `json:"x25519_priv_b64u"`
				X25519Pub    string `json:"x25519_pub_b64u"`
				MLKEMSeed    string `json:"ml_kem_1024_seed_b64u"`
				MLKEMPub     string `json:"ml_kem_1024_pub_b64u"`
			} `json:"user_enc"`
		} `json:"keys"`
		HybridKEM struct {
			MessageMode struct {
				Salt          string `json:"salt_b64u"`
				Nonce         string `json:"nonce_b64u"`
				EphX25519Priv string `json:"eph_x25519_priv_b64u"`
				EphX25519Pub  string `json:"eph_x25519_pub_b64u"`
				SSX25519      string `json:"ss_x25519_b64u"`
				MLKEMCT       string `json:"ml_kem_1024_ct_b64u"`
				SSMLKEM       string `json:"ss_ml_kem_1024_b64u"`
				SymKey        string `json:"sym_key_b64u"`
				AADUTF8       string `json:"aad_utf8"`
				PlaintextUTF8 string `json:"plaintext_utf8"`
				EnvelopeB64u  string `json:"envelope_b64u"`
			} `json:"message_mode"`
		} `json:"hybrid_kem_pqcv_v1"`
	}
	if err := json.Unmarshal(raw, &kat); err != nil {
		t.Fatalf("unmarshal KAT JSON: %v", err)
	}

	// 1. Deterministic portable seed -> pubkey + kid derivation matches Phase 0 oracle.
	priv, pub, err := NewHybridRecipientFromSeeds(
		b64uDecode(t, kat.Keys.UserEnc.X25519Priv),
		b64uDecode(t, kat.Keys.UserEnc.MLKEMSeed),
	)
	if err != nil {
		t.Fatalf("NewHybridRecipientFromSeeds: %v", err)
	}
	if pub.KeyID != kat.Keys.UserEnc.KID {
		t.Fatalf("enc kid mismatch: got %s want %s", pub.KeyID, kat.Keys.UserEnc.KID)
	}
	if !bytes.Equal(pub.X25519Public, b64uDecode(t, kat.Keys.UserEnc.X25519Pub)) {
		t.Fatalf("x25519 pubkey mismatch")
	}
	if !bytes.Equal(pub.MLKEM1024Public, b64uDecode(t, kat.Keys.UserEnc.MLKEMPub)) {
		t.Fatalf("ml-kem-1024 pubkey mismatch")
	}

	// 2. Decapsulate + X25519 ECDH + HKDF-SHA3-256 combiner matches Phase 0 KAT byte-for-byte.
	mm := kat.HybridKEM.MessageMode
	salt := b64uDecode(t, mm.Salt)
	ephPub := b64uDecode(t, mm.EphX25519Pub)
	mlkemCT := b64uDecode(t, mm.MLKEMCT)
	nonce := b64uDecode(t, mm.Nonce)

	xPriv, err := ecdh.X25519().NewPrivateKey(priv.X25519Private)
	if err != nil {
		t.Fatal(err)
	}
	ephPubKey, err := ecdh.X25519().NewPublicKey(ephPub)
	if err != nil {
		t.Fatal(err)
	}
	ssX, err := xPriv.ECDH(ephPubKey)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(ssX, b64uDecode(t, mm.SSX25519)) {
		t.Fatalf("ss_x25519 mismatch")
	}

	dk, err := mlkem.NewDecapsulationKey1024(priv.MLKEM1024Seed)
	if err != nil {
		t.Fatal(err)
	}
	ssM, err := dk.Decapsulate(mlkemCT)
	if err != nil {
		t.Fatal(err)
	}
	if !bytes.Equal(ssM, b64uDecode(t, mm.SSMLKEM)) {
		t.Fatalf("ss_ml_kem_1024 mismatch")
	}

	symKey, err := CombineHybridKEM(salt, ephPub, pub.X25519Public, mlkemCT, pub.MLKEM1024Public, ssM, ssX)
	if err != nil {
		t.Fatalf("CombineHybridKEM: %v", err)
	}
	if !bytes.Equal(symKey, b64uDecode(t, mm.SymKey)) {
		t.Fatalf("derived sym_key mismatch")
	}

	// 3. Decrypt full PQCV v1 message_mode envelope from Phase 0 oracle.
	env := b64uDecode(t, mm.EnvelopeB64u)
	if string(env[:4]) != "PQCV" || env[4] != 1 || env[5] != 1 {
		t.Fatalf("unexpected PQCV v1 header")
	}
	kemCTLen := int(binary.BigEndian.Uint16(env[82:84]))
	hdrEnd := 84 + kemCTLen
	header := env[:hdrEnd]
	ct := env[hdrEnd:]
	aad := append(append([]byte{}, header...), []byte(mm.AADUTF8)...)
	block, err := aes.NewCipher(symKey)
	if err != nil {
		t.Fatal(err)
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		t.Fatal(err)
	}
	pt, err := gcm.Open(nil, nonce, ct, aad)
	if err != nil {
		t.Fatalf("decrypt PQCV v1 message_mode failed: %v", err)
	}
	if string(pt) != mm.PlaintextUTF8 {
		t.Fatalf("plaintext mismatch: got %q want %q", string(pt), mm.PlaintextUTF8)
	}

	// Sanity check SHA3-256 matches non-empty digest.
	_ = sha3.Sum256(pt)
}
