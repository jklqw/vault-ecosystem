# Built from context `server/` so `memoir/packages/crypto` resolves `file:../../../packages/ecosystem-pqc-ts`
FROM node:22-bookworm-slim AS builder
ENV CI=true
RUN corepack enable && corepack prepare pnpm@10.34.9 --activate

WORKDIR /build/packages/ecosystem-pqc-ts
COPY packages/ecosystem-pqc-ts ./
RUN pnpm install --frozen-lockfile --config.strict-dep-builds=false && pnpm build

WORKDIR /build/memoir
COPY memoir/pnpm-lock.yaml memoir/pnpm-workspace.yaml memoir/package.json memoir/tsconfig.base.json ./
COPY memoir/packages ./packages
COPY memoir/apps/web ./apps/web

RUN pnpm install --frozen-lockfile --filter @memoir/web... \
    && pnpm --filter @memoir/shared run build \
    && pnpm --filter @memoir/crypto run build \
    && pnpm --filter @memoir/web run build

FROM nginxinc/nginx-unprivileged:1.27-alpine AS runner
COPY --from=builder --chown=101:101 /build/memoir/apps/web/dist /usr/share/nginx/html
COPY deploy/nginx/spa-static.conf /etc/nginx/conf.d/default.conf
USER 101
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:8080/healthz >/dev/null || exit 1
