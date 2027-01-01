import type { FastifyInstance } from "fastify";

export async function templateRoutes(app: FastifyInstance): Promise<void> {
  app.get("/api/v1/templates", { preHandler: [app.requireAuth] }, async (request) => {
    const user = request.user!;
    const rows = await app.prisma.template.findMany({
      where: {
        status: "PUBLISHED",
        OR: [{ visibility: "GLOBAL" }, { ownerId: user.id }],
        versions: { some: { status: "PUBLISHED" } },
      },
      include: {
        versions: {
          where: { status: "PUBLISHED" },
          orderBy: { createdAt: "desc" },
        },
      },
      orderBy: [{ visibility: "asc" }, { name: "asc" }],
    });

    return {
      templates: rows.map((t) => ({
        id: t.id,
        slug: t.slug,
        name: t.name,
        description: t.description,
        baseOs: t.baseOs,
        ownerId: t.ownerId,
        visibility: t.visibility,
        status: t.status,
        createdAt: t.createdAt.toISOString(),
        updatedAt: t.updatedAt.toISOString(),
        versions: t.versions.map((v) => ({
          id: v.id,
          version: v.version,
          strataImageId: v.strataImageId,
          strataImageRef: v.strataImageRef,
          digestSha256: v.digestSha256,
          sizeBytes: Number(v.sizeBytes),
          changelog: v.changelog,
          status: v.status,
          createdAt: v.createdAt.toISOString(),
        })),
      })),
    };
  });
}
