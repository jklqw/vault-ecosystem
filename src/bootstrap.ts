import type { DriveSyncAdapter, MemoirBridgeAdapter } from './adapters/contracts';
import { HttpDriveAdapter } from './adapters/httpDriveAdapter';
import { HttpMemoirAdapter } from './adapters/httpMemoirAdapter';
import { LocalMockDriveAdapter } from './adapters/localMockDrive';
import { LocalMockMemoirAdapter } from './adapters/localMockMemoir';
import { VaultCryptoEngine } from './core/crypto/engine';
import { LocalVaultStore } from './core/storage/vaultDb';
import { VaultController } from './core/vault/vaultController';

/**
 * Single composition root for Calendar Vault.
 * Defaults to offline localStorage simulators for local dev.
 * Set `VITE_USE_REAL_DRIVE=true` and `VITE_DRIVE_URL=https://...` to connect to
 * Drive's Phase 2 ZK v2 endpoints (`/api/v1/vault/bootstrap`, `/api/v1/blobs/*`).
 */
const useRealDrive = import.meta.env.VITE_USE_REAL_DRIVE === 'true';
const driveBaseUrl = import.meta.env.VITE_DRIVE_URL ?? '';
const memoirApiBaseUrl = import.meta.env.VITE_MEMOIR_URL ?? undefined;

const getDriveToken = () => localStorage.getItem('jklqw_drive_jwt') ?? '';
const getMemoirToken = () => localStorage.getItem('jklqw_memoir_jwt') ?? '';

const cryptoEngine = new VaultCryptoEngine();
const localStore = new LocalVaultStore();

const driveAdapter: DriveSyncAdapter =
  useRealDrive && driveBaseUrl
    ? new HttpDriveAdapter({ baseUrl: driveBaseUrl, getAuthToken: getDriveToken })
    : new LocalMockDriveAdapter();

const memoirAdapter: MemoirBridgeAdapter =
  useRealDrive && driveBaseUrl
    ? new HttpMemoirAdapter(
        {
          driveBaseUrl,
          getDriveAuthToken: getDriveToken,
          memoirApiBaseUrl,
          getMemoirAuthToken: memoirApiBaseUrl ? getMemoirToken : undefined,
        },
        cryptoEngine
      )
    : new LocalMockMemoirAdapter(cryptoEngine);

export const vault = new VaultController(
  cryptoEngine,
  localStore,
  driveAdapter,
  memoirAdapter
);
