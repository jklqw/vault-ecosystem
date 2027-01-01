"use client";

import {
  AlertTriangle,
  Archive,
  Loader2,
  Pause,
  Play,
  Square,
} from "lucide-react";

const STATE_META: Record<
  string,
  { color: string; bg: string; label: string; icon: "running" | "stopped" | "paused" | "cold" | "loading" | "error" }
> = {
  running: {
    color: "var(--success)",
    bg: "rgba(46,160,67,0.12)",
    label: "running",
    icon: "running",
  },
  stopped: {
    color: "var(--text-secondary)",
    bg: "var(--bg-hover)",
    label: "stopped",
    icon: "stopped",
  },
  paused: {
    color: "var(--warning)",
    bg: "rgba(210,153,34,0.12)",
    label: "paused",
    icon: "paused",
  },
  cold: {
    color: "var(--text-secondary)",
    bg: "var(--bg-hover)",
    label: "cold",
    icon: "cold",
  },
  hydrating: {
    color: "var(--accent)",
    bg: "rgba(59,130,246,0.12)",
    label: "hydrating",
    icon: "loading",
  },
  starting: {
    color: "var(--accent)",
    bg: "rgba(59,130,246,0.12)",
    label: "starting",
    icon: "loading",
  },
  evicting: {
    color: "var(--warning)",
    bg: "rgba(210,153,34,0.12)",
    label: "evicting",
    icon: "loading",
  },
  creating: {
    color: "var(--accent)",
    bg: "rgba(59,130,246,0.12)",
    label: "creating",
    icon: "loading",
  },
  error: {
    color: "var(--error)",
    bg: "rgba(248,81,73,0.12)",
    label: "error",
    icon: "error",
  },
};

export function SandboxStateBadge({ state }: { state: string }) {
  const meta = STATE_META[state] ?? {
    color: "var(--text-secondary)",
    bg: "var(--bg-hover)",
    label: state,
    icon: "stopped" as const,
  };

  return (
    <span
      style={{
        display: "inline-flex",
        alignItems: "center",
        gap: 5,
        padding: "2px 8px",
        borderRadius: 4,
        border: `1px solid ${meta.color}`,
        background: meta.bg,
        color: meta.color,
        fontSize: 11.5,
        fontWeight: 500,
        lineHeight: "18px",
        whiteSpace: "nowrap",
      }}
    >
      {meta.icon === "running" && <Play size={11} strokeWidth={2} />}
      {meta.icon === "stopped" && <Square size={10} strokeWidth={2} />}
      {meta.icon === "paused" && <Pause size={11} strokeWidth={2} />}
      {meta.icon === "cold" && <Archive size={11} strokeWidth={1.8} />}
      {meta.icon === "loading" && (
        <Loader2 size={11} strokeWidth={2} className="animate-spin" />
      )}
      {meta.icon === "error" && <AlertTriangle size={11} strokeWidth={2} />}
      {meta.label}
    </span>
  );
}
