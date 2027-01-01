-- Phase 5: Hybrid PQC E2EE Workspaces & Hashed Share Tokens

-- 1. User PQC public keys (never private keys)
ALTER TABLE "User"
  ADD COLUMN "encKeyKid" TEXT,
  ADD COLUMN "signKeyKid" TEXT,
  ADD COLUMN "encPublicKeyJson" TEXT,
  ADD COLUMN "signPublicKeyJson" TEXT;

-- 2. Board E2EE flags + hashed shareTokenHash migration
ALTER TABLE "Board"
  ADD COLUMN "isEncrypted" BOOLEAN NOT NULL DEFAULT false,
  ADD COLUMN "encryptionVersion" INTEGER,
  ADD COLUMN "shareTokenHash" TEXT;

-- Hash any existing plaintext share tokens using SHA-256 hex before dropping plaintext column
UPDATE "Board"
SET "shareTokenHash" = encode(sha256(convert_to("shareToken", 'UTF8')), 'hex')
WHERE "shareToken" IS NOT NULL;

DROP INDEX IF EXISTS "Board_shareToken_key";
ALTER TABLE "Board" DROP COLUMN "shareToken";
CREATE UNIQUE INDEX "Board_shareTokenHash_key" ON "Board"("shareTokenHash");

-- 3. Per-member Mode A wrapped BoardKey (ML-KEM-1024+X25519+AES-256-GCM)
ALTER TABLE "BoardMember"
  ADD COLUMN "wrappedBoardKey" TEXT;

-- 4. Opaque encrypted Yjs update storage (never decoded by server-side Y.applyUpdate)
CREATE TABLE "BoardEncryptedUpdate" (
  "id" TEXT NOT NULL,
  "boardId" TEXT NOT NULL,
  "seq" INTEGER NOT NULL,
  "authorId" TEXT,
  "envelopeJson" TEXT NOT NULL,
  "sizeBytes" INTEGER NOT NULL,
  "createdAt" TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT "BoardEncryptedUpdate_pkey" PRIMARY KEY ("id")
);

CREATE UNIQUE INDEX "BoardEncryptedUpdate_boardId_seq_key" ON "BoardEncryptedUpdate"("boardId", "seq");
CREATE INDEX "BoardEncryptedUpdate_boardId_seq_idx" ON "BoardEncryptedUpdate"("boardId", "seq");

ALTER TABLE "BoardEncryptedUpdate"
  ADD CONSTRAINT "BoardEncryptedUpdate_boardId_fkey"
  FOREIGN KEY ("boardId") REFERENCES "Board"("id") ON DELETE CASCADE ON UPDATE CASCADE;
