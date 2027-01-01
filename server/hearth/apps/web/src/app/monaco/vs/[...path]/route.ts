import { existsSync } from "node:fs";
import { readFile, realpath } from "node:fs/promises";
import { extname, join, resolve, sep } from "node:path";
import { NextResponse } from "next/server";

export const runtime = "nodejs";
export const dynamic = "force-dynamic";

let cachedRoot: string | null = null;

async function getMonacoVsRoot(): Promise<string> {
  if (cachedRoot) return cachedRoot;
  const candidates = [
    join(process.cwd(), "node_modules", "monaco-editor", "min", "vs"),
    join(process.cwd(), "apps", "web", "node_modules", "monaco-editor", "min", "vs"),
  ];
  for (const dir of candidates) {
    if (existsSync(dir)) {
      cachedRoot = await realpath(dir);
      return cachedRoot;
    }
  }
  throw new Error("monaco-editor/min/vs directory not found");
}

const MIME_BY_EXT: Record<string, string> = {
  ".js": "application/javascript; charset=utf-8",
  ".mjs": "application/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".ttf": "font/ttf",
  ".woff": "font/woff",
  ".woff2": "font/woff2",
  ".svg": "image/svg+xml",
  ".json": "application/json; charset=utf-8",
};

/**
 * Serves local `monaco-editor/min/vs` assets strictly same-origin at `/monaco/vs/*`
 * (trailing `/vs` segment required so Monaco's AMD worker loader computes `baseUrl`
 * as `<origin>/monaco/` instead of mangling `/monaco-vs` into `/monaco-/vs`).
 */
export async function GET(
  _req: Request,
  ctx: { params: Promise<{ path: string[] }> },
): Promise<Response> {
  const { path } = await ctx.params;
  if (!Array.isArray(path) || path.length === 0) {
    return NextResponse.json({ error: "Not found" }, { status: 404 });
  }
  for (const seg of path) {
    if (!seg || seg === "." || seg === ".." || seg.includes("\\") || seg.includes("\0")) {
      return NextResponse.json({ error: "Invalid path" }, { status: 400 });
    }
  }

  const root = await getMonacoVsRoot();
  const target = resolve(join(root, ...path));
  if (!target.startsWith(`${root}${sep}`)) {
    return NextResponse.json({ error: "Forbidden" }, { status: 403 });
  }

  try {
    const data = await readFile(target);
    const contentType = MIME_BY_EXT[extname(target).toLowerCase()] ?? "application/octet-stream";
    return new NextResponse(new Uint8Array(data), {
      status: 200,
      headers: {
        "Content-Type": contentType,
        "Cache-Control": "public, max-age=31536000, immutable",
        "X-Content-Type-Options": "nosniff",
      },
    });
  } catch {
    return NextResponse.json({ error: "Not found" }, { status: 404 });
  }
}
