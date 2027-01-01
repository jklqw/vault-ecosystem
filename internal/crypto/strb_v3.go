package crypto

import (
	"crypto/aes"
	"crypto/cipher"
	"crypto/ecdh"
	"crypto/hkdf"
	"crypto/mlkem"
	"crypto/rand"
	"crypto/sha3"
	"crypto/subtle"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"io"

	"github.com/jklqw/strata/internal/keys"
)

const (
	// FormatVersionV3 identifies the Hybrid PQC STRB v3 blob envelope (ML-KEM-1024 + X25519 + AES-256-GCM).
	FormatVersionV3 uint8 = 3
	// CipherHybridMLKEM1024X25519AES256GCM identifies the STRB v3 hybrid KEM+AEAD suite.
	CipherHybridMLKEM1024X25519AES256GCM CipherID = 3

	// DomainKEM matches ECOSYSTEM_PQC_SPEC.md §6.1 byte-for-byte.
	DomainKEM = "PQC-VAULT-v1-HYBRID-KEM"

	aadDomainV3 = "strata/v3/blob-aad"

	HybridSaltSize          = 32
	HybridX25519KeySize     = 32
	HybridMLKEM1024SeedSize = 64
	HybridMLKEM1024PubSize  = 1568
	HybridMLKEM1024CTSize   = 1568
	HybridAESGCMNonceSize   = 12
)

// HybridRecipientPublicKey holds the portable public keys for STRB v3 encryption.
type HybridRecipientPublicKey struct {
	X25519Public    []byte // 32 bytes
	MLKEM1024Public []byte // 1568 bytes
	KeyID           string // 16 lowercase hex chars per ECOSYSTEM_PQC_SPEC.md §3
}

// HybridRecipientPrivateKey holds the portable seed-based private keys for STRB v3 decryption.
type HybridRecipientPrivateKey struct {
	X25519Private []byte // 32 bytes
	MLKEM1024Seed []byte // 64 bytes (FIPS 203 d || z)
	KeyID         string // 16 lowercase hex chars per ECOSYSTEM_PQC_SPEC.md §3
}

// ParsedBlobV3 holds validated slices pointing into a STRB v3 envelope.
type ParsedBlobV3 struct {
	Header       Header
	Salt         []byte // 32 bytes
	EphX25519Pub []byte // 32 bytes
	MLKEM1024CT  []byte // 1568 bytes
	Nonce        []byte // 12 bytes
	Ciphertext   []byte // includes trailing 16-byte GCM tag
	HeaderBytes  []byte // full authenticated header prefix
}

// ComputeEncKID computes the deterministic 16-char lowercase hex encryption key ID
// per ECOSYSTEM_PQC_SPEC.md §3:
// hex(SHA3-256("enc:" || uint32_be(len(x25519Pub)) || x25519Pub || uint32_be(len(mlkemPub)) || mlkemPub))[0:16].
func ComputeEncKID(x25519Pub, mlkemPub []byte) (string, error) {
	if len(x25519Pub) != HybridX25519KeySize {
		return "", fmt.Errorf("%w: x25519 public key must be %d bytes (got %d)", ErrInvalidBlobFormat, HybridX25519KeySize, len(x25519Pub))
	}
	if len(mlkemPub) != HybridMLKEM1024PubSize {
		return "", fmt.Errorf("%w: ml-kem-1024 public key must be %d bytes (got %d)", ErrInvalidBlobFormat, HybridMLKEM1024PubSize, len(mlkemPub))
	}
	h := sha3.New256()
	var lenBuf [4]byte
	h.Write([]byte("enc:"))
	binary.BigEndian.PutUint32(lenBuf[:], uint32(len(x25519Pub)))
	h.Write(lenBuf[:])
	h.Write(x25519Pub)
	binary.BigEndian.PutUint32(lenBuf[:], uint32(len(mlkemPub)))
	h.Write(lenBuf[:])
	h.Write(mlkemPub)
	sum := h.Sum(nil)
	return hex.EncodeToString(sum[:])[:16], nil
}

// GenerateHybridRecipientKeypair generates a fresh portable-seed ML-KEM-1024 + X25519 keypair.
func GenerateHybridRecipientKeypair() (*HybridRecipientPrivateKey, *HybridRecipientPublicKey, error) {
	x25519Priv := make([]byte, HybridX25519KeySize)
	if _, err := io.ReadFull(rand.Reader, x25519Priv); err != nil {
		return nil, nil, fmt.Errorf("crypto: generate x25519 key: %w", err)
	}
	mlkemSeed := make([]byte, HybridMLKEM1024SeedSize)
	if _, err := io.ReadFull(rand.Reader, mlkemSeed); err != nil {
		clear(x25519Priv)
		return nil, nil, fmt.Errorf("crypto: generate ml-kem-1024 seed: %w", err)
	}
	return NewHybridRecipientFromSeeds(x25519Priv, mlkemSeed)
}

// NewHybridRecipientFromSeeds deterministically derives a hybrid recipient keypair
// from portable 32-byte X25519 private scalar and 64-byte FIPS 203 ML-KEM-1024 seed (d || z).
func NewHybridRecipientFromSeeds(x25519Priv, mlkemSeed []byte) (*HybridRecipientPrivateKey, *HybridRecipientPublicKey, error) {
	if len(x25519Priv) != HybridX25519KeySize {
		return nil, nil, fmt.Errorf("%w: x25519 private key must be %d bytes", ErrInvalidBlobFormat, HybridX25519KeySize)
	}
	if len(mlkemSeed) != HybridMLKEM1024SeedSize {
		return nil, nil, fmt.Errorf("%w: ml-kem-1024 seed must be %d bytes", ErrInvalidBlobFormat, HybridMLKEM1024SeedSize)
	}
	xPriv, err := ecdh.X25519().NewPrivateKey(x25519Priv)
	if err != nil {
		return nil, nil, fmt.Errorf("%w: invalid x25519 private key: %w", ErrInvalidBlobFormat, err)
	}
	dk, err := mlkem.NewDecapsulationKey1024(mlkemSeed)
	if err != nil {
		return nil, nil, fmt.Errorf("%w: invalid ml-kem-1024 seed: %w", ErrInvalidBlobFormat, err)
	}
	xPub := xPriv.PublicKey().Bytes()
	mPub := dk.EncapsulationKey().Bytes()
	kid, err := ComputeEncKID(xPub, mPub)
	if err != nil {
		return nil, nil, err
	}
	privCopyX := make([]byte, len(x25519Priv))
	copy(privCopyX, x25519Priv)
	privCopyM := make([]byte, len(mlkemSeed))
	copy(privCopyM, mlkemSeed)
	return &HybridRecipientPrivateKey{
			X25519Private: privCopyX,
			MLKEM1024Seed: privCopyM,
			KeyID:         kid,
		}, &HybridRecipientPublicKey{
			X25519Public:    xPub,
			MLKEM1024Public: mPub,
			KeyID:           kid,
		}, nil
}

// CombineHybridKEM implements the exact transcript-bound HKDF-SHA3-256 hybrid KEM combiner
// from ECOSYSTEM_PQC_SPEC.md §6.1.
func CombineHybridKEM(
	salt,
	ephX25519Pub,
	recipientX25519Pub,
	mlkemCT,
	recipientMLKEMPub,
	ssMLKEM,
	ssX25519 []byte,
) ([]byte, error) {
	if len(salt) != HybridSaltSize {
		return nil, fmt.Errorf("%w: salt must be %d bytes", ErrInvalidBlobFormat, HybridSaltSize)
	}
	if len(ephX25519Pub) != HybridX25519KeySize || len(recipientX25519Pub) != HybridX25519KeySize {
		return nil, fmt.Errorf("%w: x25519 public keys must be %d bytes", ErrInvalidBlobFormat, HybridX25519KeySize)
	}
	if len(mlkemCT) != HybridMLKEM1024CTSize {
		return nil, fmt.Errorf("%w: ml-kem-1024 ciphertext must be %d bytes", ErrInvalidBlobFormat, HybridMLKEM1024CTSize)
	}
	if len(recipientMLKEMPub) != HybridMLKEM1024PubSize {
		return nil, fmt.Errorf("%w: ml-kem-1024 public key must be %d bytes", ErrInvalidBlobFormat, HybridMLKEM1024PubSize)
	}
	if len(ssMLKEM) != 32 || len(ssX25519) != 32 {
		return nil, fmt.Errorf("%w: shared secrets must be 32 bytes each", ErrInvalidBlobFormat)
	}

	ikm := make([]byte, 0, 64)
	ikm = append(ikm, ssMLKEM...)
	ikm = append(ikm, ssX25519...)
	defer clear(ikm)

	ctHash := sha3.Sum256(mlkemCT)
	pkHash := sha3.Sum256(recipientMLKEMPub)

	info := make([]byte, 0, len(DomainKEM)+32+32+32+32)
	info = append(info, DomainKEM...)
	info = append(info, ephX25519Pub...)
	info = append(info, recipientX25519Pub...)
	info = append(info, ctHash[:]...)
	info = append(info, pkHash[:]...)

	return hkdf.Key(sha3.New256, ikm, salt, string(info), 32)
}

// BuildAADV3 constructs canonical length-prefixed AAD for a STRB v3 envelope.
func BuildAADV3(ownerID, chunkID string, headerBytes []byte) ([]byte, error) {
	if err := keys.ValidateOwnerID(ownerID); err != nil {
		return nil, fmt.Errorf("%w: %w", ErrInvalidBlobFormat, err)
	}
	if err := ValidateChunkID(chunkID); err != nil {
		return nil, err
	}
	return encodeLenPrefixed(
		[]byte(aadDomainV3),
		[]byte(ownerID),
		[]byte(chunkID),
		headerBytes,
	), nil
}

// ParseBlobV3 strictly validates a STRB v3 envelope without payload allocations.
func ParseBlobV3(blob []byte, maxPlaintext int) (ParsedBlobV3, error) {
	if maxPlaintext <= 0 || maxPlaintext > HardMaxPlaintextSize {
		return ParsedBlobV3{}, fmt.Errorf("%w: invalid maxPlaintext %d", ErrBlobTooLarge, maxPlaintext)
	}
	if len(blob) < fixedHeaderLen {
		return ParsedBlobV3{}, ErrTruncatedBlob
	}
	if string(blob[:4]) != BlobMagic {
		return ParsedBlobV3{}, fmt.Errorf("%w: bad magic", ErrInvalidBlobFormat)
	}
	if blob[4] != FormatVersionV3 {
		return ParsedBlobV3{}, fmt.Errorf("%w: got %d", ErrUnsupportedVersion, blob[4])
	}
	if CipherID(blob[5]) != CipherHybridMLKEM1024X25519AES256GCM {
		return ParsedBlobV3{}, fmt.Errorf("%w: id=%d", ErrUnsupportedCipher, blob[5])
	}
	keyIDLen := int(blob[6])
	if keyIDLen == 0 || keyIDLen > MaxKeyIDLen {
		return ParsedBlobV3{}, fmt.Errorf("%w: invalid key_id_len %d", ErrInvalidBlobFormat, keyIDLen)
	}

	off := fixedHeaderLen
	if len(blob) < off+keyIDLen+HybridSaltSize+HybridX25519KeySize+2 {
		return ParsedBlobV3{}, ErrTruncatedBlob
	}
	keyID := string(blob[off : off+keyIDLen])
	if err := keys.ValidateKeyID(keyID); err != nil {
		return ParsedBlobV3{}, fmt.Errorf("%w: %w", ErrInvalidBlobFormat, err)
	}
	off += keyIDLen

	salt := blob[off : off+HybridSaltSize]
	off += HybridSaltSize
	ephXPub := blob[off : off+HybridX25519KeySize]
	off += HybridX25519KeySize
	kemCTLen := int(binary.BigEndian.Uint16(blob[off : off+2]))
	off += 2
	if kemCTLen != HybridMLKEM1024CTSize {
		return ParsedBlobV3{}, fmt.Errorf("%w: invalid ml-kem-1024 ct length %d", ErrInvalidBlobFormat, kemCTLen)
	}
	if len(blob) < off+kemCTLen+HybridAESGCMNonceSize+TagSize {
		return ParsedBlobV3{}, ErrTruncatedBlob
	}
	mlkemCT := blob[off : off+kemCTLen]
	off += kemCTLen
	nonce := blob[off : off+HybridAESGCMNonceSize]
	off += HybridAESGCMNonceSize

	ctAndTag := blob[off:]
	if len(ctAndTag)-TagSize > maxPlaintext {
		return ParsedBlobV3{}, fmt.Errorf("%w: ciphertext implies %d plaintext bytes (max %d)", ErrBlobTooLarge, len(ctAndTag)-TagSize, maxPlaintext)
	}

	return ParsedBlobV3{
		Header: Header{
			Version:  FormatVersionV3,
			CipherID: CipherHybridMLKEM1024X25519AES256GCM,
			KeyID:    keyID,
		},
		Salt:         salt,
		EphX25519Pub: ephXPub,
		MLKEM1024CT:  mlkemCT,
		Nonce:        nonce,
		Ciphertext:   ctAndTag,
		HeaderBytes:  blob[:off],
	}, nil
}

// SealV3 encrypts plaintext using a fresh hybrid ML-KEM-1024 + X25519 encapsulation
// and AES-256-GCM into a STRB v3 envelope.
func (s *Sealer) SealV3(ownerID, chunkID string, recipient *HybridRecipientPublicKey, plaintext []byte) ([]byte, error) {
	if recipient == nil {
		return nil, fmt.Errorf("%w: nil hybrid recipient public key", ErrInvalidBlobFormat)
	}
	if len(plaintext) > s.maxPlaintext {
		return nil, fmt.Errorf("%w: plaintext %d bytes exceeds max %d", ErrBlobTooLarge, len(plaintext), s.maxPlaintext)
	}
	if err := keys.ValidateOwnerID(ownerID); err != nil {
		return nil, fmt.Errorf("%w: %w", ErrInvalidBlobFormat, err)
	}
	if err := ValidateChunkID(chunkID); err != nil {
		return nil, err
	}
	kid := recipient.KeyID
	if kid == "" {
		var err error
		kid, err = ComputeEncKID(recipient.X25519Public, recipient.MLKEM1024Public)
		if err != nil {
			return nil, err
		}
	}
	if err := keys.ValidateKeyID(kid); err != nil {
		return nil, fmt.Errorf("%w: %w", ErrInvalidBlobFormat, err)
	}

	salt := make([]byte, HybridSaltSize)
	if _, err := io.ReadFull(rand.Reader, salt); err != nil {
		return nil, fmt.Errorf("crypto: generate salt: %w", err)
	}
	nonce := make([]byte, HybridAESGCMNonceSize)
	if _, err := io.ReadFull(rand.Reader, nonce); err != nil {
		return nil, fmt.Errorf("crypto: generate nonce: %w", err)
	}
	ephPriv, err := ecdh.X25519().GenerateKey(rand.Reader)
	if err != nil {
		return nil, fmt.Errorf("crypto: generate ephemeral x25519 key: %w", err)
	}
	recXPub, err := ecdh.X25519().NewPublicKey(recipient.X25519Public)
	if err != nil {
		return nil, fmt.Errorf("%w: invalid recipient x25519 public key: %w", ErrInvalidBlobFormat, err)
	}
	ssX, err := ephPriv.ECDH(recXPub)
	if err != nil {
		return nil, fmt.Errorf("crypto: x25519 ecdh: %w", err)
	}
	defer clear(ssX)

	ek, err := mlkem.NewEncapsulationKey1024(recipient.MLKEM1024Public)
	if err != nil {
		return nil, fmt.Errorf("%w: invalid recipient ml-kem-1024 public key: %w", ErrInvalidBlobFormat, err)
	}
	ssM, mlkemCT := ek.Encapsulate()
	defer clear(ssM)

	ephXPubBytes := ephPriv.PublicKey().Bytes()
	symKey, err := CombineHybridKEM(salt, ephXPubBytes, recipient.X25519Public, mlkemCT, recipient.MLKEM1024Public, ssM, ssX)
	if err != nil {
		return nil, err
	}
	defer clear(symKey)

	return s.sealV3WithHeader(ownerID, chunkID, kid, salt, ephXPubBytes, mlkemCT, nonce, symKey, plaintext)
}

func (s *Sealer) sealV3WithHeader(
	ownerID, chunkID, keyID string,
	salt, ephXPub, mlkemCT, nonce, symKey, plaintext []byte,
) ([]byte, error) {
	hdrLen := fixedHeaderLen + len(keyID) + HybridSaltSize + HybridX25519KeySize + 2 + len(mlkemCT) + HybridAESGCMNonceSize
	out := make([]byte, hdrLen, hdrLen+len(plaintext)+TagSize)
	copy(out[0:4], BlobMagic)
	out[4] = FormatVersionV3
	out[5] = uint8(CipherHybridMLKEM1024X25519AES256GCM)
	out[6] = uint8(len(keyID)) //nolint:gosec // ValidateKeyID caps at 128
	off := fixedHeaderLen
	copy(out[off:], keyID)
	off += len(keyID)
	copy(out[off:], salt)
	off += HybridSaltSize
	copy(out[off:], ephXPub)
	off += HybridX25519KeySize
	binary.BigEndian.PutUint16(out[off:off+2], uint16(len(mlkemCT))) //nolint:gosec // validated 1568 bytes
	off += 2
	copy(out[off:], mlkemCT)
	off += len(mlkemCT)
	copy(out[off:], nonce)

	aad, err := BuildAADV3(ownerID, chunkID, out)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(symKey)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	return gcm.Seal(out, nonce, plaintext, aad), nil
}

// OpenV3 validates and decrypts a STRB v3 hybrid PQC envelope.
func (s *Sealer) OpenV3(ownerID, chunkID string, recipient *HybridRecipientPrivateKey, blob []byte) ([]byte, error) {
	if recipient == nil {
		return nil, fmt.Errorf("%w: nil hybrid recipient private key", ErrInvalidBlobFormat)
	}
	parsed, err := ParseBlobV3(blob, s.maxPlaintext)
	if err != nil {
		return nil, err
	}
	xPriv, err := ecdh.X25519().NewPrivateKey(recipient.X25519Private)
	if err != nil {
		return nil, fmt.Errorf("%w: invalid x25519 private key: %w", ErrInvalidBlobFormat, err)
	}
	dk, err := mlkem.NewDecapsulationKey1024(recipient.MLKEM1024Seed)
	if err != nil {
		return nil, fmt.Errorf("%w: invalid ml-kem-1024 seed: %w", ErrInvalidBlobFormat, err)
	}
	recXPubBytes := xPriv.PublicKey().Bytes()
	recMPubBytes := dk.EncapsulationKey().Bytes()
	expectedKID := recipient.KeyID
	if expectedKID == "" {
		expectedKID, err = ComputeEncKID(recXPubBytes, recMPubBytes)
		if err != nil {
			return nil, err
		}
	}
	if subtle.ConstantTimeCompare([]byte(parsed.Header.KeyID), []byte(expectedKID)) != 1 {
		return nil, ErrAuthFailed
	}

	ephXPub, err := ecdh.X25519().NewPublicKey(parsed.EphX25519Pub)
	if err != nil {
		return nil, ErrAuthFailed
	}
	ssX, err := xPriv.ECDH(ephXPub)
	if err != nil {
		return nil, ErrAuthFailed
	}
	defer clear(ssX)

	ssM, err := dk.Decapsulate(parsed.MLKEM1024CT)
	if err != nil {
		return nil, ErrAuthFailed
	}
	defer clear(ssM)

	symKey, err := CombineHybridKEM(parsed.Salt, parsed.EphX25519Pub, recXPubBytes, parsed.MLKEM1024CT, recMPubBytes, ssM, ssX)
	if err != nil {
		return nil, err
	}
	defer clear(symKey)

	aad, err := BuildAADV3(ownerID, chunkID, parsed.HeaderBytes)
	if err != nil {
		return nil, err
	}
	block, err := aes.NewCipher(symKey)
	if err != nil {
		return nil, err
	}
	gcm, err := cipher.NewGCM(block)
	if err != nil {
		return nil, err
	}
	pt, err := gcm.Open(nil, parsed.Nonce, parsed.Ciphertext, aad)
	if err != nil {
		return nil, ErrAuthFailed
	}
	return pt, nil
}

// OpenAuto transparently decrypts either STRB v2 (symmetric) or STRB v3 (Hybrid PQC) envelopes.
func (s *Sealer) OpenAuto(
	ownerID, chunkID string,
	symKey *keys.DerivedKey,
	hybridPriv *HybridRecipientPrivateKey,
	blob []byte,
) ([]byte, error) {
	if len(blob) < fixedHeaderLen {
		return nil, ErrTruncatedBlob
	}
	if string(blob[:4]) != BlobMagic {
		return nil, fmt.Errorf("%w: bad magic", ErrInvalidBlobFormat)
	}
	switch blob[4] {
	case FormatVersion:
		if symKey == nil {
			return nil, fmt.Errorf("%w: STRB v2 blob requires symmetric key", ErrAuthFailed)
		}
		return s.Open(ownerID, chunkID, *symKey, blob)
	case FormatVersionV3:
		if hybridPriv == nil {
			return nil, fmt.Errorf("%w: STRB v3 blob requires hybrid private key", ErrAuthFailed)
		}
		return s.OpenV3(ownerID, chunkID, hybridPriv, blob)
	default:
		return nil, fmt.Errorf("%w: got %d", ErrUnsupportedVersion, blob[4])
	}
}
