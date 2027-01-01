export const SPEC_VERSION = '2.0.0';

export const ALG_MODE_A = 'ML-KEM-1024+X25519+AES-256-GCM';
export const ALG_MODE_B = 'PQC-EPOCH-AES-256-GCM';
export const SERVER_SIG_ALG = 'HYBRID-MLDSA87-ED25519';

export const ARGON2ID_MEMORY_KIB = 65536;
export const ARGON2ID_TIME_COST = 3;
export const ARGON2ID_PARALLELISM = 1;
export const ARGON2ID_HASH_LEN = 32;
export const ARGON2ID_SALT_LEN = 32;

export const LEGACY_PBKDF2_ITERATIONS = 600_000;

export const ECOSYSTEM_HKDF_SALT_V2 = 'jklqw-zero-knowledge-ecosystem-v2';
export const ECOSYSTEM_HKDF_SALT_V1 = 'jklqw-zero-knowledge-ecosystem-v1';

export const INFO_PASSPHRASE_KEK = 'jklqw:zk:v2:passphrase-kek';
export const INFO_RECOVERY_KEK = 'jklqw:zk:v2:recovery-kek';
export const INFO_BLIND_ID_V2 = 'ecosystem:drive:blind-id:v2';
export const INFO_BLIND_ID_V1 = 'ecosystem:drive:blind-id:v1';

export const DOMAIN_KEM = 'PQC-VAULT-v1-HYBRID-KEM';
export const DOMAIN_SIG = 'PQC-VAULT-v1-HYBRID-SIG';
export const DOMAIN_SEAL = 'PQC-VAULT-v1-SEALED-MSG';

export const PQCV_MAGIC = new Uint8Array([0x50, 0x51, 0x43, 0x56]); // "PQCV"
export const PQCV_VERSION = 1;
export const PQCV_MODE_MESSAGE = 1;
export const PQCV_MODE_STREAM_FILE = 2;
export const PQCV_MODE_SEALED_MESSAGE = 3;
export const DEFAULT_STREAM_CHUNK_SIZE = 64 * 1024;

export const ML_KEM_1024_SEED_LEN = 64;
export const ML_KEM_1024_PUB_LEN = 1568;
export const ML_KEM_1024_CT_LEN = 1568;
export const ML_DSA_87_SEED_LEN = 32;
export const ML_DSA_87_PUB_LEN = 2592;
export const ML_DSA_87_SIG_LEN = 4627;
export const X25519_KEY_LEN = 32;
export const ED25519_KEY_LEN = 32;
export const ED25519_SIG_LEN = 64;
export const HYBRID_SIG_LEN = 4 + 1 + 2 + 2 + ED25519_SIG_LEN + ML_DSA_87_SIG_LEN; // 4700
export const KEM_CT_COMPOSITE_LEN = 32 + 32 + ML_KEM_1024_CT_LEN; // 1632

export const MODULE_DOMAIN_INFO_V2 = {
  verifier: 'ecosystem:vault:verifier:v2',
  manifest: 'ecosystem:drive:sync:v2',
  calendar: 'ecosystem:calendar:data:v2',
  memoir: 'ecosystem:memoir:bridge:v2',
  syncboard: 'ecosystem:syncboard:data:v2',
  gallery: 'ecosystem:gallery:data:v2',
  gallery_chunk: 'ecosystem:gallery:data:v2',
  contacts: 'ecosystem:contacts:data:v2',
  sms: 'ecosystem:sms:data:v2',
  calls: 'ecosystem:calls:data:v2',
  bookmarks: 'ecosystem:bookmarks:data:v2',
  aichat: 'ecosystem:ai-chat:data:v2',
} as const;

export const MODULE_DOMAIN_INFO_V1 = {
  verifier: 'ecosystem:vault:verifier:v1',
  manifest: 'ecosystem:drive:sync:v1',
  calendar: 'ecosystem:calendar:data:v1',
  memoir: 'ecosystem:memoir:bridge:v1',
  syncboard: 'ecosystem:syncboard:data:v1',
  gallery: 'ecosystem:gallery:data:v1',
  gallery_chunk: 'ecosystem:gallery:data:v1',
  contacts: 'ecosystem:contacts:data:v1',
  sms: 'ecosystem:sms:data:v1',
  calls: 'ecosystem:calls:data:v1',
  bookmarks: 'ecosystem:bookmarks:data:v1',
  aichat: 'ecosystem:ai-chat:data:v1',
} as const;

export type EcosystemNamespace = keyof typeof MODULE_DOMAIN_INFO_V2;

export const MODULE_PREFIX_MAP: Record<Exclude<EcosystemNamespace, 'verifier' | 'manifest'>, string> = {
  calendar: 'cal',
  memoir: 'mem',
  syncboard: 'sbd',
  gallery: 'gal',
  gallery_chunk: 'gal',
  contacts: 'cnt',
  sms: 'sms',
  calls: 'call',
  bookmarks: 'bmk',
  aichat: 'ai',
};

export const EMPTY_SHA256_HEX = 'e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855';
