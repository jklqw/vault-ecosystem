import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  DriveBlobSyncClient,
  VaultCryptoV2,
  b64urlDecode,
  b64urlEncode,
  utf8Decode,
  type EncryptedEnvelopeV2,
  type HybridSignPublicKey,
  type MemoirRecordV2,
  type SyncManifestV2,
  type VaultBootstrapV2,
} from '@jklqw/ecosystem-pqc'
import {
  CalendarDays,
  Copy,
  FileLock2,
  FolderClosed,
  Image as ImageIcon,
  KeyRound,
  Lock,
  NotebookPen,
  RefreshCw,
  ShieldCheck,
  Unlock,
  Upload,
} from 'lucide-react'
import clsx from 'clsx'
import { DriveLayout } from '../components/layout/DriveLayout'
import { getAccessToken } from '../api/client'
import { useToast } from '../context/ToastContext'

type VaultTab = 'sbd' | 'mem' | 'cal' | 'gal'

interface DecryptedVaultRecord {
  id: string
  blobId: string
  updatedAt: string
  rev: number
  title: string
  subtitle: string
  kind: string
  rawJson: string
}

const NAMESPACE_META: Record<
  VaultTab,
  { label: string; namespace: 'syncboard' | 'memoir' | 'calendar' | 'gallery'; epochPrefix: string }
> = {
  sbd: { label: 'SyncBoard & Files', namespace: 'syncboard', epochPrefix: 'ep_sbd_' },
  mem: { label: 'MEMOIR Journal', namespace: 'memoir', epochPrefix: 'ep_mem_' },
  cal: { label: 'Calendar & Tasks', namespace: 'calendar', epochPrefix: 'ep_cal_' },
  gal: { label: 'Gallery Media', namespace: 'gallery', epochPrefix: 'ep_gal_' },
}

function todayEpoch(prefix: string): string {
  return `${prefix}${new Date().toISOString().slice(0, 10).replace(/-/g, '_')}`
}

function summarizeRecord(tab: VaultTab, rec: Record<string, unknown>): { title: string; subtitle: string; kind: string } | null {
  const kind = String(rec.kind ?? tab)
  if (tab === 'sbd') {
    if (kind === 'launcher_layout') return null // Preserve Android launcher backups untouched
    if (kind === 'drive_folder') {
      return {
        title: String(rec.name ?? 'Folder'),
        subtitle: String(rec.parentPath ?? '/'),
        kind: 'drive_folder',
      }
    }
    return {
      title: String(rec.title ?? rec.id ?? 'Untitled document'),
      subtitle: `${String(rec.docType ?? 'FILE')} • ${String(rec.folderPath ?? '/')}`,
      kind: 'syncboard_doc',
    }
  }
  if (tab === 'mem') {
    const m = rec as unknown as MemoirRecordV2
    return {
      title: m.title || 'Untitled memory',
      subtitle: `${m.dayKey ?? ''}${m.mood ? ` • ${m.mood}` : ''}`,
      kind: 'memoir',
    }
  }
  if (tab === 'cal') {
    return {
      title: String(rec.title ?? 'Calendar item'),
      subtitle: `${String(rec.kind ?? 'event')} • ${String(rec.dayKey ?? '')}`,
      kind: String(rec.kind ?? 'event'),
    }
  }
  return {
    title: String(rec.filename ?? rec.title ?? rec.id ?? 'Gallery asset'),
    subtitle: `${String(rec.mimeType ?? 'application/octet-stream')} • ${Number(rec.sizeBytes ?? 0)} B`,
    kind: 'gallery',
  }
}

export function EncryptedVaultPage() {
  const { notify } = useToast()
  const vault = useMemo(() => new VaultCryptoV2(), [])
  const [search, setSearch] = useState('')
  const [view, setView] = useState<'grid' | 'list'>('list')

  const [serverPub, setServerPub] = useState<HybridSignPublicKey | null>(null)
  const [serverKid, setServerKid] = useState<string | null>(null)
  const [bootstrap, setBootstrap] = useState<VaultBootstrapV2 | null>(null)
  const [bootstrapEtag, setBootstrapEtag] = useState<string | undefined>(undefined)
  const [checking, setChecking] = useState(true)

  const [unlocked, setUnlocked] = useState(false)
  const [unlockMode, setUnlockMode] = useState<'passphrase' | 'recovery'>('passphrase')
  const [passphrase, setPassphrase] = useState('')
  const [confirmPassphrase, setConfirmPassphrase] = useState('')
  const [recoveryInput, setRecoveryInput] = useState('')
  const [newRecoveryKey, setNewRecoveryKey] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)

  const [activeTab, setActiveTab] = useState<VaultTab>('sbd')
  const [items, setItems] = useState<DecryptedVaultRecord[]>([])
  const [selected, setSelected] = useState<DecryptedVaultRecord | null>(null)
  const [loadingTab, setLoadingTab] = useState(false)
  const [uploadTitle, setUploadTitle] = useState('')
  const [uploadFolder, setUploadFolder] = useState('/')

  const syncClient = useMemo(
    () =>
      new DriveBlobSyncClient({
        baseUrl: window.location.origin,
        getAuthToken: () => getAccessToken() ?? '',
        serverPublicKey: serverPub ?? undefined,
        strictServerSignature: false,
      }),
    [serverPub],
  )

  const loadBootstrap = useCallback(async () => {
    setChecking(true)
    try {
      const keyRes = await syncClient.fetchServerPublicKey()
      if (keyRes.ed25519PublicKey && keyRes.mlDsa87PublicKey) {
        setServerKid(keyRes.kid)
        setServerPub({
          kid: keyRes.kid,
          ed25519Public: b64urlDecode(keyRes.ed25519PublicKey),
          mlDsa87Public: b64urlDecode(keyRes.mlDsa87PublicKey),
        })
      }
      const boot = await syncClient.getBootstrap()
      setBootstrap(boot?.bootstrap ?? null)
      setBootstrapEtag(boot?.etag || undefined)
    } catch (err) {
      notify(err instanceof Error ? err.message : 'Unable to reach /api/v1/vault/*', 'error')
    } finally {
      setChecking(false)
    }
  }, [notify, syncClient])

  useEffect(() => {
    void loadBootstrap()
  }, [loadBootstrap])

  const loadNamespace = useCallback(
    async (tab: VaultTab) => {
      if (!vault.isUnlocked) return
      setLoadingTab(true)
      setSelected(null)
      try {
        const meta = NAMESPACE_META[tab]
        const manifestBlob = await syncClient.getBlob(`${tab}/manifest.enc`)
        if (!manifestBlob) {
          setItems([])
          return
        }
        const manifestEnv = JSON.parse(utf8Decode(manifestBlob.data)) as EncryptedEnvelopeV2
        const manifestPlain = await vault.decryptEnvelopeAuto(manifestEnv)
        const manifest = JSON.parse(utf8Decode(manifestPlain)) as SyncManifestV2
        for (const wrappedEpoch of Object.values(manifest.epochs ?? {})) {
          await vault.loadEpochFromEnvelope(wrappedEpoch)
        }

        const out: DecryptedVaultRecord[] = []
        for (const entry of Object.values(manifest.records ?? {})) {
          if (entry.deleted) continue
          const blob = await syncClient.getBlob(entry.blobId)
          if (!blob) continue
          const env = JSON.parse(utf8Decode(blob.data)) as EncryptedEnvelopeV2
          const plain = await vault.decryptEnvelopeAuto(env)
          const parsed = JSON.parse(utf8Decode(plain)) as Record<string, unknown>
          if (parsed.deletedAt) continue
          const summary = summarizeRecord(tab, parsed)
          if (!summary) continue
          out.push({
            id: entry.recordId,
            blobId: entry.blobId,
            updatedAt: entry.updatedAt,
            rev: entry.rev,
            title: summary.title,
            subtitle: summary.subtitle,
            kind: summary.kind,
            rawJson: JSON.stringify(parsed, null, 2),
          })
        }
        out.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
        setItems(out)
        notify(`Loaded ${out.length} ${meta.label} items`, 'success')
      } catch (err) {
        notify(err instanceof Error ? err.message : 'Decryption failed', 'error')
      } finally {
        setLoadingTab(false)
      }
    },
    [notify, syncClient, vault],
  )

  useEffect(() => {
    if (unlocked) {
      void loadNamespace(activeTab)
    }
  }, [activeTab, unlocked, loadNamespace])

  async function handleCreateVault() {
    if (passphrase.trim().length < 8) {
      notify('Passphrase must be at least 8 characters', 'error')
      return
    }
    if (passphrase !== confirmPassphrase) {
      notify('Passphrases do not match', 'error')
      return
    }
    setBusy(true)
    try {
      const created = await vault.createVault(passphrase)
      const res = await syncClient.putBootstrap(created.bootstrap)
      setBootstrap(created.bootstrap)
      setBootstrapEtag(res.etag || undefined)
      setNewRecoveryKey(created.recoveryKeyFormatted)
      setUnlocked(true)
      setPassphrase('')
      setConfirmPassphrase('')
      notify('Hybrid PQC v2 vault created — save your 53-character Recovery Key now.', 'success')
    } catch (err) {
      notify(err instanceof Error ? err.message : 'Vault creation failed', 'error')
    } finally {
      setBusy(false)
    }
  }

  async function handleUnlock() {
    if (!bootstrap) return
    setBusy(true)
    try {
      if (unlockMode === 'passphrase') {
        await vault.unlockWithPassphrase(passphrase, bootstrap)
      } else {
        await vault.unlockWithRecoveryKey(recoveryInput, bootstrap)
      }
      setUnlocked(true)
      setPassphrase('')
      setRecoveryInput('')
      notify('Vault unlocked in RAM', 'success')
    } catch (err) {
      notify(err instanceof Error ? err.message : 'Wrong passphrase or recovery key', 'error')
    } finally {
      setBusy(false)
    }
  }

  function handleLock() {
    vault.lock()
    setUnlocked(false)
    setItems([])
    setSelected(null)
    setNewRecoveryKey(null)
    notify('Vault locked — in-memory keys zeroized.', 'info')
  }

  async function handleUploadToSbd(file: File) {
    if (!vault.isUnlocked) return
    setBusy(true)
    try {
      const bytes = new Uint8Array(await file.arrayBuffer())
      const isText = file.type.startsWith('text/') || /\.(md|txt|ts|tsx|js|py|go|json)$/i.test(file.name)
      const content = isText ? utf8Decode(bytes) : `base64:${b64urlEncode(bytes)}`
      const now = new Date().toISOString()
      const id = `sbd_${crypto.randomUUID()}`
      const record = {
        id,
        kind: 'syncboard_doc',
        title: uploadTitle.trim() || file.name,
        docType: file.name.endsWith('.md') ? 'MARKDOWN' : isText ? 'CODE' : 'IMPORTED_FILE',
        content,
        mimeType: file.type || 'application/octet-stream',
        folderPath: uploadFolder.trim() || '/',
        sizeBytes: bytes.byteLength,
        sourceAppHint: 'drive_web_vault',
        createdAt: now,
        updatedAt: now,
        deletedAt: null,
        rev: 1,
        deviceId: 'drive_web',
      }
      await syncClient.syncModule({
        crypto: vault,
        namespace: 'syncboard',
        prefix: 'sbd',
        epochId: todayEpoch('ep_sbd_'),
        localRecords: [record],
        saveRemoteRecord: () => {},
      })
      setUploadTitle('')
      notify('Encrypted file uploaded to sbd/', 'success')
      await loadNamespace('sbd')
    } catch (err) {
      notify(err instanceof Error ? err.message : 'Encrypted upload failed', 'error')
    } finally {
      setBusy(false)
    }
  }

  const tabs: Array<{ id: VaultTab; label: string; icon: typeof FolderClosed }> = [
    { id: 'sbd', label: 'sbd/ SyncBoard', icon: FolderClosed },
    { id: 'mem', label: 'mem/ MEMOIR', icon: NotebookPen },
    { id: 'cal', label: 'cal/ Calendar', icon: CalendarDays },
    { id: 'gal', label: 'gal/ Gallery', icon: ImageIcon },
  ]

  const filteredItems = items.filter((item) =>
    !search.trim()
      ? true
      : item.title.toLowerCase().includes(search.toLowerCase()) ||
        item.subtitle.toLowerCase().includes(search.toLowerCase()),
  )

  return (
    <DriveLayout
      rootLabel="Encrypted Vault"
      breadcrumbs={[]}
      onNavigate={() => {}}
      search={search}
      onSearchChange={setSearch}
      view={view}
      onViewChange={setView}
    >
      <div className="mx-auto max-w-6xl space-y-6 p-6">
        <div className="flex flex-wrap items-center justify-between gap-4 border-b border-border pb-4">
          <div className="flex items-center gap-3">
            <span className="flex h-10 w-10 items-center justify-center rounded-lg bg-brand-50 text-brand-700">
              <FileLock2 size={20} />
            </span>
            <div>
              <h1 className="text-[18px] font-semibold text-ink-primary">Encrypted Vault (Hybrid PQC v2)</h1>
              <p className="font-mono text-[11px] text-ink-tertiary">
                ML-KEM-1024 + X25519 • ML-DSA-87 + Ed25519 • Zero-WASM pure TS
                {serverKid ? ` • Server KID: ${serverKid}` : ''}
                {bootstrapEtag ? ` • Bootstrap ETag: ${bootstrapEtag}` : ''}
              </p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            {unlocked && (
              <button
                type="button"
                onClick={() => void loadNamespace(activeTab)}
                className="flex h-9 items-center gap-1.5 rounded-md border border-border bg-surface px-3 text-[12px] font-medium text-ink-primary hover:bg-canvas"
              >
                <RefreshCw size={14} className={loadingTab ? 'animate-spin' : ''} /> Sync
              </button>
            )}
            {unlocked && (
              <button
                type="button"
                onClick={handleLock}
                className="flex h-9 items-center gap-1.5 rounded-md bg-ink-primary px-3 text-[12px] font-medium text-white hover:opacity-90"
              >
                <Lock size={14} /> Lock Vault
              </button>
            )}
          </div>
        </div>

        {newRecoveryKey && (
          <div className="rounded-lg border border-brand bg-brand-50 p-4">
            <div className="flex items-center justify-between gap-2">
              <p className="text-[13px] font-semibold text-brand-700">
                Save your 53-character Recovery Key (shown once)
              </p>
              <button
                type="button"
                onClick={() => {
                  void navigator.clipboard.writeText(newRecoveryKey)
                  notify('Recovery key copied', 'success')
                }}
                className="flex items-center gap-1 rounded bg-white px-2.5 py-1 text-[11px] font-medium text-brand-700 shadow-sm"
              >
                <Copy size={12} /> Copy
              </button>
            </div>
            <code className="mt-2 block break-all rounded bg-white p-2.5 font-mono text-[12px] text-ink-primary">
              {newRecoveryKey}
            </code>
          </div>
        )}

        {checking ? (
          <div className="rounded-lg border border-border bg-surface p-8 text-center text-[13px] text-ink-secondary">
            Checking vault bootstrap and server signing key…
          </div>
        ) : !unlocked ? (
          <div className="mx-auto max-w-md rounded-xl border border-border bg-surface p-6 shadow-sm">
            <div className="mb-4 flex items-center gap-2 text-ink-primary">
              {bootstrap ? <Unlock size={18} /> : <KeyRound size={18} />}
              <h2 className="text-[15px] font-semibold">
                {bootstrap ? 'Unlock Cross-Device Vault' : 'Create Hybrid PQC v2 Vault'}
              </h2>
            </div>

            {bootstrap && (
              <div className="mb-4 flex rounded-md border border-border bg-canvas p-0.5 text-[12px]">
                <button
                  type="button"
                  onClick={() => setUnlockMode('passphrase')}
                  className={clsx(
                    'flex-1 rounded py-1.5 font-medium',
                    unlockMode === 'passphrase' ? 'bg-surface text-ink-primary shadow-sm' : 'text-ink-secondary',
                  )}
                >
                  Passphrase
                </button>
                <button
                  type="button"
                  onClick={() => setUnlockMode('recovery')}
                  className={clsx(
                    'flex-1 rounded py-1.5 font-medium',
                    unlockMode === 'recovery' ? 'bg-surface text-ink-primary shadow-sm' : 'text-ink-secondary',
                  )}
                >
                  Recovery Key
                </button>
              </div>
            )}

            <div className="space-y-3">
              {!bootstrap || unlockMode === 'passphrase' ? (
                <input
                  type="password"
                  value={passphrase}
                  onChange={(e) => setPassphrase(e.target.value)}
                  placeholder="Vault passphrase"
                  className="h-10 w-full rounded-md border border-border bg-white px-3 text-[13px]"
                />
              ) : (
                <textarea
                  value={recoveryInput}
                  onChange={(e) => setRecoveryInput(e.target.value)}
                  placeholder="53-char Crockford Base32 recovery key…"
                  rows={3}
                  className="w-full rounded-md border border-border bg-white p-3 font-mono text-[12px]"
                />
              )}
              {!bootstrap && (
                <input
                  type="password"
                  value={confirmPassphrase}
                  onChange={(e) => setConfirmPassphrase(e.target.value)}
                  placeholder="Confirm passphrase"
                  className="h-10 w-full rounded-md border border-border bg-white px-3 text-[13px]"
                />
              )}
              <button
                type="button"
                disabled={busy}
                onClick={() => void (bootstrap ? handleUnlock() : handleCreateVault())}
                className="flex h-10 w-full items-center justify-center gap-2 rounded-md bg-brand text-[13px] font-medium text-white hover:bg-brand-700 disabled:opacity-50"
              >
                <ShieldCheck size={16} />
                {busy ? 'Deriving keys (Argon2id)…' : bootstrap ? 'Unlock Vault' : 'Create Vault'}
              </button>
            </div>
          </div>
        ) : (
          <div className="space-y-4">
            <div className="flex flex-wrap gap-2">
              {tabs.map(({ id, label, icon: Icon }) => (
                <button
                  key={id}
                  type="button"
                  onClick={() => setActiveTab(id)}
                  className={clsx(
                    'flex h-9 items-center gap-2 rounded-md border px-3 text-[12.5px] font-medium transition-colors',
                    activeTab === id
                      ? 'border-brand bg-brand-50 text-brand-700'
                      : 'border-border bg-surface text-ink-secondary hover:text-ink-primary',
                  )}
                >
                  <Icon size={15} /> {label}
                </button>
              ))}
            </div>

            {activeTab === 'sbd' && (
              <div className="flex flex-wrap items-center gap-2 rounded-lg border border-border bg-surface p-3">
                <input
                  type="text"
                  value={uploadTitle}
                  onChange={(e) => setUploadTitle(e.target.value)}
                  placeholder="Optional title override"
                  className="h-8 rounded border border-border px-2.5 text-[12px]"
                />
                <input
                  type="text"
                  value={uploadFolder}
                  onChange={(e) => setUploadFolder(e.target.value)}
                  placeholder="/folder/path"
                  className="h-8 w-36 rounded border border-border px-2.5 font-mono text-[12px]"
                />
                <label className="flex h-8 cursor-pointer items-center gap-1.5 rounded bg-brand px-3 text-[12px] font-medium text-white hover:bg-brand-700">
                  <Upload size={13} /> Encrypt &amp; Upload to sbd/
                  <input
                    type="file"
                    className="hidden"
                    disabled={busy}
                    onChange={(e) => {
                      const f = e.target.files?.[0]
                      if (f) void handleUploadToSbd(f)
                      e.target.value = ''
                    }}
                  />
                </label>
              </div>
            )}

            <div className="grid gap-4 lg:grid-cols-2">
              <div className="rounded-lg border border-border bg-surface">
                <div className="border-b border-border px-4 py-2.5 text-[12px] font-semibold text-ink-secondary">
                  {NAMESPACE_META[activeTab].label} ({items.length})
                </div>
                <div className="max-h-[420px] divide-y divide-border overflow-y-auto">
                  {filteredItems.length === 0 ? (
                    <div className="p-6 text-center text-[12.5px] text-ink-tertiary">
                      No decrypted items in {activeTab}/ yet.
                    </div>
                  ) : (
                    filteredItems.map((item) => (
                      <button
                        key={item.id}
                        type="button"
                        onClick={() => setSelected(item)}
                        className={clsx(
                          'block w-full px-4 py-3 text-left transition-colors hover:bg-canvas',
                          selected?.id === item.id && 'bg-brand-50',
                        )}
                      >
                        <p className="truncate text-[13px] font-medium text-ink-primary">{item.title}</p>
                        <p className="mt-0.5 truncate font-mono text-[10.5px] text-ink-tertiary">
                          {item.subtitle} • rev {item.rev} • {item.blobId}
                        </p>
                      </button>
                    ))
                  )}
                </div>
              </div>

              <div className="rounded-lg border border-border bg-surface">
                <div className="border-b border-border px-4 py-2.5 text-[12px] font-semibold text-ink-secondary">
                  Decrypted Payload Inspector
                </div>
                <pre className="max-h-[420px] overflow-auto p-4 font-mono text-[11px] text-ink-primary">
                  {selected ? selected.rawJson : 'Select an item to inspect its decrypted v2 JSON.'}
                </pre>
              </div>
            </div>
          </div>
        )}
      </div>
    </DriveLayout>
  )
}
