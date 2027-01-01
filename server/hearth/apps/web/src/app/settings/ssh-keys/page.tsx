"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { AlertCircle, ArrowLeft, KeyRound, Plus, Trash2 } from "lucide-react";
import { SandboxShell } from "@/components/SandboxShell";
import { ApiError } from "@/lib/api-client";
import { formatRelativeTime, hearthApi, type SshKeyItem } from "@/lib/hearth-api";

export default function SshKeysSettingsPage() {
  const [keys, setKeys] = useState<SshKeyItem[]>([]);
  const [loading, setLoading] = useState(true);
  const [name, setName] = useState("");
  const [publicKey, setPublicKey] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const load = useCallback(async () => {
    try {
      const res = await hearthApi.listSshKeys();
      setKeys(res.keys);
      setErrorMsg(null);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) return;
      setErrorMsg(err instanceof Error ? err.message : "Failed to load SSH keys");
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void load();
  }, [load]);

  async function handleAdd(e: React.FormEvent) {
    e.preventDefault();
    if (!name.trim() || !publicKey.trim()) return;
    setSubmitting(true);
    setErrorMsg(null);
    try {
      await hearthApi.addSshKey({ name: name.trim(), publicKey: publicKey.trim() });
      setName("");
      setPublicKey("");
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to add SSH key");
    } finally {
      setSubmitting(false);
    }
  }

  async function handleDelete(key: SshKeyItem) {
    if (!confirm(`Delete SSH key "${key.name}"?`)) return;
    setErrorMsg(null);
    try {
      await hearthApi.deleteSshKey(key.id);
      await load();
    } catch (err) {
      setErrorMsg(err instanceof Error ? err.message : "Failed to delete SSH key");
    }
  }

  return (
    <SandboxShell maxWidth={860}>
      <div style={{ marginBottom: 14 }}>
        <Link href="/settings" style={{ display: "inline-flex", alignItems: "center", gap: 5, color: "var(--text-secondary)", textDecoration: "none", fontSize: 12.5 }}>
          <ArrowLeft size={14} strokeWidth={1.6} /> Back to Settings
        </Link>
      </div>

      <div style={{ marginBottom: 16 }}>
        <h1 style={{ fontSize: 18, fontWeight: 600, margin: 0, display: "flex", alignItems: "center", gap: 8 }}>
          <KeyRound size={18} strokeWidth={1.6} style={{ color: "var(--accent)" }} />
          SSH Public Keys
        </h1>
        <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "4px 0 0" }}>
          Pubkey-only authentication for Hearth SSH gateway. Only <span className="mono">ssh-ed25519</span> and <span className="mono">ssh-rsa</span> (≥ 2048-bit) keys are accepted.
        </p>
      </div>

      {errorMsg && (
        <div role="alert" style={{ display: "flex", alignItems: "center", gap: 8, padding: "10px 12px", marginBottom: 14, borderRadius: 6, border: "1px solid var(--error)", background: "rgba(248,81,73,0.1)", color: "var(--error)", fontSize: 12.5 }}>
          <AlertCircle size={15} strokeWidth={1.8} />
          <span>{errorMsg}</span>
        </div>
      )}

      {/* Add key form */}
      <form
        onSubmit={(e) => void handleAdd(e)}
        style={{
          padding: "16px 18px",
          borderRadius: 8,
          background: "var(--bg-panel)",
          border: "1px solid var(--border)",
          marginBottom: 16,
        }}
      >
        <div style={{ fontSize: 13, fontWeight: 600, marginBottom: 10 }}>Add SSH key</div>
        <label htmlFor="ssh-key-name" style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
          Title
        </label>
        <input
          id="ssh-key-name"
          value={name}
          onChange={(e) => setName(e.target.value)}
          placeholder="Work laptop"
          style={inputStyle}
        />
        <label htmlFor="ssh-key-body" style={{ display: "block", fontSize: 12, color: "var(--text-secondary)", marginBottom: 4 }}>
          Public key (<span className="mono">ssh-ed25519</span> or <span className="mono">ssh-rsa ≥ 2048-bit</span>)
        </label>
        <textarea
          id="ssh-key-body"
          value={publicKey}
          onChange={(e) => setPublicKey(e.target.value)}
          rows={3}
          placeholder="ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAA..."
          style={{ ...inputStyle, fontFamily: "ui-monospace, monospace", fontSize: 12, resize: "vertical" }}
        />
        <button
          type="submit"
          disabled={submitting || !name.trim() || !publicKey.trim()}
          style={{
            display: "inline-flex",
            alignItems: "center",
            gap: 6,
            padding: "7px 14px",
            borderRadius: 6,
            border: "none",
            background: "var(--accent)",
            color: "#fff",
            fontWeight: 600,
            fontSize: 12.5,
            cursor: "pointer",
            opacity: submitting || !name.trim() || !publicKey.trim() ? 0.6 : 1,
          }}
        >
          <Plus size={14} strokeWidth={1.8} />
          {submitting ? "Adding…" : "Add key"}
        </button>
      </form>

      {/* Keys list */}
      <div style={{ borderRadius: 8, background: "var(--bg-panel)", border: "1px solid var(--border)", overflow: "hidden" }}>
        {loading ? (
          <div style={{ padding: 20, fontSize: 12.5, color: "var(--text-muted)" }}>Loading keys…</div>
        ) : keys.length === 0 ? (
          <div style={{ padding: 28, textAlign: "center", fontSize: 12.5, color: "var(--text-muted)" }}>
            No SSH public keys registered yet.
          </div>
        ) : (
          <table style={{ width: "100%", borderCollapse: "collapse", fontSize: 12 }}>
            <thead>
              <tr style={{ borderBottom: "1px solid var(--border)", background: "var(--bg-surface)", color: "var(--text-muted)", textAlign: "left" }}>
                <th style={{ padding: "8px 12px" }}>Name</th>
                <th style={{ padding: "8px 12px" }}>Algorithm</th>
                <th style={{ padding: "8px 12px" }}>Fingerprint</th>
                <th style={{ padding: "8px 12px" }}>Last Used</th>
                <th style={{ padding: "8px 12px", textAlign: "right" }}>Delete</th>
              </tr>
            </thead>
            <tbody>
              {keys.map((k) => (
                <tr key={k.id} style={{ borderBottom: "1px solid var(--border)" }}>
                  <td style={{ padding: "9px 12px", fontWeight: 500 }}>{k.name}</td>
                  <td className="mono" style={{ padding: "9px 12px", color: "var(--text-secondary)" }}>
                    {k.algorithm}
                  </td>
                  <td className="mono" style={{ padding: "9px 12px", fontSize: 11.5 }}>
                    {k.fingerprint}
                  </td>
                  <td className="tabular-nums" style={{ padding: "9px 12px", color: "var(--text-secondary)" }}>
                    {k.lastUsedAt ? formatRelativeTime(k.lastUsedAt) : "Never"}
                  </td>
                  <td style={{ padding: "9px 12px", textAlign: "right" }}>
                    <button
                      onClick={() => void handleDelete(k)}
                      style={{
                        display: "inline-flex",
                        padding: 5,
                        borderRadius: 5,
                        border: "1px solid var(--border)",
                        background: "var(--bg-surface)",
                        color: "var(--error)",
                        cursor: "pointer",
                      }}
                      aria-label={`Delete ${k.name}`}
                    >
                      <Trash2 size={14} strokeWidth={1.6} />
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        )}
      </div>
    </SandboxShell>
  );
}

const inputStyle: React.CSSProperties = {
  width: "100%",
  padding: "8px 10px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 13,
  boxSizing: "border-box",
  marginBottom: 12,
};
