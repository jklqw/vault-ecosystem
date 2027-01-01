import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { UnauthorizedException, type ExecutionContext } from '@nestjs/common';
import { describe, expect, it, vi } from 'vitest';
import { AuthGuard } from '../src/auth/guards/auth.guard.js';
import { BackupsService } from '../src/backups/backups.service.js';
import type { PrismaService } from '../src/prisma/prisma.service.js';
import type { RedisService } from '../src/redis/redis.service.js';
import type { StorageService } from '../src/storage/storage.service.js';

function makeContext(headers: Record<string, string> = {}, cookies: Record<string, string> = {}): ExecutionContext {
  const req = { headers, cookies };
  return {
    switchToHttp: () => ({
      getRequest: () => req,
    }),
  } as unknown as ExecutionContext;
}

describe('MEMOIR Phase 4 Audit Bug Fixes (Unit Verification)', () => {
  const rootDir = path.resolve(__dirname, '../../..');

  it('1. main.ts configures express.json({ limit: "16mb" }) and bodyParser: false', () => {
    const mainSrc = fs.readFileSync(path.join(rootDir, 'apps/api/src/main.ts'), 'utf-8');
    expect(mainSrc).toContain('bodyParser: false');
    expect(mainSrc).toContain("express.json({ limit: '16mb' })");
    expect(mainSrc).toContain("express.urlencoded({ limit: '16mb', extended: true })");
  });

  it('2. AuthGuard rejects tokens present in Redis denylist and falls back cleanly if Redis fails', async () => {
    const rawToken = 'memoir_s_test_token_123';
    const tokenHash = crypto.createHash('sha256').update(rawToken).digest('hex');

    const activeSession = {
      id: 'sess-1',
      userId: 'user-1',
      tokenHash,
      revokedAt: null,
      expiresAt: new Date(Date.now() + 60_000),
      lastSeenAt: new Date(),
      user: { id: 'user-1', accountStatus: 'ACTIVE' },
    };

    const prismaMock = {
      session: {
        findUnique: vi.fn().mockResolvedValue(activeSession),
        update: vi.fn().mockResolvedValue(activeSession),
      },
    } as unknown as PrismaService;

    // 2a. Revoked in Redis -> MUST throw UnauthorizedException without trusting DB
    const revokedRedis = {
      get: vi.fn().mockResolvedValue('1'),
    } as unknown as RedisService;
    const guardRevoked = new AuthGuard(prismaMock, revokedRedis);
    await expect(
      guardRevoked.canActivate(makeContext({}, { memoir_session: rawToken })),
    ).rejects.toThrow(UnauthorizedException);
    expect(revokedRedis.get).toHaveBeenCalledWith(`session:revoked:${tokenHash}`);

    // 2b. Redis unavailable -> fail-safe to authoritative DB check
    const failingRedis = {
      get: vi.fn().mockRejectedValue(new Error('ECONNREFUSED')),
    } as unknown as RedisService;
    const guardFallback = new AuthGuard(prismaMock, failingRedis);
    await expect(
      guardFallback.canActivate(makeContext({}, { memoir_session: rawToken })),
    ).resolves.toBe(true);
  });

  it('3. BackupsService exports and restores encrypted attachment binary blobs via StorageService', async () => {
    const blobStore = new Map<string, Buffer>();
    const storageKey = `${crypto.randomUUID()}.enc`;
    const originalBlob = crypto.randomBytes(2048);
    blobStore.set(storageKey, originalBlob);

    const vaultRow = {
      kdfAlgorithm: 'ARGON2ID',
      kdfSalt: 'salt-b64u-0123456789abcdef',
      kdfMemory: 65536,
      kdfIterations: 3,
      kdfParallelism: 1,
      wrapAlgorithm: 'AES-256-GCM',
      envelopeVersion: 1,
      wrappedDek: 'wrapped-dek',
      wrappedDekNonce: 'wrapped-nonce',
      recoverySalt: 'rec-salt-0123456789abcdef',
      recoveryWrappedDek: 'rec-wrapped',
      recoveryNonce: 'rec-nonce',
      recoveryKeyFingerprint: 'fp-1234',
    };

    const attRow = {
      id: crypto.randomUUID(),
      userId: 'user-a',
      memoryId: null,
      isVaultItem: true,
      storageKey,
      byteSize: originalBlob.length,
      wrappedFileKey: 'wfk',
      fileKeyNonce: 'fkn',
      encryptedMetadata: 'em',
      metaNonce: 'mn',
      fileNonce: 'fn',
      createdAt: new Date('2026-12-01T00:00:00.000Z'),
      updatedAt: new Date('2026-12-01T00:00:00.000Z'),
    };

    const createdAttachments: Array<Record<string, unknown>> = [];
    const prismaMock = {
      userVault: {
        findUnique: vi.fn().mockImplementation(({ where }: { where: { userId: string } }) =>
          where.userId === 'user-a' ? Promise.resolve(vaultRow) : Promise.resolve(null),
        ),
        create: vi.fn().mockResolvedValue(vaultRow),
      },
      memory: {
        findMany: vi.fn().mockResolvedValue([]),
        findUnique: vi.fn().mockResolvedValue(null),
        findFirst: vi.fn().mockResolvedValue(null),
      },
      attachment: {
        findMany: vi.fn().mockResolvedValue([attRow]),
        findUnique: vi.fn().mockImplementation(({ where }: { where: { id?: string; storageKey?: string } }) => {
          if (where.id === attRow.id) return Promise.resolve(attRow);
          if (where.storageKey === storageKey) return Promise.resolve(attRow);
          return Promise.resolve(null);
        }),
        create: vi.fn().mockImplementation(({ data }: { data: Record<string, unknown> }) => {
          createdAttachments.push(data);
          return Promise.resolve(data);
        }),
      },
      backup: { create: vi.fn().mockResolvedValue({ id: 'bkp-1' }) },
      securityEvent: { create: vi.fn().mockResolvedValue({}) },
    } as unknown as PrismaService;

    const storageMock = {
      generateStorageKey: () => `${crypto.randomUUID()}.enc`,
      getFile: vi.fn().mockImplementation(async (key: string) => {
        const b = blobStore.get(key);
        if (!b) throw new Error('ENOENT');
        return b;
      }),
      saveFile: vi.fn().mockImplementation(async (key: string, data: Buffer) => {
        blobStore.set(key, data);
      }),
    } as unknown as StorageService;

    const backups = new BackupsService(prismaMock, storageMock);
    const exported = await backups.exportBackup('user-a');
    expect(exported.attachments).toHaveLength(1);
    expect(exported.attachments[0]!.encryptedDataBase64).toBe(originalBlob.toString('base64'));

    const restoreResult = await backups.importBackup('user-b', exported);
    expect(restoreResult.restoredAttachmentsCount).toBe(1);
    expect(storageMock.saveFile).toHaveBeenCalledTimes(1);
    const savedKey = createdAttachments[0]!.storageKey as string;
    expect(savedKey.endsWith('.enc')).toBe(true);
    expect(savedKey).not.toBe(storageKey); // Isolated key for user-b
    expect(blobStore.get(savedKey)).toEqual(originalBlob);
  });

  it('4. Dockerfiles copy tsconfig.base.json (and never nonexistent root tsconfig.json)', () => {
    for (const rel of ['infra/docker/api.Dockerfile', 'infra/docker/web.Dockerfile']) {
      const text = fs.readFileSync(path.join(rootDir, rel), 'utf-8');
      expect(text).toContain('COPY tsconfig.base.json ./');
      expect(text).not.toMatch(/COPY tsconfig\.json\s/);
    }
    expect(fs.existsSync(path.join(rootDir, 'tsconfig.base.json'))).toBe(true);
  });
});
