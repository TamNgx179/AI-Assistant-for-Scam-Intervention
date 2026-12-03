# risk-service (P29, apps/risk-service): fixed rules for ScoreSession / Assess / Converse /
# AnalyzeConversation, written presets and DeepSeek for the precheck assistant. Serves
# proto/ai/v1/risk.proto. DEEPSEEK_API_KEY comes from compose at run time, never from the image;
# without it typed questions get written fallback answers.
FROM node:22-alpine
WORKDIR /app
COPY risk-service/package.json risk-service/package-lock.json ./
RUN npm ci --omit=dev && npm cache clean --force
COPY risk-service/src ./src
COPY risk-service/proto/ai/v1/risk.proto ./proto/risk.proto
ENV AI_SERVICE_HOST=0.0.0.0 \
    AI_SERVICE_PORT=50051 \
    AI_SERVICE_PROTO=/app/proto/risk.proto
USER node
EXPOSE 50051
CMD ["node", "src/server.js"]
