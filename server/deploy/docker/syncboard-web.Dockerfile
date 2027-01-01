# Built from context `server/` so `syncboard/packages/shared` resolves `file:../../../packages/ecosystem-pqc-ts`
FROM node:22-alpine AS builder
ENV CI=true
RUN corepack enable && corepack prepare pnpm@10.34.9 --activate

WORKDIR /build/packages/ecosystem-pqc-ts
COPY packages/ecosystem-pqc-ts ./
RUN pnpm install --frozen-lockfile --config.strict-dep-builds=false && pnpm build

WORKDIR /build/syncboard
COPY syncboard/pnpm-workspace.yaml syncboard/package.json syncboard/pnpm-lock.yaml syncboard/.npmrc syncboard/tsconfig.base.json ./
COPY syncboard/packages/shared ./packages/shared
COPY syncboard/apps/web ./apps/web

RUN pnpm install --frozen-lockfile --filter web... \
    && pnpm --filter @syncboard/shared build \
    && pnpm --filter web build

FROM nginxinc/nginx-unprivileged:1.27-alpine AS runner
COPY --from=builder --chown=101:101 /build/syncboard/apps/web/dist /usr/share/nginx/html
COPY deploy/nginx/spa-static.conf /etc/nginx/conf.d/default.conf
USER 101
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:8080/healthz >/dev/null || exit 1
