import type { EncryptedEnvelope } from '../domain/types';

const DB_NAME = 'zk_calendar_vault_db';
const DB_VERSION = 1;
const STORE_ENVELOPES = 'envelopes';
const STORE_META = 'meta';

function openVaultDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(DB_NAME, DB_VERSION);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(STORE_ENVELOPES)) {
        const store = db.createObjectStore(STORE_ENVELOPES, { keyPath: 'id' });
        store.createIndex('by_updatedAt', 'updatedAt');
      }
      if (!db.objectStoreNames.contains(STORE_META)) {
        db.createObjectStore(STORE_META, { keyPath: 'key' });
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

export class LocalVaultStore {
  async getMeta<T>(key: string): Promise<T | null> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_META, 'readonly');
      const req = tx.objectStore(STORE_META).get(key);
      req.onsuccess = () => resolve(req.result ? (req.result.value as T) : null);
      req.onerror = () => reject(req.error);
    });
  }

  async setMeta<T>(key: string, value: T): Promise<void> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_META, 'readwrite');
      tx.objectStore(STORE_META).put({ key, value });
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  }

  async putEnvelope(envelope: EncryptedEnvelope): Promise<void> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_ENVELOPES, 'readwrite');
      tx.objectStore(STORE_ENVELOPES).put(envelope);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  }

  async getEnvelope(id: string): Promise<EncryptedEnvelope | null> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_ENVELOPES, 'readonly');
      const req = tx.objectStore(STORE_ENVELOPES).get(id);
      req.onsuccess = () => resolve((req.result as EncryptedEnvelope | undefined) ?? null);
      req.onerror = () => reject(req.error);
    });
  }

  async getAllEnvelopes(): Promise<EncryptedEnvelope[]> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction(STORE_ENVELOPES, 'readonly');
      const req = tx.objectStore(STORE_ENVELOPES).getAll();
      req.onsuccess = () => resolve(req.result as EncryptedEnvelope[]);
      req.onerror = () => reject(req.error);
    });
  }

  async clearAll(): Promise<void> {
    const db = await openVaultDb();
    return new Promise((resolve, reject) => {
      const tx = db.transaction([STORE_ENVELOPES, STORE_META], 'readwrite');
      tx.objectStore(STORE_ENVELOPES).clear();
      tx.objectStore(STORE_META).clear();
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  }
}
