# Built from context `server/` so `calendar-vault` resolves `file:../packages/ecosystem-pqc-ts`
FROM node:22-alpine AS builder
ARG VITE_USE_REAL_DRIVE=true
ARG VITE_DRIVE_URL=""
ENV CI=true \
    VITE_USE_REAL_DRIVE=${VITE_USE_REAL_DRIVE} \
    VITE_DRIVE_URL=${VITE_DRIVE_URL}

RUN corepack enable && corepack prepare pnpm@10.34.9 --activate
WORKDIR /build/packages/ecosystem-pqc-ts
COPY packages/ecosystem-pqc-ts ./
RUN pnpm install --frozen-lockfile --config.strict-dep-builds=false && pnpm build

WORKDIR /build/calendar-vault
COPY calendar-vault ./
RUN npm ci && npm run build

FROM nginxinc/nginx-unprivileged:1.27-alpine AS runner
COPY --from=builder --chown=101:101 /build/calendar-vault/dist /usr/share/nginx/html
COPY deploy/nginx/spa-static.conf /etc/nginx/conf.d/default.conf
USER 101
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:8080/healthz >/dev/null || exit 1
