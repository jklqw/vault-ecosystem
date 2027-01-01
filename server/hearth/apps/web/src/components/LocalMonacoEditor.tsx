"use client";

import Editor, { loader, type EditorProps } from "@monaco-editor/react";

let configured = false;

function ensureLocalMonacoLoader() {
  if (configured || typeof window === "undefined") return;
  configured = true;
  const origin = window.location.origin;
  const baseUrl = `${origin}/monaco/`;
  const vsPath = `${origin}/monaco/vs`;

  // Provide an absolute same-origin baseUrl inside worker blobs so Monaco's
  // AMD worker loader fetches language workers from <origin>/monaco/vs/...
  // with zero CDN access and full CSP compatibility ('self' + blob:).
  window.MonacoEnvironment = {
    baseUrl,
    getWorkerUrl() {
      const code = `self.MonacoEnvironment = { baseUrl: ${JSON.stringify(baseUrl)} };\nimportScripts(${JSON.stringify(`${vsPath}/base/worker/workerMain.js`)});`;
      return URL.createObjectURL(new Blob([code], { type: "application/javascript" }));
    },
  };
  loader.config({ paths: { vs: vsPath } });
}

export function LocalMonacoEditor(props: EditorProps) {
  ensureLocalMonacoLoader();
  return (
    <Editor
      loading={
        <div
          style={{
            height: "100%",
            display: "flex",
            alignItems: "center",
            justifyContent: "center",
            fontSize: 12,
            color: "var(--text-muted)",
            background: "var(--bg-canvas)",
          }}
        >
          Loading editor…
        </div>
      }
      {...props}
    />
  );
}
