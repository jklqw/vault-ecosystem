# Built from context `server/` so `syncboard/packages/shared` resolves `file:../../../packages/ecosystem-pqc-ts`
FROM node:22-alpine AS builder
RUN apk add --no-cache openssl
RUN corepack enable && corepack prepare pnpm@10.34.9 --activate

WORKDIR /build/packages/ecosystem-pqc-ts
COPY packages/ecosystem-pqc-ts ./
RUN pnpm install --frozen-lockfile --config.strict-dep-builds=false && pnpm build

WORKDIR /build/syncboard
COPY syncboard/pnpm-workspace.yaml syncboard/package.json syncboard/pnpm-lock.yaml syncboard/.npmrc syncboard/tsconfig.base.json ./
COPY syncboard/packages/shared ./packages/shared
COPY syncboard/apps/server ./apps/server

RUN pnpm install --frozen-lockfile --filter server... \
    && pnpm --filter @syncboard/shared build \
    && pnpm --filter server exec prisma generate \
    && pnpm --filter server build \
    && pnpm prune --prod --ignore-scripts

FROM node:22-alpine AS runner
RUN apk add --no-cache dumb-init openssl
WORKDIR /app
ENV NODE_ENV=production PORT=3000
COPY --from=builder --chown=node:node /build/packages /app/packages
COPY --from=builder --chown=node:node /build/syncboard /app/syncboard
WORKDIR /app/syncboard
USER node
EXPOSE 3000
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:3000/api/v1/health >/dev/null || exit 1
ENTRYPOINT ["/usr/bin/dumb-init", "--"]
CMD ["node", "apps/server/dist/main.js"]
