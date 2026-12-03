# Development stub of ai-service, used on the server until the AI team delivers ai-service.
# Serves proto/ai/v1/risk.proto with fixed rules (stubs/ai-stub).
FROM node:22-alpine

WORKDIR /app
COPY ai-stub/package.json ai-stub/package-lock.json ./
RUN npm ci --omit=dev && npm cache clean --force
COPY ai-stub/src ./src
COPY ai-stub/proto/ai/v1/risk.proto ./proto/risk.proto

ENV AI_STUB_HOST=0.0.0.0 \
    AI_STUB_PORT=50051 \
    AI_STUB_PROTO=/app/proto/risk.proto
USER node
EXPOSE 50051
CMD ["node", "src/server.js"]
