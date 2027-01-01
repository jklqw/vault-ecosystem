import { useCallback, useEffect, useState } from 'react'
import { AlertCircle, Cpu, HardDrive, Lock, MemoryStick, RefreshCw, Server } from 'lucide-react'
import { DriveLayout } from '../components/layout/DriveLayout'
import {
  fetchHearthOverview,
  getHearthBaseUrl,
  isHearthConfigured,
  type HearthUnifiedUsage,
  type LiveSandboxItem,
} from '../api/hearth'
import { formatBytes } from '../lib/format'

const POLL_INTERVAL_MS = 5000

export function SandboxesPage() {
  const configured = isHearthConfigured()
  const [usage, setUsage] = useState<HearthUnifiedUsage | null>(null)
  const [items, setItems] = useState<LiveSandboxItem[]>([])
  const [loading, setLoading] = useState(configured)
  const [error, setError] = useState<string | null>(null)
  const [search, setSearch] = useState('')
  const [view, setView] = useState<'grid' | 'list'>('list')

  const load = useCallback(async () => {
    if (!configured) return
    try {
      const data = await fetchHearthOverview()
      setUsage(data.usage)
      setItems(data.items)
      setError(null)
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Unable to reach Hearth API')
    } finally {
      setLoading(false)
    }
  }, [configured])

  useEffect(() => {
    void load()
    if (!configured) return
    const timer = window.setInterval(() => {
      void load()
    }, POLL_INTERVAL_MS)
    return () => window.clearInterval(timer)
  }, [configured, load])

  return (
    <DriveLayout
      rootLabel="Sandboxes"
      breadcrumbs={[]}
      onNavigate={() => {}}
      search={search}
      onSearchChange={setSearch}
      view={view}
      onViewChange={setView}
    >
      <div className="mx-auto max-w-5xl space-y-5 p-6">
        <div className="flex items-center justify-between gap-4">
          <div>
            <h1 className="flex items-center gap-2 text-lg font-semibold text-ink-primary">
              <Server size={18} strokeWidth={1.6} /> Sandboxes
            </h1>
            <p className="mt-0.5 text-xs text-ink-secondary">
              Live RAM/CPU usage and storage breakdown for Hearth sandboxes backed by this Drive.
            </p>
          </div>
          {configured && (
            <button
              type="button"
              onClick={() => void load()}
              className="inline-flex items-center gap-1.5 rounded-md border border-border bg-surface px-3 py-1.5 text-xs font-medium text-ink-primary hover:bg-canvas"
            >
              <RefreshCw size={13} /> Refresh
            </button>
          )}
        </div>

        {!configured && (
          <div className="rounded-lg border border-border bg-surface p-6 text-center">
            <Server size={26} className="mx-auto mb-2 text-ink-tertiary" strokeWidth={1.5} />
            <p className="text-sm font-medium text-ink-primary">Hearth API not configured</p>
            <p className="mt-1 text-xs text-ink-secondary">
              Set <code className="font-mono">VITE_HEARTH_API_URL</code> to enable live sandbox monitoring inside Drive.
            </p>
          </div>
        )}

        {configured && error && (
          <div
            role="alert"
            className="flex items-center gap-2 rounded-md border border-status-danger/40 bg-red-50 px-3 py-2 text-xs text-status-danger"
          >
            <AlertCircle size={15} />
            <span>
              Could not reach Hearth ({getHearthBaseUrl()}): {error}
            </span>
          </div>
        )}

        {configured && usage && (
          <section className="rounded-lg border border-border bg-surface p-4">
            <div className="mb-3 flex items-center justify-between">
              <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wide text-ink-secondary">
                <HardDrive size={14} /> Unified Storage Breakdown ({usage.plan.name})
              </div>
              <span className="font-mono text-xs tabular-nums text-ink-primary">
                {formatBytes(usage.storage.totalUsedBytes)} / {formatBytes(usage.storage.quotaBytes)} ({usage.quota.pct.toFixed(1)}%)
              </span>
            </div>
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <MetricTile label="Home" value={formatBytes(usage.storage.homeBytes)} note="Synced sandbox_home" />
              <MetricTile label="System Diff" value={formatBytes(usage.storage.systemDiffBytes)} note="Billable overlay" />
              <MetricTile label="Checkpoints" value={formatBytes(usage.storage.checkpointsUniqueBytes)} note="Unique blocks" />
              <MetricTile label="Shared Base" value={formatBytes(usage.storage.sharedBaseBytes)} note="Informational (not billed)" />
            </div>
          </section>
        )}

        {configured && !loading && items.length === 0 && !error && (
          <div className="rounded-lg border border-border bg-surface p-8 text-center text-xs text-ink-secondary">
            No active sandboxes reported by Hearth.
          </div>
        )}

        {configured && items.length > 0 && (
          <div className="overflow-hidden rounded-lg border border-border bg-surface">
            <table className="w-full border-collapse text-left text-xs">
              <thead className="border-b border-border bg-canvas text-[11px] uppercase tracking-wide text-ink-tertiary">
                <tr>
                  <th className="px-4 py-2.5">Sandbox</th>
                  <th className="px-4 py-2.5">State</th>
                  <th className="px-4 py-2.5">CPU</th>
                  <th className="px-4 py-2.5">RAM</th>
                  <th className="px-4 py-2.5">Home / System / Checkpoints</th>
                  <th className="px-4 py-2.5">Shared Base</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {items.map(({ sandbox, stats, usage: sbUsage }) => (
                  <tr key={sandbox.id}>
                    <td className="px-4 py-3">
                      <div className="flex items-center gap-1.5 font-medium text-ink-primary">
                        {sandbox.name}
                        <span
                          title="Managed by Sandbox (locked_by_sandbox)"
                          className="inline-flex items-center gap-1 rounded border border-border bg-canvas px-1.5 py-0.5 text-[10px] font-normal text-ink-secondary"
                        >
                          <Lock size={10} /> Managed
                        </span>
                      </div>
                      <div className="font-mono text-[10.5px] text-ink-tertiary">{sandbox.image}</div>
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] text-ink-secondary">{sandbox.state}</td>
                    <td className="px-4 py-3 tabular-nums">
                      <span className="inline-flex items-center gap-1">
                        <Cpu size={12} className="text-ink-tertiary" />
                        {stats ? `${stats.cpu_percent.toFixed(1)}%` : '—'}
                      </span>
                    </td>
                    <td className="px-4 py-3 tabular-nums">
                      <span className="inline-flex items-center gap-1">
                        <MemoryStick size={12} className="text-ink-tertiary" />
                        {stats
                          ? `${formatBytes(stats.mem_current_bytes)} / ${formatBytes(stats.mem_limit_bytes)}`
                          : '—'}
                      </span>
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] tabular-nums text-ink-primary">
                      {sbUsage
                        ? `${formatBytes(sbUsage.homeBytes)} / ${formatBytes(sbUsage.systemDiffBytes)} / ${formatBytes(sbUsage.checkpointsUniqueBytes)}`
                        : '—'}
                    </td>
                    <td className="px-4 py-3 font-mono text-[11px] tabular-nums text-ink-tertiary">
                      {sbUsage ? `${formatBytes(sbUsage.sharedBaseBytes)} (free)` : '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </DriveLayout>
  )
}

function MetricTile({ label, value, note }: { label: string; value: string; note: string }) {
  return (
    <div className="rounded-md border border-border bg-canvas p-3">
      <div className="text-[11px] font-medium text-ink-secondary">{label}</div>
      <div className="mt-1 text-sm font-semibold tabular-nums text-ink-primary">{value}</div>
      <div className="mt-0.5 text-[10.5px] text-ink-tertiary">{note}</div>
    </div>
  )
}
