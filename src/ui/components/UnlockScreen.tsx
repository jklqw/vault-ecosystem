import React, { useState } from 'react';
import type { VaultStatus } from '../../core/vault/vaultController';

interface UnlockScreenProps {
  status: Exclude<VaultStatus, 'unlocked'>;
  onInitialize: (passphrase: string) => Promise<void>;
  onUnlock: (passphrase: string) => Promise<void>;
  onImportBackup: (jsonText: string, passphrase: string) => Promise<void>;
  onWipeLocal: () => Promise<void>;
}

export const UnlockScreen: React.FC<UnlockScreenProps> = ({
  status,
  onInitialize,
  onUnlock,
  onImportBackup,
  onWipeLocal,
}) => {
  const [passphrase, setPassphrase] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [showImport, setShowImport] = useState(false);
  const [backupJson, setBackupJson] = useState('');

  const isSetup = status === 'uninitialized';

  async function handleSubmit(e: React.FormEvent) {
    e.preventDefault();
    setError(null);

    if (showImport) {
      if (!backupJson.trim()) {
        setError('فایل پشتیبان رمزنگاری‌شده (.zkcal.json) را انتخاب یا جای‌گذاری کنید.');
        return;
      }
      setBusy(true);
      try {
        await onImportBackup(backupJson, passphrase);
      } catch (err) {
        setError(err instanceof Error ? err.message : 'خطا در بازیابی پشتیبان.');
      } finally {
        setBusy(false);
      }
      return;
    }

    if (isSetup && passphrase !== confirm) {
      setError('رمز عبور و تکرار آن یکسان نیستند.');
      return;
    }

    setBusy(true);
    try {
      if (isSetup) {
        await onInitialize(passphrase);
      } else {
        await onUnlock(passphrase);
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'خطا در باز کردن Vault.');
    } finally {
      setBusy(false);
    }
  }

  function handleFileChange(e: React.ChangeEvent<HTMLInputElement>) {
    const file = e.target.files?.[0];
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      setBackupJson(String(reader.result ?? ''));
    };
    reader.readAsText(file);
  }

  return (
    <div className="unlock-page">
      <div className="unlock-card">
        <div className="unlock-badge">Zero-Knowledge Vault • AES-256-GCM + HKDF</div>
        <h1 className="unlock-title">Calendar Vault</h1>
        <p className="unlock-subtitle">
          {showImport
            ? 'بازیابی Vault رمزنگاری‌شده از فایل پشتیبان'
            : isSetup
              ? 'یک رمز عبور اصلی بسازید. کلید رمزنگاری فقط در دستگاه شما مشتق می‌شود و هرگز روی سرور ارسال نمی‌شود.'
              : 'برای رمزگشایی تقویم، تسک‌ها و پیوندهای MEMOIR رمز اصلی خود را وارد کنید.'}
        </p>

        <form onSubmit={handleSubmit} className="unlock-form">
          {showImport && (
            <label className="field">
              <span>فایل پشتیبان (.zkcal.json)</span>
              <input
                type="file"
                accept=".json,.zkcal.json"
                onChange={handleFileChange}
                className="input"
              />
            </label>
          )}

          <label className="field">
            <span>رمز عبور اصلی (Master Passphrase)</span>
            <input
              type="password"
              value={passphrase}
              onChange={(e) => setPassphrase(e.target.value)}
              placeholder="حداقل ۶ کاراکتر..."
              autoFocus
              required
              className="input"
            />
          </label>

          {isSetup && !showImport && (
            <label className="field">
              <span>تکرار رمز عبور اصلی</span>
              <input
                type="password"
                value={confirm}
                onChange={(e) => setConfirm(e.target.value)}
                placeholder="رمز عبور را دوباره وارد کنید"
                required
                className="input"
              />
            </label>
          )}

          {error && <div className="alert-error">{error}</div>}

          <button type="submit" disabled={busy} className="btn btn-primary btn-block">
            {busy
              ? 'در حال مشتق‌سازی کلید (KDF)...'
              : showImport
                ? 'بازیابی و باز کردن قفل'
                : isSetup
                  ? 'ایجاد Vault رمزنگاری‌شده'
                  : 'باز کردن قفل Vault'}
          </button>
        </form>

        <div className="unlock-footer">
          <button
            type="button"
            className="btn-link"
            onClick={() => {
              setShowImport((v) => !v);
              setError(null);
            }}
          >
            {showImport ? 'بازگشت' : 'بازیابی از فایل پشتیبان'}
          </button>

          {!isSetup && (
            <button
              type="button"
              className="btn-link danger"
              onClick={async () => {
                if (
                  window.confirm(
                    'تمام داده‌های رمزنگاری‌شده محلی پاک می‌شوند. آیا مطمئن هستید؟'
                  )
                ) {
                  await onWipeLocal();
                }
              }}
            >
              پاکسازی Vault محلی
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
