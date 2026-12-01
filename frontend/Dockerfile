# syntax=docker/dockerfile:1
#
# Nexus frontend (Next.js) container image. Built and pushed by .github/workflows/publish.yml; see docs/CI_CD.md.
#
#   docker build -t nexus-frontend --build-arg NEXUS_BACKEND_URL=http://backend:8080 frontend
#
# NEXUS_BACKEND_URL is a BUILD argument on purpose: Next.js evaluates rewrites() (the same-origin /api proxy,
# ADR-0005) at build time and stores the destination in the build output, so it cannot be changed when the
# container starts. Build one image per backend address (the default suits a backend in the same pod/host).

ARG NODE_IMAGE=node:22.20.0-alpine

FROM ${NODE_IMAGE} AS deps
WORKDIR /app
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund

FROM ${NODE_IMAGE} AS build
WORKDIR /app
ARG NEXUS_BACKEND_URL=http://127.0.0.1:8080
ENV NEXUS_BACKEND_URL=${NEXUS_BACKEND_URL} \
    NEXT_OUTPUT_STANDALONE=1 \
    NEXT_TELEMETRY_DISABLED=1
COPY --from=deps /app/node_modules ./node_modules
COPY . .
RUN npm run build

FROM ${NODE_IMAGE} AS runtime
WORKDIR /app
ENV NODE_ENV=production \
    NEXT_TELEMETRY_DISABLED=1 \
    HOSTNAME=0.0.0.0 \
    PORT=3000
# Only the standalone server, its traced dependencies and the static assets; no source, no dev dependencies.
COPY --from=build --chown=node:node /app/.next/standalone ./
COPY --from=build --chown=node:node /app/.next/static ./.next/static
COPY --from=build --chown=node:node /app/public ./public
USER node
EXPOSE 3000
CMD ["node", "server.js"]
