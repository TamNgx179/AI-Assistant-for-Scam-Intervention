'use strict';

// risk-service (P29): serves proto/ai/v1/risk.proto, loaded at runtime like stubs/ai-stub. ScoreSession,
// Assess, Converse and AnalyzeConversation are fixed rules (src/rules.js); AssistantChat answers the
// precheck chat with written presets and DeepSeek (src/assistant.js, src/deepseek.js).
//
// Environment:
//   AI_SERVICE_HOST    bind address            (default 127.0.0.1; AI_STUB_HOST is read too)
//   AI_SERVICE_PORT    port, 0 = any free port (default 50051; AI_STUB_PORT is read too)
//   AI_SERVICE_PROTO   path to risk.proto      (default ../../proto/ai/v1/risk.proto)
//   DEEPSEEK_API_KEY   optional; without it typed questions get written fallback answers
//   DEEPSEEK_MODEL     default deepseek-flash
// A local apps/risk-service/.env.local is loaded when present (never committed, never printed).

const fs = require('node:fs');
const path = require('node:path');
const grpc = require('@grpc/grpc-js');
const protoLoader = require('@grpc/proto-loader');
const { HealthImplementation } = require('grpc-health-check');
const rules = require('./rules');
const { createAssistant, presets } = require('./assistant');
const { createDeepSeek } = require('./deepseek');

const DEFAULT_PROTO = path.resolve(__dirname, '..', '..', '..', 'proto', 'ai', 'v1', 'risk.proto');
const ENV_FILE = path.resolve(__dirname, '..', '.env.local');
const SERVICE_NAME = 'ai.v1.RiskService';

function loadService(protoPath) {
  const definition = protoLoader.loadSync(protoPath, {
    keepCase: false,
    longs: Number,
    enums: String,
    defaults: false,
    arrays: true,
    oneofs: true,
  });
  return grpc.loadPackageDefinition(definition).ai.v1.RiskService.service;
}

/** Wraps a sync or async rule; a thrown error is an INTERNAL status, never a crash. */
function handler(rule) {
  return (call, callback) => {
    Promise.resolve()
      .then(() => rule(call.request))
      .then((answer) => callback(null, answer))
      .catch((error) => {
        console.error(`risk-service rule_failed error=${error?.name || 'Error'}`);
        callback({ code: grpc.status.INTERNAL, details: 'ai-service error' });
      });
  };
}

/**
 * Starts the service and resolves with { server, port, options }. {@code overrides.llm} replaces the
 * DeepSeek client (tests); otherwise one is built from the environment.
 */
function start(overrides = {}) {
  const env = process.env;
  const options = {
    host: overrides.host ?? env.AI_SERVICE_HOST ?? env.AI_STUB_HOST ?? '127.0.0.1',
    port: Number(overrides.port ?? env.AI_SERVICE_PORT ?? env.AI_STUB_PORT ?? 50051),
    protoPath: overrides.protoPath ?? env.AI_SERVICE_PROTO ?? env.AI_STUB_PROTO ?? DEFAULT_PROTO,
  };
  const llm = overrides.llm ?? createDeepSeek({
    apiKey: env.DEEPSEEK_API_KEY || '',
    model: env.DEEPSEEK_MODEL || undefined,
    fallbacks: presets.fallbacks,
  });
  if (!llm.enabled) {
    console.warn('risk-service warning: DEEPSEEK_API_KEY is not set; typed questions get written fallback answers');
  }

  const server = new grpc.Server();
  server.addService(loadService(options.protoPath), {
    scoreSession: handler(rules.scoreSession),
    assess: handler(rules.assess),
    converse: handler(rules.converse),
    analyzeConversation: handler(rules.analyzeConversation),
    assistantChat: handler(createAssistant({ llm })),
  });
  new HealthImplementation({ '': 'SERVING', [SERVICE_NAME]: 'SERVING' }).addToServer(server);

  return new Promise((resolve, reject) => {
    server.bindAsync(`${options.host}:${options.port}`, grpc.ServerCredentials.createInsecure(), (error, port) => {
      if (error) {
        reject(error);
        return;
      }
      resolve({ server, port, options: { ...options, llm: llm.enabled ? llm.model : 'off' } });
    });
  });
}

module.exports = { start, loadService, DEFAULT_PROTO };

if (require.main === module) {
  if (fs.existsSync(ENV_FILE)) process.loadEnvFile(ENV_FILE);
  start()
    .then(({ server, port, options }) => {
      console.log(`risk-service listening on ${options.host}:${port} llm=${options.llm}`);
      const stop = () => server.tryShutdown(() => process.exit(0));
      process.on('SIGINT', stop);
      process.on('SIGTERM', stop);
    })
    .catch((error) => {
      console.error(`risk-service failed to start: ${error.message}`);
      process.exit(1);
    });
}
