import type { FastifyInstance } from "fastify";
import {
  CreatePortRouteSchema,
  PreviewPortSchema,
  UpdatePortRouteSchema,
  buildPortSubdomain,
  buildPreviewUrl,
  isAllowedPreviewPort,
} from "@ide/contracts";
import { AppError } from "../lib/errors.js";
import { audit } from "../services/audit.js";

function parsePortParam(raw: string): number {
  const num = Number(raw);
  if (!/^\d+$/.test(raw) || !Number.isSafeInteger(num) || !isAllowedPreviewPort(num)) {
    throw AppError.badRequest(
      "INVALID_PORT",
      "Port must be 80, 443, or an unprivileged port in 1024..65535",
    );
  }
  return PreviewPortSchema.parse(num);
}

interface MergedPortView {
  port: number;
  routeId: string | null;
  subdomain: string;
  previewUrl: string;
  isPublic: boolean;
  discovered: boolean;
  protocol: string | null;
  address: string | null;
  state: string | null;
  createdAt: string | null;
}

export async function portRoutes(app: FastifyInstance): Promise<void> {
  const authed = { preHandler: app.requireAuth };
  const previewDomain = app.env.PREVIEW_DOMAIN;
  const previewProto = app.env.isProduction ? "https" : "http";

  app.get("/api/v1/sandboxes/:id/ports", authed, async (request) => {
    const { id } = request.params as { id: string };
    const userId = request.user!.id;
    const record = await app.prisma.sandboxRecord.findFirst({
      where: { id, ownerId: userId, deletedAt: null },
    });
    if (!record) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }

    const routes = await app.prisma.portRoute.findMany({
      where: { sandboxId: record.id },
      orderBy: { port: "asc" },
    });

    const byPort = new Map<number, MergedPortView>();
    for (const r of routes) {
      byPort.set(r.port, {
        port: r.port,
        routeId: r.id,
        subdomain: r.subdomain,
        previewUrl: buildPreviewUrl(r.subdomain, previewDomain, previewProto),
        isPublic: r.isPublic,
        discovered: false,
        protocol: null,
        address: null,
        state: null,
        createdAt: r.createdAt.toISOString(),
      });
    }

    // Best-effort live discovery from Strata when sandbox is running.
    if (app.strata && record.state === "running") {
      try {
        const discovered = await app.strata.listSandboxPorts(record.strataSandboxId);
        for (const p of discovered.ports) {
          if (!isAllowedPreviewPort(p.port)) continue;
          const existing = byPort.get(p.port);
          if (existing) {
            existing.discovered = true;
            existing.protocol = p.protocol;
            existing.address = p.address;
            existing.state = p.state;
          } else {
            const subdomain = buildPortSubdomain(p.port, record.id);
            byPort.set(p.port, {
              port: p.port,
              routeId: null,
              subdomain,
              previewUrl: buildPreviewUrl(subdomain, previewDomain, previewProto),
              isPublic: false,
              discovered: true,
              protocol: p.protocol,
              address: p.address,
              state: p.state,
              createdAt: null,
            });
          }
        }
      } catch (err) {
        request.log.warn(
          { sandboxId: record.id, err: err instanceof Error ? err.message : "unknown" },
          "failed to discover sandbox ports from Strata",
        );
      }
    }

    const ports = [...byPort.values()].sort((a, b) => a.port - b.port);
    return { sandboxId: record.id, previewDomain, ports };
  });

  app.post("/api/v1/sandboxes/:id/ports", authed, async (request, reply) => {
    const { id } = request.params as { id: string };
    const userId = request.user!.id;
    const body = CreatePortRouteSchema.parse(request.body ?? {});

    const record = await app.prisma.sandboxRecord.findFirst({
      where: { id, ownerId: userId, deletedAt: null },
    });
    if (!record) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }

    const subdomain = buildPortSubdomain(body.port, record.id);
    const existing = await app.prisma.portRoute.findUnique({
      where: { sandboxId_port: { sandboxId: record.id, port: body.port } },
    });

    if (existing) {
      return reply.status(200).send({
        route: {
          id: existing.id,
          sandboxId: existing.sandboxId,
          port: existing.port,
          subdomain: existing.subdomain,
          previewUrl: buildPreviewUrl(existing.subdomain, previewDomain, previewProto),
          isPublic: existing.isPublic,
          createdAt: existing.createdAt.toISOString(),
        },
      });
    }

    const created = await app.prisma.portRoute.create({
      data: {
        sandboxId: record.id,
        port: body.port,
        subdomain,
        isPublic: body.isPublic,
      },
    });

    await audit(app.prisma, {
      userId,
      action: "port.route.created",
      outcome: "success",
      requestId: request.id,
      metadata: {
        sandboxId: record.id,
        port: created.port,
        subdomain: created.subdomain,
        isPublic: created.isPublic,
      },
    });

    return reply.status(201).send({
      route: {
        id: created.id,
        sandboxId: created.sandboxId,
        port: created.port,
        subdomain: created.subdomain,
        previewUrl: buildPreviewUrl(created.subdomain, previewDomain, previewProto),
        isPublic: created.isPublic,
        createdAt: created.createdAt.toISOString(),
      },
    });
  });

  app.patch("/api/v1/sandboxes/:id/ports/:port", authed, async (request) => {
    const { id, port: rawPort } = request.params as { id: string; port: string };
    const port = parsePortParam(rawPort);
    const body = UpdatePortRouteSchema.parse(request.body ?? {});
    const userId = request.user!.id;

    const record = await app.prisma.sandboxRecord.findFirst({
      where: { id, ownerId: userId, deletedAt: null },
    });
    if (!record) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }

    const existing = await app.prisma.portRoute.findUnique({
      where: { sandboxId_port: { sandboxId: record.id, port } },
    });
    if (!existing) {
      throw AppError.notFound("PORT_ROUTE_NOT_FOUND", "Port route not found");
    }

    const updated = await app.prisma.portRoute.update({
      where: { id: existing.id },
      data: { isPublic: body.isPublic },
    });

    await audit(app.prisma, {
      userId,
      action: "port.visibility.changed",
      outcome: "success",
      requestId: request.id,
      metadata: {
        sandboxId: record.id,
        port: updated.port,
        subdomain: updated.subdomain,
        previousIsPublic: existing.isPublic,
        isPublic: updated.isPublic,
      },
    });

    return {
      route: {
        id: updated.id,
        sandboxId: updated.sandboxId,
        port: updated.port,
        subdomain: updated.subdomain,
        previewUrl: buildPreviewUrl(updated.subdomain, previewDomain, previewProto),
        isPublic: updated.isPublic,
        createdAt: updated.createdAt.toISOString(),
      },
    };
  });

  app.delete("/api/v1/sandboxes/:id/ports/:port", authed, async (request, reply) => {
    const { id, port: rawPort } = request.params as { id: string; port: string };
    const port = parsePortParam(rawPort);
    const userId = request.user!.id;

    const record = await app.prisma.sandboxRecord.findFirst({
      where: { id, ownerId: userId, deletedAt: null },
    });
    if (!record) {
      throw AppError.notFound("SANDBOX_NOT_FOUND", "Sandbox not found");
    }

    const existing = await app.prisma.portRoute.findUnique({
      where: { sandboxId_port: { sandboxId: record.id, port } },
    });
    if (!existing) {
      throw AppError.notFound("PORT_ROUTE_NOT_FOUND", "Port route not found");
    }

    await app.prisma.portRoute.delete({ where: { id: existing.id } });

    await audit(app.prisma, {
      userId,
      action: "port.route.deleted",
      outcome: "success",
      requestId: request.id,
      metadata: {
        sandboxId: record.id,
        port: existing.port,
        subdomain: existing.subdomain,
      },
    });

    return reply.status(204).send();
  });
}
