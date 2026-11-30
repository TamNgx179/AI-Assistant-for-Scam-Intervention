'use strict';

// gRPC stub of ai-service. Loads proto/ai/v1/risk.proto at runtime (no code generation), so it
// always serves exactly the contract the platform compiles against.
//
// Environment:
//   AI_STUB_HOST      bind address            (default 127.0.0.1)
//   AI_STUB_PORT      port, 0 = any free port (default 50051)
//   AI_STUB_DELAY_MS  delay before every answer, to exercise deadlines (default 0)
//   AI_STUB_MODE      ok | invalid | error     (default ok)
//   AI_STUB_PROTO     path to risk.proto       (default ../../proto/ai/v1/risk.proto)

const path = require('node:path');
const grpc = require('@grpc/grpc-js');
const protoLoader = require('@grpc/proto-loader');
const { HealthImplementation } = require('grpc-health-check');
const rules = require('./rules');

const DEFAULT_PROTO = path.resolve(__dirname, '..', '..', '..', 'proto', 'ai', 'v1', 'risk.proto');
const SERVICE_NAME = 'ai.v1.RiskService';
const MODES = new Set(['ok', 'invalid', 'error']);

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

// Answers a malformed message of the right type: what a buggy ai-service might send.
const INVALID = {
  scoreSession: () => ({ riskLevel: 'RISK_LEVEL_UNSPECIFIED', interrupt: false }),
  assess: () => ({ riskLevel: 'RISK_LEVEL_UNSPECIFIED', interrupt: false }),
  converse: () => ({ reasonCodes: [] }),
  analyzeConversation: () => ({ riskLevel: 'RISK_LEVEL_UNSPECIFIED' }),
  assistantChat: () => ({ answer: '' }),
};

function handler(name, rule, options) {
  return (call, callback) => {
    setTimeout(() => {
      if (options.mode === 'error') {
        callback({ code: grpc.status.INTERNAL, details: 'ai-stub error mode' });
        return;
      }
      const answer = options.mode === 'invalid' ? INVALID[name]() : rule(call.request);
      callback(null, answer);
    }, options.delayMs);
  };
}

/**
 * Starts the stub and resolves with { server, port }.
 * Options default to the AI_STUB_* environment variables.
 */
function start(overrides = {}) {
  const env = process.env;
  const options = {
    host: overrides.host ?? env.AI_STUB_HOST ?? '127.0.0.1',
    port: Number(overrides.port ?? env.AI_STUB_PORT ?? 50051),
    delayMs: Number(overrides.delayMs ?? env.AI_STUB_DELAY_MS ?? 0),
    mode: overrides.mode ?? env.AI_STUB_MODE ?? 'ok',
    protoPath: overrides.protoPath ?? env.AI_STUB_PROTO ?? DEFAULT_PROTO,
  };
  if (!MODES.has(options.mode)) {
    return Promise.reject(new Error(`AI_STUB_MODE must be one of ${[...MODES].join(', ')}`));
  }
  if (!Number.isInteger(options.delayMs) || options.delayMs < 0) {
    return Promise.reject(new Error('AI_STUB_DELAY_MS must be a non-negative integer'));
  }

  const server = new grpc.Server();
  server.addService(loadService(options.protoPath), {
    scoreSession: handler('scoreSession', rules.scoreSession, options),
    assess: handler('assess', rules.assess, options),
    converse: handler('converse', rules.converse, options),
    analyzeConversation: handler('analyzeConversation', rules.analyzeConversation, options),
    assistantChat: handler('assistantChat', rules.assistantChat, options),
  });
  new HealthImplementation({ '': 'SERVING', [SERVICE_NAME]: 'SERVING' }).addToServer(server);

  return new Promise((resolve, reject) => {
    server.bindAsync(`${options.host}:${options.port}`, grpc.ServerCredentials.createInsecure(), (error, port) => {
      if (error) {
        reject(error);
        return;
      }
      resolve({ server, port, options });
    });
  });
}

module.exports = { start, loadService, DEFAULT_PROTO };

if (require.main === module) {
  start()
    .then(({ server, port, options }) => {
      // The contract test waits for this exact line.
      console.log(`ai-stub listening on ${options.host}:${port} mode=${options.mode} delayMs=${options.delayMs}`);
      const stop = () => server.tryShutdown(() => process.exit(0));
      process.on('SIGINT', stop);
      process.on('SIGTERM', stop);
    })
    .catch((error) => {
      console.error(`ai-stub failed to start: ${error.message}`);
      process.exit(1);
    });
}
