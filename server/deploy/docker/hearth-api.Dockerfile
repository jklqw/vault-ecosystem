# Built from context `server/`
FROM node:22-bookworm-slim AS builder
ENV CI=true
RUN apt-get update && apt-get install -y --no-install-recommends openssl ca-certificates python3 make g++ && rm -rf /var/lib/apt/lists/*
RUN corepack enable && corepack prepare pnpm@10.34.9 --activate

WORKDIR /build/hearth
COPY hearth/pnpm-lock.yaml hearth/pnpm-workspace.yaml hearth/package.json hearth/tsconfig.base.json ./
COPY hearth/packages ./packages
COPY hearth/apps/api ./apps/api

RUN pnpm install --frozen-lockfile --filter @ide/api... \
    && pnpm --filter @ide/contracts build \
    && pnpm --filter @ide/database build \
    && pnpm --filter @ide/sandbox build \
    && pnpm --filter @hearth/strata-client build \
    && pnpm --filter @ide/api build

FROM node:22-bookworm-slim AS runner
RUN apt-get update && apt-get install -y --no-install-recommends openssl ca-certificates wget dumb-init && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=builder --chown=node:node /build/hearth /app
USER node
ENV NODE_ENV=production API_PORT=3001 API_HOST=0.0.0.0
EXPOSE 3001
HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -q -O - http://127.0.0.1:3001/healthz >/dev/null || exit 1
ENTRYPOINT ["/usr/bin/dumb-init", "--"]
CMD ["node", "apps/api/dist/index.js"]
