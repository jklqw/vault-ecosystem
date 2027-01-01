"use client";

import { useState } from "react";
import { Archive, ChevronDown, ChevronRight, Globe, Lock, Play, Plus, Upload } from "lucide-react";
import { formatBytes } from "@/lib/hearth-api";
import type { BaseImageItem, TemplateItem, TemplateVersionItem } from "@/lib/template-studio-api";

function shortDigest(d: string): string {
  const raw = d.replace(/^sha256:/, "");
  return raw.length > 12 ? `${raw.slice(0, 12)}…` : raw;
}

function statusBadgeStyle(status: string): React.CSSProperties {
  if (status === "PUBLISHED") {
    return {
      color: "var(--success)",
      borderColor: "var(--success)",
      background: "rgba(46,160,67,0.1)",
    };
  }
  if (status === "BUILDING") {
    return {
      color: "var(--warning)",
      borderColor: "var(--warning)",
      background: "rgba(210,153,34,0.1)",
    };
  }
  return {
    color: "var(--text-muted)",
    borderColor: "var(--border)",
    background: "var(--bg-surface)",
  };
}

export function TemplateCatalogPanel({
  templates,
  baseImages,
  canPublishGlobal,
  creating,
  busyVersionId,
  onCreateTemplate,
  onPublishVersion,
  onArchiveVersion,
  onSelectForBuild,
}: {
  templates: TemplateItem[];
  baseImages: BaseImageItem[];
  canPublishGlobal: boolean;
  creating: boolean;
  busyVersionId: string | null;
  onCreateTemplate: (payload: {
    slug: string;
    name: string;
    description?: string;
    baseOs: string;
    visibility: "PRIVATE" | "GLOBAL";
  }) => Promise<boolean>;
  onPublishVersion: (templateId: string, version: TemplateVersionItem) => Promise<void>;
  onArchiveVersion: (templateId: string, version: TemplateVersionItem) => Promise<void>;
  onSelectForBuild: (templateId: string) => void;
}) {
  const [slug, setSlug] = useState("");
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");
  const [baseOs, setBaseOs] = useState(baseImages[0]?.name ?? "ubuntu-24.04");
  const [visibility, setVisibility] = useState<"PRIVATE" | "GLOBAL">("PRIVATE");
  const [expanded, setExpanded] = useState<Record<string, boolean>>({});
  const [confirmTarget, setConfirmTarget] = useState<{
    action: "publish" | "archive";
    templateId: string;
    templateName: string;
    version: TemplateVersionItem;
  } | null>(null);

  const uniqueBaseOs = Array.from(
    new Set([
      ...baseImages.map((img) => img.name),
      ...(baseImages.length === 0 ? ["ubuntu-24.04"] : []),
    ]),
  );

  async function handleCreate(e: React.FormEvent) {
    e.preventDefault();
    const ok = await onCreateTemplate({
      slug: slug.trim().toLowerCase(),
      name: name.trim(),
      ...(description.trim() ? { description: description.trim() } : {}),
      baseOs: baseOs.trim() || "ubuntu-24.04",
      visibility: canPublishGlobal ? visibility : "PRIVATE",
    });
    if (ok) {
      setSlug("");
      setName("");
      setDescription("");
    }
  }

  return (
    <div style={{ display: "flex", flexDirection: "column", gap: 16 }}>
      {/* Create Template Form */}
      <form
        onSubmit={(e) => void handleCreate(e)}
        style={{
          padding: 16,
          borderRadius: 8,
          border: "1px solid var(--border)",
          background: "var(--bg-panel)",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8, marginBottom: 12 }}>
          <Plus size={15} strokeWidth={1.8} style={{ color: "var(--accent)" }} />
          <h2 style={{ fontSize: 13.5, fontWeight: 600, margin: 0 }}>Create template</h2>
        </div>

        <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
          <div>
            <label htmlFor="tpl-slug" style={labelStyle}>
              Slug
            </label>
            <input
              id="tpl-slug"
              value={slug}
              onChange={(e) => setSlug(e.target.value)}
              placeholder="node-22-dev"
              required
              style={inputStyle}
            />
          </div>
          <div>
            <label htmlFor="tpl-name" style={labelStyle}>
              Display name
            </label>
            <input
              id="tpl-name"
              value={name}
              onChange={(e) => setName(e.target.value)}
              placeholder="Node 22 Dev"
              required
              style={inputStyle}
            />
          </div>
          <div>
            <label htmlFor="tpl-base-os" style={labelStyle}>
              Base OS
            </label>
            <select
              id="tpl-base-os"
              value={baseOs}
              onChange={(e) => setBaseOs(e.target.value)}
              style={inputStyle}
            >
              {uniqueBaseOs.map((os) => (
                <option key={os} value={os}>
                  {os}
                </option>
              ))}
            </select>
          </div>
          <div>
            <label htmlFor="tpl-visibility" style={labelStyle}>
              Visibility
            </label>
            <select
              id="tpl-visibility"
              value={canPublishGlobal ? visibility : "PRIVATE"}
              onChange={(e) => setVisibility(e.target.value as "PRIVATE" | "GLOBAL")}
              disabled={!canPublishGlobal}
              style={inputStyle}
            >
              <option value="PRIVATE">PRIVATE</option>
              {canPublishGlobal && <option value="GLOBAL">GLOBAL</option>}
            </select>
          </div>
        </div>

        <div>
          <label htmlFor="tpl-description" style={labelStyle}>
            Description <span style={{ color: "var(--text-muted)" }}>(optional)</span>
          </label>
          <input
            id="tpl-description"
            value={description}
            onChange={(e) => setDescription(e.target.value)}
            placeholder="Custom toolchain stack and system libraries"
            style={inputStyle}
          />
        </div>

        <div style={{ display: "flex", justifyContent: "flex-end" }}>
          <button
            type="submit"
            disabled={creating || !slug.trim() || !name.trim()}
            style={{
              ...primaryBtnStyle,
              opacity: creating || !slug.trim() || !name.trim() ? 0.6 : 1,
            }}
          >
            <Plus size={14} strokeWidth={1.8} />
            {creating ? "Creating…" : "Create template"}
          </button>
        </div>
      </form>

      {/* Template Catalog List */}
      <div
        style={{
          borderRadius: 8,
          border: "1px solid var(--border)",
          background: "var(--bg-panel)",
          overflow: "hidden",
        }}
      >
        <div
          style={{
            padding: "10px 14px",
            borderBottom: "1px solid var(--border)",
            background: "var(--bg-surface)",
            display: "flex",
            alignItems: "center",
            justifyContent: "space-between",
          }}
        >
          <span style={{ fontSize: 12.5, fontWeight: 600 }}>Templates &amp; Versions</span>
          <span className="tabular-nums" style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
            {templates.length} total
          </span>
        </div>

        {templates.length === 0 ? (
          <div style={{ padding: 20, fontSize: 12.5, color: "var(--text-muted)" }}>
            No templates yet. Create one above to start building an immutable OS version.
          </div>
        ) : (
          <div>
            {templates.map((tpl) => {
              const isOpen = expanded[tpl.id] ?? true;
              return (
                <div
                  key={tpl.id}
                  style={{ borderBottom: "1px solid var(--border)" }}
                >
                  <div
                    style={{
                      display: "flex",
                      alignItems: "center",
                      gap: 10,
                      padding: "10px 14px",
                    }}
                  >
                    <button
                      type="button"
                      onClick={() =>
                        setExpanded((prev) => ({ ...prev, [tpl.id]: !isOpen }))
                      }
                      aria-label={isOpen ? `Collapse ${tpl.name}` : `Expand ${tpl.name}`}
                      style={{
                        border: "none",
                        background: "transparent",
                        color: "var(--text-secondary)",
                        cursor: "pointer",
                        padding: 2,
                        display: "inline-flex",
                      }}
                    >
                      {isOpen ? (
                        <ChevronDown size={15} strokeWidth={1.6} />
                      ) : (
                        <ChevronRight size={15} strokeWidth={1.6} />
                      )}
                    </button>

                    <div style={{ flex: 1, minWidth: 0 }}>
                      <div style={{ display: "flex", alignItems: "center", gap: 8, flexWrap: "wrap" }}>
                        <span style={{ fontSize: 13, fontWeight: 600 }}>{tpl.name}</span>
                        <span className="mono" style={{ fontSize: 11.5, color: "var(--text-muted)" }}>
                          {tpl.slug}
                        </span>
                        <span
                          style={{
                            display: "inline-flex",
                            alignItems: "center",
                            gap: 4,
                            fontSize: 11,
                            padding: "1px 6px",
                            borderRadius: 4,
                            border: "1px solid var(--border)",
                            color: "var(--text-secondary)",
                          }}
                        >
                          {tpl.visibility === "GLOBAL" ? (
                            <Globe size={11} strokeWidth={1.6} />
                          ) : (
                            <Lock size={11} strokeWidth={1.6} />
                          )}
                          {tpl.visibility}
                        </span>
                        <span style={{ fontSize: 11, color: "var(--text-muted)" }}>
                          base: {tpl.baseOs}
                        </span>
                      </div>
                      {tpl.description && (
                        <div style={{ fontSize: 12, color: "var(--text-secondary)", marginTop: 2 }}>
                          {tpl.description}
                        </div>
                      )}
                    </div>

                    <button
                      type="button"
                      onClick={() => onSelectForBuild(tpl.id)}
                      style={smallBtnStyle}
                    >
                      <Play size={12} strokeWidth={1.7} />
                      Build version
                    </button>
                  </div>

                  {isOpen && (
                    <div style={{ padding: "0 14px 12px 38px" }}>
                      {tpl.versions.length === 0 ? (
                        <div style={{ fontSize: 12, color: "var(--text-muted)", padding: "4px 0" }}>
                          No sealed versions yet.
                        </div>
                      ) : (
                        <table
                          style={{
                            width: "100%",
                            borderCollapse: "collapse",
                            fontSize: 12,
                          }}
                        >
                          <thead>
                            <tr style={{ color: "var(--text-muted)", textAlign: "left", borderBottom: "1px solid var(--border)" }}>
                              <th style={thStyle}>Version</th>
                              <th style={thStyle}>Digest</th>
                              <th style={thStyle}>Size</th>
                              <th style={thStyle}>Status</th>
                              <th style={{ ...thStyle, textAlign: "right" }}>Actions</th>
                            </tr>
                          </thead>
                          <tbody>
                            {tpl.versions.map((ver) => {
                              const isBusy = busyVersionId === ver.id;
                              return (
                                <tr key={ver.id} style={{ borderBottom: "1px solid var(--border)" }}>
                                  <td style={tdStyle}>
                                    <span className="mono" style={{ fontWeight: 500 }}>
                                      {ver.version}
                                    </span>
                                  </td>
                                  <td style={tdStyle}>
                                    <span className="mono" title={ver.digestSha256} style={{ color: "var(--text-secondary)" }}>
                                      {shortDigest(ver.digestSha256)}
                                    </span>
                                  </td>
                                  <td style={tdStyle} className="tabular-nums">
                                    {formatBytes(ver.sizeBytes)}
                                  </td>
                                  <td style={tdStyle}>
                                    <span
                                      style={{
                                        display: "inline-block",
                                        padding: "1px 6px",
                                        borderRadius: 4,
                                        border: "1px solid",
                                        fontSize: 11,
                                        fontWeight: 500,
                                        ...statusBadgeStyle(ver.status),
                                      }}
                                    >
                                      {ver.status}
                                    </span>
                                  </td>
                                  <td style={{ ...tdStyle, textAlign: "right" }}>
                                    <div style={{ display: "inline-flex", gap: 6 }}>
                                      {ver.status !== "PUBLISHED" && (
                                        <button
                                          type="button"
                                          disabled={isBusy}
                                          onClick={() =>
                                            setConfirmTarget({
                                              action: "publish",
                                              templateId: tpl.id,
                                              templateName: tpl.name,
                                              version: ver,
                                            })
                                          }
                                          style={smallBtnStyle}
                                        >
                                          <Upload size={12} strokeWidth={1.6} />
                                          Publish
                                        </button>
                                      )}
                                      {ver.status !== "DEPRECATED" && (
                                        <button
                                          type="button"
                                          disabled={isBusy}
                                          onClick={() =>
                                            setConfirmTarget({
                                              action: "archive",
                                              templateId: tpl.id,
                                              templateName: tpl.name,
                                              version: ver,
                                            })
                                          }
                                          style={smallBtnStyle}
                                        >
                                          <Archive size={12} strokeWidth={1.6} />
                                          Archive
                                        </button>
                                      )}
                                    </div>
                                  </td>
                                </tr>
                              );
                            })}
                          </tbody>
                        </table>
                      )}
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        )}
      </div>

      {/* Inline Publish / Archive Confirmation Modal */}
      {confirmTarget && (
        <div
          style={{
            position: "fixed",
            inset: 0,
            background: "rgba(0,0,0,0.55)",
            display: "grid",
            placeItems: "center",
            zIndex: 60,
            padding: 16,
          }}
          onClick={() => setConfirmTarget(null)}
        >
          <div
            role="dialog"
            aria-label={confirmTarget.action === "publish" ? "Confirm publish" : "Confirm archive"}
            onClick={(e) => e.stopPropagation()}
            style={{
              width: "100%",
              maxWidth: 400,
              background: "var(--bg-panel)",
              border: "1px solid var(--border)",
              borderRadius: 10,
              padding: 18,
            }}
          >
            <h3 style={{ fontSize: 14.5, fontWeight: 600, margin: "0 0 8px" }}>
              {confirmTarget.action === "publish" ? "Publish version" : "Archive version"}
            </h3>
            <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 14px" }}>
              {confirmTarget.action === "publish"
                ? `Publish ${confirmTarget.templateName} (${confirmTarget.version.version}) so users can boot sandboxes from it?`
                : `Mark ${confirmTarget.templateName} (${confirmTarget.version.version}) as deprecated? Existing sandboxes continue running.`}
            </p>
            <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
              <button onClick={() => setConfirmTarget(null)} style={smallBtnStyle}>
                Cancel
              </button>
              <button
                onClick={() => {
                  const t = confirmTarget;
                  setConfirmTarget(null);
                  if (t.action === "publish") {
                    void onPublishVersion(t.templateId, t.version);
                  } else {
                    void onArchiveVersion(t.templateId, t.version);
                  }
                }}
                style={{
                  ...primaryBtnStyle,
                  padding: "6px 12px",
                  background: confirmTarget.action === "archive" ? "var(--warning)" : "var(--accent)",
                }}
              >
                {confirmTarget.action === "publish" ? "Confirm Publish" : "Confirm Archive"}
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

const labelStyle: React.CSSProperties = {
  display: "block",
  fontSize: 11.5,
  color: "var(--text-secondary)",
  marginBottom: 4,
};

const inputStyle: React.CSSProperties = {
  width: "100%",
  padding: "7px 9px",
  borderRadius: 6,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  fontSize: 12.5,
  boxSizing: "border-box",
  marginBottom: 10,
};

const thStyle: React.CSSProperties = {
  padding: "6px 8px",
  fontWeight: 500,
};

const tdStyle: React.CSSProperties = {
  padding: "7px 8px",
  verticalAlign: "middle",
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

const smallBtnStyle: React.CSSProperties = {
  display: "inline-flex",
  alignItems: "center",
  gap: 5,
  padding: "4px 9px",
  borderRadius: 5,
  border: "1px solid var(--border)",
  background: "var(--bg-surface)",
  color: "var(--text-primary)",
  cursor: "pointer",
  fontSize: 11.5,
  fontWeight: 500,
};
