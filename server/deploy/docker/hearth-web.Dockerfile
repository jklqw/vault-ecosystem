# Built from context `server/`
FROM node:22-alpine AS builder
ARG NEXT_PUBLIC_API_URL=""
ENV CI=true \
    NEXT_PUBLIC_API_URL=${NEXT_PUBLIC_API_URL}

RUN corepack enable && corepack prepare pnpm@10.34.9 --activate
WORKDIR /build/hearth
COPY hearth/pnpm-lock.yaml hearth/pnpm-workspace.yaml hearth/package.json hearth/tsconfig.base.json ./
COPY hearth/packages ./packages
COPY hearth/apps/web ./apps/web

RUN pnpm install --frozen-lockfile --filter @ide/web... \
    && pnpm --filter @ide/contracts build \
    && pnpm --filter @ide/editor build \
    && pnpm --filter @ide/web build

FROM node:22-alpine AS runner
RUN apk add --no-cache dumb-init
WORKDIR /app
ENV NODE_ENV=production PORT=3000
COPY --from=builder --chown=node:node /build/hearth /app
WORKDIR /app/apps/web
USER node
EXPOSE 3000
ENTRYPOINT ["/usr/bin/dumb-init", "--"]
CMD ["node", "node_modules/next/dist/bin/next", "start", "-p", "3000"]
