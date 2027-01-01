import { readFileSync } from "node:fs";
import { request as httpRequest } from "node:http";
import { StrataClient } from "@hearth/strata-client";
import { PrismaClient } from "@prisma/client";
import { loadTemplateBuilderConfig } from "./config.js";
import {
  buildTemplateBuilderApp,
  cleanupExpiredBuildSessions,
  type StrataTemplateClient,
} from "./server.js";

function readTokenFile(tokenFile?: string): string | undefined {
  if (!tokenFile) return undefined;
  const content = readFileSync(tokenFile, "utf8").trim();
  if (!content) throw new Error("STRATA_TOKEN_FILE is empty");
  return content;
}

function createUnixSocketFetch(socketPath: string): typeof globalThis.fetch {
  return async (input, init) => {
    const rawUrl =
      typeof input === "string" ? input : input instanceof URL ? input.href : input.url;
    const parsed = new URL(rawUrl);
    const path = `${parsed.pathname}${parsed.search}`;

    const headers: Record<string, string> = {};
    if (init?.headers) {
      if (init.headers instanceof Headers) {
        init.headers.forEach((value, key) => {
          headers[key] = value;
        });
      } else if (Array.isArray(init.headers)) {
        for (const [key, value] of init.headers) {
          if (key !== undefined && value !== undefined) headers[key] = value;
        }
      } else {
        Object.assign(headers, init.headers);
      }
    }

    const body =
      typeof init?.body === "string" || Buffer.isBuffer(init?.body)
        ? init.body
        : init?.body instanceof Uint8Array
          ? Buffer.from(init.body)
          : undefined;

    return new Promise<Response>((resolve, reject) => {
      const req = httpRequest(
        {
          socketPath,
          path,
          method: init?.method ?? "GET",
          headers,
          signal: init?.signal ?? undefined,
        },
        (res) => {
          const chunks: Buffer[] = [];
          res.on("data", (chunk: Buffer) => chunks.push(chunk));
          res.on("end", () => {
            const outHeaders = new Headers();
            for (const [k, v] of Object.entries(res.headers)) {
              if (Array.isArray(v)) {
                for (const item of v) outHeaders.append(k, item);
              } else if (v !== undefined) {
                outHeaders.set(k, v);
              }
            }
            const status = res.statusCode ?? 500;
            const buf = status === 204 || status === 304 ? null : Buffer.concat(chunks);
            resolve(new Response(buf, { status, headers: outHeaders }));
          });
        },
      );
      req.on("error", reject);
      if (body !== undefined) req.write(body);
      req.end();
    });
  };
}

function createStrataAdapter(config: {
  STRATA_BASE_URL?: string | undefined;
  STRATA_SOCKET_PATH?: string | undefined;
  STRATA_TOKEN_FILE?: string | undefined;
}): StrataTemplateClient {
  const token = readTokenFile(config.STRATA_TOKEN_FILE);
  const baseUrl = config.STRATA_BASE_URL ?? (config.STRATA_SOCKET_PATH ? "http://strata.local" : "");
  if (!baseUrl) {
    throw new Error("Either STRATA_BASE_URL or STRATA_SOCKET_PATH must be configured");
  }
  const client = new StrataClient({
    baseUrl,
    token,
    ...(config.STRATA_SOCKET_PATH ? { fetch: createUnixSocketFetch(config.STRATA_SOCKET_PATH) } : {}),
  });

  return {
    listImages: () => client.listImages(),
    createSandbox: (req) => client.createSandbox(req),
    stopSandbox: (id) => client.stopSandbox(id),
    deleteSandbox: async (id, purge) => {
      await client.deleteSandbox(id, purge);
    },
    commitTemplate: (sandboxId, req) => client.commitTemplate(sandboxId, req),
    deleteImage: (idOrRef) => client.deleteImage(idOrRef),
    terminalURL: (id) => client.terminalURL(id),
  };
}

async function main(): Promise<void> {
  const config = loadTemplateBuilderConfig(process.env);
  const prisma = new PrismaClient({ datasources: { db: { url: config.DATABASE_URL } } });
  const strata = createStrataAdapter(config);

  const app = await buildTemplateBuilderApp({ config, prisma, strata });

  // Sweep expired ephemeral build sandboxes every 60s.
  const sweepTimer = setInterval(() => {
    void cleanupExpiredBuildSessions(prisma, strata).catch((err) => {
      app.log.warn({ err }, "expired build session sweep failed");
    });
  }, 60_000);
  sweepTimer.unref();

  let shuttingDown = false;
  const shutdown = async (signal: string) => {
    if (shuttingDown) return;
    shuttingDown = true;
    clearInterval(sweepTimer);
    app.log.info({ signal }, "shutting down template-builder");
    try {
      await app.close();
      await prisma.$disconnect();
      process.exit(0);
    } catch (err) {
      app.log.error({ err }, "template-builder shutdown error");
      process.exit(1);
    }
  };

  process.on("SIGINT", () => void shutdown("SIGINT"));
  process.on("SIGTERM", () => void shutdown("SIGTERM"));

  await app.listen({
    host: config.TEMPLATE_BUILDER_HOST,
    port: config.TEMPLATE_BUILDER_PORT,
  });
  app.log.info(
    {
      host: config.TEMPLATE_BUILDER_HOST,
      port: config.TEMPLATE_BUILDER_PORT,
      enabled: config.TEMPLATE_BUILDER_ENABLED,
      accessMode: config.accessMode,
      maxConcurrentPerUser: config.MAX_CONCURRENT_BUILDS_PER_USER,
      maxConcurrentGlobal: config.MAX_CONCURRENT_BUILDS_GLOBAL,
      strataMode: config.STRATA_SOCKET_PATH ? "unix_socket" : "http",
    },
    "template-builder listening",
  );
}

void main().catch((err) => {
  console.error(err instanceof Error ? err.message : String(err));
  process.exit(1);
});
