export const PROMETHEUS_CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8" as const;

export const DEFAULT_WAKE_DURATION_BUCKETS = [0.1, 0.25, 0.5, 1, 2.5, 5, 10, 30] as const;

type Labels = Record<string, string | number>;

function escapeLabelValue(raw: string | number): string {
  return String(raw)
    .replaceAll("\\", "\\\\")
    .replaceAll("\n", "\\n")
    .replaceAll('"', '\\"');
}

function formatLabels(labels?: Labels): string {
  if (!labels) return "";
  const entries = Object.entries(labels).sort(([a], [b]) => a.localeCompare(b));
  if (entries.length === 0) return "";
  const pairs = entries.map(([k, v]) => `${k}="${escapeLabelValue(v)}"`);
  return `{${pairs.join(",")}}`;
}

interface CounterFamily {
  help: string;
  values: Map<string, number>;
}

interface HistogramSeries {
  baseLabels: Labels;
  bucketCounts: number[];
  sum: number;
  count: number;
}

interface HistogramFamily {
  help: string;
  buckets: number[];
  series: Map<string, HistogramSeries>;
}

/**
 * Lightweight, dependency-free Prometheus text-format (v0.0.4) registry.
 */
export class PrometheusRegistry {
  private readonly counters = new Map<string, CounterFamily>();
  private readonly histograms = new Map<string, HistogramFamily>();

  incCounter(name: string, help: string, labels?: Labels, delta = 1): void {
    let family = this.counters.get(name);
    if (!family) {
      family = { help, values: new Map() };
      this.counters.set(name, family);
    }
    const key = formatLabels(labels);
    family.values.set(key, (family.values.get(key) ?? 0) + delta);
  }

  observeHistogram(
    name: string,
    help: string,
    buckets: readonly number[],
    value: number,
    labels?: Labels,
  ): void {
    const safeValue = Number.isFinite(value) && value >= 0 ? value : 0;
    let family = this.histograms.get(name);
    if (!family) {
      const sortedBuckets = [...buckets].sort((a, b) => a - b);
      family = { help, buckets: sortedBuckets, series: new Map() };
      this.histograms.set(name, family);
    }
    const key = formatLabels(labels);
    let series = family.series.get(key);
    if (!series) {
      series = {
        baseLabels: labels ? { ...labels } : {},
        bucketCounts: family.buckets.map(() => 0),
        sum: 0,
        count: 0,
      };
      family.series.set(key, series);
    }
    for (let i = 0; i < family.buckets.length; i++) {
      if (safeValue <= family.buckets[i]!) {
        series.bucketCounts[i] = (series.bucketCounts[i] ?? 0) + 1;
      }
    }
    series.sum += safeValue;
    series.count += 1;
  }

  render(): string {
    const lines: string[] = [];

    const counterNames = [...this.counters.keys()].sort((a, b) => a.localeCompare(b));
    for (const name of counterNames) {
      const family = this.counters.get(name)!;
      lines.push(`# HELP ${name} ${family.help}`);
      lines.push(`# TYPE ${name} counter`);
      const keys = [...family.values.keys()].sort((a, b) => a.localeCompare(b));
      for (const labelStr of keys) {
        lines.push(`${name}${labelStr} ${family.values.get(labelStr) ?? 0}`);
      }
    }

    const histNames = [...this.histograms.keys()].sort((a, b) => a.localeCompare(b));
    for (const name of histNames) {
      const family = this.histograms.get(name)!;
      lines.push(`# HELP ${name} ${family.help}`);
      lines.push(`# TYPE ${name} histogram`);
      const keys = [...family.series.keys()].sort((a, b) => a.localeCompare(b));
      for (const key of keys) {
        const series = family.series.get(key)!;
        for (let i = 0; i < family.buckets.length; i++) {
          const le = String(family.buckets[i]!);
          const lbl = formatLabels({ ...series.baseLabels, le });
          lines.push(`${name}_bucket${lbl} ${series.bucketCounts[i] ?? 0}`);
        }
        const infLbl = formatLabels({ ...series.baseLabels, le: "+Inf" });
        lines.push(`${name}_bucket${infLbl} ${series.count}`);
        const baseLbl = formatLabels(series.baseLabels);
        lines.push(`${name}_sum${baseLbl} ${series.sum}`);
        lines.push(`${name}_count${baseLbl} ${series.count}`);
      }
    }

    return lines.length > 0 ? `${lines.join("\n")}\n` : "";
  }
}

export interface HearthMetrics {
  registry: PrometheusRegistry;
  recordHttpRequest(service: string, method: string, status: number): void;
  recordSandboxWake(outcome: string, durationSeconds: number): void;
  recordSyncOperation(op: string, outcome: string): void;
  recordSshAuth(outcome: string): void;
  recordProxyRequest(visibility: "private" | "public" | "unknown", status: number): void;
  render(): string;
}

export function createHearthMetrics(): HearthMetrics {
  const registry = new PrometheusRegistry();

  return {
    registry,
    recordHttpRequest(service, method, status) {
      registry.incCounter("hearth_http_requests_total", "Total HTTP requests served by Hearth services.", {
        service,
        method: method.toUpperCase(),
        status,
      });
    },
    recordSandboxWake(outcome, durationSeconds) {
      registry.incCounter("hearth_sandbox_wake_total", "Total sandbox wake-on-use attempts by outcome.", {
        outcome,
      });
      registry.observeHistogram(
        "hearth_sandbox_wake_duration_seconds",
        "Duration of sandbox wake-on-use transitions in seconds.",
        DEFAULT_WAKE_DURATION_BUCKETS,
        durationSeconds,
      );
    },
    recordSyncOperation(op, outcome) {
      registry.incCounter("hearth_sync_operations_total", "Total Home Sync operations by type and outcome.", {
        op,
        outcome,
      });
    },
    recordSshAuth(outcome) {
      registry.incCounter("hearth_ssh_auth_total", "Total SSH gateway authentication attempts by outcome.", {
        outcome,
      });
    },
    recordProxyRequest(visibility, status) {
      registry.incCounter("hearth_proxy_requests_total", "Total port-proxy requests by route visibility and HTTP status.", {
        visibility,
        status,
      });
    },
    render() {
      return registry.render();
    },
  };
}
