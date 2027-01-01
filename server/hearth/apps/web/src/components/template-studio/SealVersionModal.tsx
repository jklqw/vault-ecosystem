"use client";

import { useState } from "react";
import { CheckCircle2, Lock, ShieldCheck, X } from "lucide-react";
import {
  DEFAULT_SCRUB_PATHS,
  type SealBuildSessionResponse,
} from "@/lib/template-studio-api";

export function SealVersionModal({
  templateName,
  targetVersion,
  canPublishGlobal,
  currentVisibility,
  sealedResult,
  sealing,
  publishing,
  error,
  onSeal,
  onPublish,
  onClose,
}: {
  templateName: string;
  targetVersion: string;
  canPublishGlobal: boolean;
  currentVisibility: "PRIVATE" | "GLOBAL";
  sealedResult: SealBuildSessionResponse | null;
  sealing: boolean;
  publishing: boolean;
  error: string | null;
  onSeal: (payload: { changelog?: string; scrubPaths?: string[] }) => Promise<void>;
  onPublish: (visibility: "PRIVATE" | "GLOBAL") => Promise<void>;
  onClose: () => void;
}) {
  const [changelog, setChangelog] = useState("");
  const [extraScrub, setExtraScrub] = useState("");
  const [publishVisibility, setPublishVisibility] = useState<"PRIVATE" | "GLOBAL">(
    canPublishGlobal ? currentVisibility : "PRIVATE",
  );

  async function submitSeal() {
    const scrubPaths = extraScrub
      .split(/[\n,]/)
      .map((s) => s.trim())
      .filter((s) => s.length > 0);
    await onSeal({
      ...(changelog.trim() ? { changelog: changelog.trim() } : {}),
      ...(scrubPaths.length > 0 ? { scrubPaths } : {}),
    });
  }

  return (
    <div
      style={{
        position: "fixed",
        inset: 0,
        background: "rgba(0,0,0,0.6)",
        display: "grid",
        placeItems: "center",
        zIndex: 60,
        padding: 16,
      }}
      onClick={onClose}
    >
      <div
        role="dialog"
        aria-label="Save and Seal Version"
        onClick={(e) => e.stopPropagation()}
        style={{
          width: "100%",
          maxWidth: 520,
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          borderRadius: 10,
          padding: 20,
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 14 }}>
          <Lock size={16} strokeWidth={1.7} style={{ color: "var(--accent)" }} />
          <h2 style={{ fontSize: 15, fontWeight: 600, margin: 0 }}>
            {sealedResult ? "Version sealed" : "Save & Seal Version"}
          </h2>
          <div style={{ flex: 1 }} />
          <button
            onClick={onClose}
            aria-label="Close"
            style={{
              padding: 5,
              borderRadius: 6,
              border: "1px solid var(--border)",
              background: "transparent",
              color: "var(--text-secondary)",
              cursor: "pointer",
            }}
          >
            <X size={14} strokeWidth={1.6} />
          </button>
        </div>

        {error && (
          <div
            role="alert"
            style={{
              padding: "8px 10px",
              marginBottom: 12,
              borderRadius: 6,
              border: "1px solid var(--error)",
              background: "rgba(248,81,73,0.1)",
              color: "var(--error)",
              fontSize: 12,
            }}
          >
            {error}
          </div>
        )}

        {sealedResult ? (
          <div>
            <div
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                padding: "10px 12px",
                marginBottom: 14,
                borderRadius: 6,
                border: "1px solid var(--success)",
                background: "rgba(46,160,67,0.1)",
                color: "var(--success)",
                fontSize: 12.5,
              }}
            >
              <CheckCircle2 size={16} strokeWidth={1.8} />
              <span>
                Sealed <strong>{templateName}</strong> version{" "}
                <strong className="mono">{sealedResult.version.version}</strong>
              </span>
            </div>

            <div
              style={{
                padding: 12,
                borderRadius: 6,
                border: "1px solid var(--border)",
                background: "var(--bg-surface)",
                marginBottom: 14,
                fontSize: 12,
              }}
            >
              <div style={{ color: "var(--text-muted)", marginBottom: 4 }}>Immutable digest</div>
              <div className="mono tabular-nums" style={{ wordBreak: "break-all" }}>
                {sealedResult.version.digestSha256}
              </div>
              <div style={{ color: "var(--text-muted)", marginTop: 8, marginBottom: 2 }}>
                Image reference
              </div>
              <div className="mono">{sealedResult.version.strataImageRef}</div>
              {sealedResult.scrub && (
                <div style={{ color: "var(--text-secondary)", marginTop: 8 }} className="tabular-nums">
                  Scrubbed {sealedResult.scrub.removed_entries} temporary/personal entries before sealing.
                </div>
              )}
            </div>

            {canPublishGlobal && (
              <div style={{ marginBottom: 14 }}>
                <label
                  htmlFor="publish-vis"
                  style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}
                >
                  Publish visibility
                </label>
                <select
                  id="publish-vis"
                  value={publishVisibility}
                  onChange={(e) => setPublishVisibility(e.target.value as "PRIVATE" | "GLOBAL")}
                  style={inputStyle}
                >
                  <option value="PRIVATE">PRIVATE (owner only)</option>
                  <option value="GLOBAL">GLOBAL (available to all Hearth users)</option>
                </select>
              </div>
            )}

            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button onClick={onClose} style={secondaryBtnStyle}>
                Close
              </button>
              <button
                disabled={publishing}
                onClick={() => void onPublish(publishVisibility)}
                style={{ ...primaryBtnStyle, opacity: publishing ? 0.65 : 1 }}
              >
                {publishing ? "Publishing…" : "Publish to Hearth"}
              </button>
            </div>
          </div>
        ) : (
          <div>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 12px" }}>
              Stops the builder sandbox for <strong>{templateName}</strong> (
              <span className="mono">{targetVersion}</span>), scrubs temporary and personal data,
              and seals an immutable content-addressed image.
            </p>

            <div
              style={{
                padding: "10px 12px",
                borderRadius: 6,
                border: "1px solid var(--border)",
                background: "var(--bg-surface)",
                marginBottom: 12,
              }}
            >
              <div
                style={{
                  display: "flex",
                  alignItems: "center",
                  gap: 6,
                  fontSize: 11.5,
                  fontWeight: 600,
                  color: "var(--text-secondary)",
                  marginBottom: 6,
                }}
              >
                <ShieldCheck size={14} strokeWidth={1.7} />
                Default scrubbed paths (always applied)
              </div>
              <div style={{ display: "flex", flexWrap: "wrap", gap: 6 }}>
                {DEFAULT_SCRUB_PATHS.map((p) => (
                  <span
                    key={p}
                    className="mono"
                    style={{
                      fontSize: 11,
                      padding: "2px 6px",
                      borderRadius: 4,
                      border: "1px solid var(--border)",
                      background: "var(--bg-panel)",
                      color: "var(--text-secondary)",
                    }}
                  >
                    {p}
                  </span>
                ))}
              </div>
            </div>

            <label
              htmlFor="seal-changelog"
              style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}
            >
              Changelog
            </label>
            <textarea
              id="seal-changelog"
              value={changelog}
              onChange={(e) => setChangelog(e.target.value)}
              rows={2}
              placeholder="e.g. Installed ripgrep, fd, Python 3.12 poetry, and build-essential"
              style={{ ...inputStyle, resize: "vertical" }}
            />

            <label
              htmlFor="seal-extra-scrub"
              style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}
            >
              Additional scrub paths <span style={{ color: "var(--text-muted)" }}>(optional, comma or newline separated)</span>
            </label>
            <input
              id="seal-extra-scrub"
              value={extraScrub}
              onChange={(e) => setExtraScrub(e.target.value)}
              placeholder="var/log/custom.log, opt/build-cache"
              style={inputStyle}
            />

            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8, marginTop: 4 }}>
              <button onClick={onClose} style={secondaryBtnStyle}>
                Cancel
              </button>
              <button
                disabled={sealing}
                onClick={() => void submitSeal()}
                style={{ ...primaryBtnStyle, opacity: sealing ? 0.65 : 1 }}
              >
                {sealing ? "Sealing…" : "Seal immutable version"}
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}

const inputStyle: React.CSSProperties = {
  width: "100%",
  padding: "8px 10px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 12.5,
  boxSizing: "border-box",
  marginBottom: 12,
};

const primaryBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 6,
  padding: "7px 14px",
  borderRadius: 6,
  background: "var(--accent)",
  color: "#fff",
  border: "none",
  cursor: "pointer",
  fontSize: 12.5,
  fontWeight: 600,
};

const secondaryBtnStyle: React.CSSProperties = {
  padding: "7px 14px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  cursor: "pointer",
  fontSize: 12.5,
};
