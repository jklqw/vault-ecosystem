# Built from context `server/` so `memoir/packages/crypto` resolves `file:../../../packages/ecosystem-pqc-ts`
FROM node:22-bookworm-slim AS builder

RUN apt-get update && apt-get install -y --no-install-recommends openssl ca-certificates python3 make g++ && rm -rf /var/lib/apt/lists/*
RUN corepack enable && corepack prepare pnpm@10.34.9 --activate

WORKDIR /build/packages/ecosystem-pqc-ts
COPY packages/ecosystem-pqc-ts ./
RUN pnpm install --frozen-lockfile --config.strict-dep-builds=false && pnpm build

WORKDIR /build/memoir
COPY memoir/pnpm-lock.yaml memoir/pnpm-workspace.yaml memoir/package.json memoir/tsconfig.base.json ./
COPY memoir/packages ./packages
COPY memoir/apps/api ./apps/api

RUN pnpm install --frozen-lockfile --filter @memoir/api... \
    && pnpm --filter @memoir/api exec prisma generate \
    && pnpm --filter @memoir/shared run build \
    && pnpm --filter @memoir/crypto run build \
    && pnpm --filter @memoir/api run build

FROM node:22-bookworm-slim AS runner
RUN apt-get update && apt-get install -y --no-install-recommends openssl ca-certificates wget dumb-init && rm -rf /var/lib/apt/lists/*
RUN groupadd -g 10001 memoir && useradd -u 10001 -g memoir -s /bin/false -m memoir

WORKDIR /app
COPY --from=builder --chown=memoir:memoir /build/packages /app/packages
COPY --from=builder --chown=memoir:memoir /build/memoir/node_modules /app/memoir/node_modules
COPY --from=builder --chown=memoir:memoir /build/memoir/packages /app/memoir/packages
COPY --from=builder --chown=memoir:memoir /build/memoir/apps/api /app/memoir/apps/api
RUN mkdir -p /app/storage/uploads && chown -R memoir:memoir /app/storage

WORKDIR /app/memoir/apps/api
USER memoir
ENV NODE_ENV=production PORT=4000 HOST=0.0.0.0
EXPOSE 4000
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -qO- http://127.0.0.1:4000/api/v1/health || exit 1
ENTRYPOINT ["/usr/bin/dumb-init", "--"]
CMD ["node", "dist/main.js"]
