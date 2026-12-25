export interface HearthSandboxSummary {
  id: string
  name: string
  username: string
  image: string
  state: string
  lastActivityAt: string
}

export interface HearthSandboxStatsSample {
  cpu_percent: number
  mem_current_bytes: number
  mem_limit_bytes: number
  uptime_s: number
}

export interface HearthSandboxUsage {
  sandboxId: string
  homeBytes: number
  systemDiffBytes: number
  checkpointsUniqueBytes: number
  sharedBaseBytes: number
  totalBillableBytes: number
}

export interface HearthUnifiedUsage {
  plan: {
    slug: string
    name: string
    maxRunning: number
    maxStored: number
  }
  storage: {
    driveFilesBytes: number
    homeBytes: number
    systemDiffBytes: number
    checkpointsUniqueBytes: number
    sharedBaseBytes: number
    totalUsedBytes: number
    quotaBytes: number
  }
  quota: {
    state: 'ok' | 'warn_80' | 'warn_95' | 'blocked_100'
    pct: number
    softBlocked: boolean
  }
}

export interface LiveSandboxItem {
  sandbox: HearthSandboxSummary
  stats: HearthSandboxStatsSample | null
  usage: HearthSandboxUsage | null
}

const HEARTH_BASE = (import.meta.env.VITE_HEARTH_API_URL as string | undefined)?.replace(/\/+$/, '') ?? ''

export function isHearthConfigured(): boolean {
  return HEARTH_BASE.length > 0
}

export function getHearthBaseUrl(): string {
  return HEARTH_BASE
}

async function fetchHearthJson<T>(path: string): Promise<T> {
  const res = await fetch(`${HEARTH_BASE}${path}`, {
    credentials: 'include',
    headers: { Accept: 'application/json' },
  })
  if (!res.ok) {
    throw new Error(`Hearth API returned HTTP ${res.status}`)
  }
  return (await res.json()) as T
}

export async function fetchHearthOverview(): Promise<{
  usage: HearthUnifiedUsage | null
  items: LiveSandboxItem[]
}> {
  if (!isHearthConfigured()) {
    return { usage: null, items: [] }
  }
  const [usage, listRes] = await Promise.all([
    fetchHearthJson<HearthUnifiedUsage>('/api/v1/usage').catch(() => null),
    fetchHearthJson<{ sandboxes: HearthSandboxSummary[] }>('/api/v1/sandboxes'),
  ])

  const items = await Promise.all(
    listRes.sandboxes.map(async (sandbox): Promise<LiveSandboxItem> => {
      const [statsRes, usageRes] = await Promise.all([
        sandbox.state === 'running'
          ? fetchHearthJson<{ latest: HearthSandboxStatsSample | null }>(
              `/api/v1/sandboxes/${encodeURIComponent(sandbox.id)}/stats`,
            ).catch(() => null)
          : Promise.resolve(null),
        fetchHearthJson<HearthSandboxUsage>(
          `/api/v1/sandboxes/${encodeURIComponent(sandbox.id)}/usage`,
        ).catch(() => null),
      ])
      return {
        sandbox,
        stats: statsRes?.latest ?? null,
        usage: usageRes,
      }
    }),
  )

  return { usage, items }
}
