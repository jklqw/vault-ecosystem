import React, { useEffect, useState } from 'react';
import type { DriveBlobMeta } from '../../adapters/contracts';
import type { SyncReport } from '../../core/domain/types';
import type { VaultController } from '../../core/vault/vaultController';

interface VaultInspectorModalProps {
  vault: VaultController;
  onSyncNow: () => Promise<void>;
  onClose: () => void;
}

export const VaultInspectorModal: React.FC<VaultInspectorModalProps> = ({
  vault,
  onSyncNow,
  onClose,
}) => {
  const [meta, setMeta] = useState<{
    vaultId: string | null;
    deviceId: string | null;
    lastSync: SyncReport | null;
  }>({ vaultId: null, deviceId: null, lastSync: null });

  const [blobs, setBlobs] = useState<Array<DriveBlobMeta & { previewJson: string }>>([]);
  const [selectedBlob, setSelectedBlob] = useState<string | null>(null);
  const [statusMsg, setStatusMsg] = useState<string | null>(null);

  async function refresh() {
    const [m, b] = await Promise.all([
      vault.getVaultMetadata(),
      vault.listRemoteDriveBlobs(),
    ]);
    setMeta(m);
    setBlobs(b);
  }

  useEffect(() => {
    void refresh();
  }, []);

  async function handleExport() {
    const json = await vault.exportEncryptedBackup();
    const blob = new Blob([json], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `calendar-vault-${new Date().toISOString().slice(0, 10)}.zkcal.json`;
    a.click();
    URL.revokeObjectURL(url);
    setStatusMsg('پشتیبان رمزنگاری‌شده با موفقیت دانلود شد.');
  }

  const activeBlob = blobs.find((b) => b.blobId === selectedBlob);

  return (
    <div className="modal-backdrop" onClick={onClose}>
      <div className="modal modal-lg" onClick={(e) => e.stopPropagation()}>
        <div className="modal-header">
          <h3>Zero-Knowledge Vault &amp; Drive Inspector</h3>
          <button type="button" className="icon-del" onClick={onClose}>
            ×
          </button>
        </div>

        <div className="modal-body inspector-body">
          <div className="kv-grid">
            <div className="kv-item">
              <span className="kv-label">Vault ID</span>
              <code className="kv-val">{meta.vaultId ?? '—'}</code>
            </div>
            <div className="kv-item">
              <span className="kv-label">Device ID</span>
              <code className="kv-val">{meta.deviceId ?? '—'}</code>
            </div>
            <div className="kv-item">
              <span className="kv-label">Drive Adapter</span>
              <code className="kv-val">{vault.driveAdapter.adapterName}</code>
            </div>
            <div className="kv-item">
              <span className="kv-label">MEMOIR Adapter</span>
              <code className="kv-val">{vault.memoirAdapter.adapterName}</code>
            </div>
            <div className="kv-item">
              <span className="kv-label">Master KDF</span>
              <code className="kv-val">
                {vault.cryptoEngine.kdf.algorithm} (
                {vault.cryptoEngine.kdf.iterations ?? 'custom'})
              </code>
            </div>
            <div className="kv-item">
              <span className="kv-label">Active HKDF Domains</span>
              <code className="kv-val">
                {vault.cryptoEngine.getActiveDomains().join(', ') || 'none'}
              </code>
            </div>
          </div>

          {meta.lastSync && (
            <div className="sync-summary-box">
              آخرین سینک: <strong>{new Date(meta.lastSync.syncedAt).toLocaleString()}</strong> •
              ارسال: {meta.lastSync.pushed} • دریافت: {meta.lastSync.pulled} • حل تعارض:{' '}
              {meta.lastSync.conflictsResolved} • کل Blobهای Drive: {meta.lastSync.remoteBlobCount}
            </div>
          )}

          <div className="inspector-actions">
            <button
              type="button"
              className="btn btn-primary"
              onClick={async () => {
                await onSyncNow();
                await refresh();
                setStatusMsg('سینک رمزنگاری‌شده با Drive انجام شد.');
              }}
            >
              سینک فوری با Drive
            </button>
            <button type="button" className="btn btn-ghost" onClick={handleExport}>
              دانلود پشتیبان رمزنگاری‌شده (.zkcal.json)
            </button>
          </div>

          {statusMsg && <div className="alert-info">{statusMsg}</div>}

          <div className="blob-inspector">
            <h4>بسته‌های رمزنگاری‌شده روی Drive ({blobs.length})</h4>
            <p className="empty-hint">
              نام هر رکورد با HMAC-SHA256 کور شده است؛ سرور Drive هیچ متادیتایی از تاریخ، عنوان یا
              خاطرات نمی‌بیند.
            </p>

            {blobs.length === 0 ? (
              <div className="empty-hint">
                هنوز هیچ بسته‌ای روی Drive سینک نشده است. روی «سینک فوری با Drive» کلیک کنید.
              </div>
            ) : (
              <div className="blob-list">
                {blobs.map((b) => (
                  <button
                    key={b.blobId}
                    type="button"
                    className={`blob-item ${selectedBlob === b.blobId ? 'active' : ''}`}
                    onClick={() => setSelectedBlob(b.blobId)}
                  >
                    <code>{b.blobId}</code>
                    <span className="muted-mono">
                      {b.sizeBytes} B • {b.etag}
                    </span>
                  </button>
                ))}
              </div>
            )}

            {activeBlob && (
              <pre className="ciphertext-preview">{activeBlob.previewJson}</pre>
            )}
          </div>
        </div>
      </div>
    </div>
  );
};
