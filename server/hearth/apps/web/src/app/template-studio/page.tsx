"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { AlertCircle, Layers, Lock, RefreshCw } from "lucide-react";
import { SandboxShell, iconBtnStyle } from "@/components/SandboxShell";
import { BuildSessionWorkbench } from "@/components/template-studio/BuildSessionWorkbench";
import { SealVersionModal } from "@/components/template-studio/SealVersionModal";
import { TemplateCatalogPanel } from "@/components/template-studio/TemplateCatalogPanel";
import { api, ApiError } from "@/lib/api-client";
import {
  templateStudioApi,
  type BaseImageItem,
  type SealBuildSessionResponse,
  type StartBuildSessionResponse,
  type TemplateItem,
  type TemplateVersionItem,
} from "@/lib/template-studio-api";

export default function TemplateStudioPage() {
  const [userRole, setUserRole] = useState<string>("USER");
  const [loading, setLoading] = useState(true);
  const [gate, setGate] = useState<{ kind: "forbidden" | "disabled"; message: string } | null>(null);
  const [errorBanner, setErrorBanner] = useState<string | null>(null);

  const [baseImages, setBaseImages] = useState<BaseImageItem[]>([]);
  const [templates, setTemplates] = useState<TemplateItem[]>([]);
  const [selectedTemplateId, setSelectedTemplateId] = useState("");
  const [creating, setCreating] = useState(false);
  const [busyVersionId, setBusyVersionId] = useState<string | null>(null);

  const [activeSession, setActiveSession] = useState<StartBuildSessionResponse | null>(null);
  const [startingSession, setStartingSession] = useState(false);
  const [cancellingSession, setCancellingSession] = useState(false);

  const [showSealModal, setShowSealModal] = useState(false);
  const [sealing, setSealing] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [sealError, setSealError] = useState<string | null>(null);
  const [sealedResult, setSealedResult] = useState<SealBuildSessionResponse | null>(null);

  const canPublishGlobal = userRole === "OWNER" || userRole === "ADMIN";

  const loadAll = useCallback(async () => {
    setErrorBanner(null);
    try {
      const me = await api<{ role?: string }>("/api/v1/auth/me").catch(() => null);
      if (me?.role) setUserRole(me.role);

      const [baseRes, tplRes] = await Promise.all([
        templateStudioApi.listBaseImages(),
        templateStudioApi.listTemplates(),
      ]);
      setGate(null);
      setBaseImages(baseRes.images);
      setTemplates(tplRes.templates);
      setSelectedTemplateId((prev) => prev || tplRes.templates[0]?.id || "");
    } catch (err) {
      if (err instanceof ApiError) {
        if (err.status === 403) {
          setGate({
            kind: "forbidden",
            message: "Template Studio is restricted to authorized operators.",
          });
          return;
        }
        if (err.status === 503) {
          setGate({
            kind: "disabled",
            message: "Template Builder service is currently disabled or unreachable.",
          });
          return;
        }
        if (err.status === 429) {
          setErrorBanner(`Rate limit reached: ${err.message}`);
          return;
        }
        if (err.status === 401) {
          return;
        }
        setErrorBanner(err.message);
      } else {
        setErrorBanner("Failed to load Template Studio");
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void loadAll();
  }, [loadAll]);

  async function handleCreateTemplate(payload: {
    slug: string;
    name: string;
    description?: string;
    baseOs: string;
    visibility: "PRIVATE" | "GLOBAL";
  }): Promise<boolean> {
    setCreating(true);
    setErrorBanner(null);
    try {
      const created = await templateStudioApi.createTemplate(payload);
      setSelectedTemplateId(created.id);
      await loadAll();
      return true;
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : "Failed to create template");
      return false;
    } finally {
      setCreating(false);
    }
  }

  async function handleStartSession(payload: {
    templateId: string;
    targetVersion: string;
    baseImageRef: string;
    ttlMinutes: number;
  }) {
    setStartingSession(true);
    setErrorBanner(null);
    setSealedResult(null);
    try {
      const started = await templateStudioApi.startSession(payload);
      setActiveSession(started);
    } catch (err) {
      if (err instanceof ApiError && err.status === 429) {
        setErrorBanner(`Concurrency or rate limit reached: ${err.message}`);
      } else {
        setErrorBanner(err instanceof Error ? err.message : "Failed to start build session");
      }
    } finally {
      setStartingSession(false);
    }
  }

  async function handleCancelSession() {
    if (!activeSession) return;
    setCancellingSession(true);
    setErrorBanner(null);
    try {
      await templateStudioApi.cancelSession(activeSession.session.id);
      setActiveSession(null);
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : "Failed to cancel session");
    } finally {
      setCancellingSession(false);
    }
  }

  async function handleSeal(payload: { changelog?: string; scrubPaths?: string[] }) {
    if (!activeSession) return;
    setSealing(true);
    setSealError(null);
    try {
      const result = await templateStudioApi.sealSession(activeSession.session.id, payload);
      setSealedResult(result);
      await loadAll();
    } catch (err) {
      setSealError(err instanceof Error ? err.message : "Failed to seal template version");
    } finally {
      setSealing(false);
    }
  }

  async function handlePublishFromModal(visibility: "PRIVATE" | "GLOBAL") {
    if (!sealedResult || !activeSession) return;
    setPublishing(true);
    setSealError(null);
    try {
      await templateStudioApi.publishVersion(
        activeSession.session.templateId,
        sealedResult.version.id,
        visibility,
      );
      setShowSealModal(false);
      setSealedResult(null);
      setActiveSession(null);
      await loadAll();
    } catch (err) {
      setSealError(err instanceof Error ? err.message : "Failed to publish version");
    } finally {
      setPublishing(false);
    }
  }

  async function handlePublishVersion(templateId: string, version: TemplateVersionItem) {
    setBusyVersionId(version.id);
    setErrorBanner(null);
    try {
      await templateStudioApi.publishVersion(templateId, version.id);
      await loadAll();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : "Publish failed");
    } finally {
      setBusyVersionId(null);
    }
  }

  async function handleArchiveVersion(templateId: string, version: TemplateVersionItem) {
    setBusyVersionId(version.id);
    setErrorBanner(null);
    try {
      await templateStudioApi.archiveVersion(templateId, version.id);
      await loadAll();
    } catch (err) {
      setErrorBanner(err instanceof Error ? err.message : "Archive failed");
    } finally {
      setBusyVersionId(null);
    }
  }

  const activeTemplate = activeSession
    ? templates.find((t) => t.id === activeSession.session.templateId)
    : null;

  return (
    <SandboxShell maxWidth={1280}>
      <div style={{ display: "flex", alignItems: "center", gap: 12, marginBottom: 16 }}>
        <div>
          <h1
            style={{
              display: "flex",
              alignItems: "center",
              gap: 8,
              fontSize: 18,
              fontWeight: 600,
              margin: 0,
              letterSpacing: -0.2,
            }}
          >
            <Layers size={18} strokeWidth={1.7} style={{ color: "var(--accent)" }} />
            Template Studio
          </h1>
          <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "2px 0 0" }}>
            Build, scrub, seal, and publish immutable container OS templates.
          </p>
        </div>
        <div style={{ flex: 1 }} />
        <button
          onClick={() => void loadAll()}
          style={iconBtnStyle}
          title="Refresh"
          aria-label="Refresh"
        >
          <RefreshCw size={15} strokeWidth={1.6} />
        </button>
      </div>

      {gate ? (
        <section
          role="region"
          aria-label="Template Studio access status"
          style={{
            maxWidth: 480,
            margin: "48px auto",
            padding: 24,
            borderRadius: 10,
            border: "1px solid var(--border)",
            background: "var(--bg-panel)",
            textAlign: "center",
          }}
        >
          <Lock
            size={24}
            strokeWidth={1.6}
            style={{ color: "var(--text-muted)", marginBottom: 10 }}
          />
          <h2 style={{ fontSize: 16, fontWeight: 600, margin: "0 0 6px" }}>
            {gate.kind === "forbidden"
              ? "Template Studio access restricted"
              : "Template Builder disabled"}
          </h2>
          <p style={{ fontSize: 12.5, color: "var(--text-secondary)", margin: "0 0 16px" }}>
            {gate.message}
          </p>
          <Link
            href="/sandboxes"
            style={{
              display: "inline-flex",
              alignItems: "center",
              gap: 6,
              padding: "7px 14px",
              borderRadius: 6,
              border: "1px solid var(--border)",
              background: "var(--bg-surface)",
              color: "var(--text-primary)",
              textDecoration: "none",
              fontSize: 12.5,
              fontWeight: 500,
            }}
          >
            Back to Sandboxes
          </Link>
        </section>
      ) : (
        <>
          {errorBanner && (
            <div
              role="alert"
              style={{
                display: "flex",
                alignItems: "center",
                gap: 8,
                padding: "9px 12px",
                marginBottom: 14,
                borderRadius: 6,
                border: "1px solid var(--error)",
                background: "rgba(248,81,73,0.1)",
                color: "var(--error)",
                fontSize: 12.5,
              }}
            >
              <AlertCircle size={15} strokeWidth={1.8} />
              <span>{errorBanner}</span>
            </div>
          )}

          {loading ? (
            <div style={{ padding: 24, fontSize: 13, color: "var(--text-muted)" }}>
              Loading Template Studio…
            </div>
          ) : (
            <div
              style={{
                display: "grid",
                gridTemplateColumns: "minmax(0, 1.05fr) minmax(0, 1.2fr)",
                gap: 16,
                alignItems: "start",
              }}
            >
              <TemplateCatalogPanel
                templates={templates}
                baseImages={baseImages}
                canPublishGlobal={canPublishGlobal}
                creating={creating}
                busyVersionId={busyVersionId}
                onCreateTemplate={handleCreateTemplate}
                onPublishVersion={handlePublishVersion}
                onArchiveVersion={handleArchiveVersion}
                onSelectForBuild={(tplId) => setSelectedTemplateId(tplId)}
              />

              <BuildSessionWorkbench
                templates={templates}
                baseImages={baseImages}
                selectedTemplateId={selectedTemplateId}
                onSelectTemplateId={setSelectedTemplateId}
                activeSession={activeSession}
                starting={startingSession}
                cancelling={cancellingSession}
                onStartSession={handleStartSession}
                onOpenSealModal={() => {
                  setSealError(null);
                  setShowSealModal(true);
                }}
                onCancelSession={handleCancelSession}
              />
            </div>
          )}
        </>
      )}

      {showSealModal && activeSession && (
        <SealVersionModal
          templateName={activeTemplate?.name ?? activeSession.session.templateId}
          targetVersion={activeSession.session.targetVersion}
          canPublishGlobal={canPublishGlobal}
          currentVisibility={activeTemplate?.visibility ?? "PRIVATE"}
          sealedResult={sealedResult}
          sealing={sealing}
          publishing={publishing}
          error={sealError}
          onSeal={handleSeal}
          onPublish={handlePublishFromModal}
          onClose={() => setShowSealModal(false)}
        />
      )}
    </SandboxShell>
  );
}
