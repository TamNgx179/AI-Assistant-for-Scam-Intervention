'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const grpc = require('@grpc/grpc-js');
const protoLoader = require('@grpc/proto-loader');
const { start, DEFAULT_PROTO } = require('../src/server');

// A client built from the same proto file, talking to the stub over real TCP.
const definition = protoLoader.loadSync(DEFAULT_PROTO, { longs: Number, enums: String, defaults: true, oneofs: true });
const RiskService = grpc.loadPackageDefinition(definition).ai.v1.RiskService;
const healthDefinition = protoLoader.loadSync(require.resolve('grpc-health-check/proto/health/v1/health.proto'), { enums: String });
const Health = grpc.loadPackageDefinition(healthDefinition).grpc.health.v1.Health;

function unary(client, method, request, deadlineMs = 2000) {
  return new Promise((resolve, reject) => {
    client[method](request, { deadline: Date.now() + deadlineMs }, (error, response) =>
      error ? reject(error) : resolve(response));
  });
}

async function withStub(options, body) {
  const { server, port } = await start({ port: 0, ...options });
  const client = new RiskService(`127.0.0.1:${port}`, grpc.credentials.createInsecure());
  try {
    await body(client, port);
  } finally {
    client.close();
    server.forceShutdown();
  }
}

test('serves the three RPCs from proto/ai/v1/risk.proto', async () => {
  await withStub({}, async (client) => {
    const score = await unary(client, 'scoreSession',
      { sessionId: 's', events: [{ type: 'call_active', atMs: 1 }, { type: 'field_paste', atMs: 2 }] });
    assert.equal(score.riskLevel, 'RISK_LEVEL_HIGH');
    assert.equal(score.interrupt, true);

    const assessment = await unary(client, 'assess', { transferId: 't', isNewPayee: false, signals: {} });
    assert.equal(assessment.riskLevel, 'RISK_LEVEL_LOW');

    const reply = await unary(client, 'converse', { transferId: 't', turnSeq: 1, answer: 'ok' });
    assert.equal(reply.outcome, 'nextQuestion');
  });
});

test('reports SERVING on the standard gRPC health service', async () => {
  await withStub({}, async (_client, port) => {
    const health = new Health(`127.0.0.1:${port}`, grpc.credentials.createInsecure());
    try {
      const all = await unary(health, 'check', { service: '' });
      const risk = await unary(health, 'check', { service: 'ai.v1.RiskService' });
      assert.equal(all.status, 'SERVING');
      assert.equal(risk.status, 'SERVING');
    } finally {
      health.close();
    }
  });
});

test('invalid mode answers with UNSPECIFIED values and no converse outcome', async () => {
  await withStub({ mode: 'invalid' }, async (client) => {
    const assessment = await unary(client, 'assess', { transferId: 't', signals: {} });
    assert.equal(assessment.riskLevel, 'RISK_LEVEL_UNSPECIFIED');
    const reply = await unary(client, 'converse', { transferId: 't', turnSeq: 1, answer: 'ok' });
    assert.equal(reply.outcome, undefined);
  });
});

test('error mode answers INTERNAL', async () => {
  await withStub({ mode: 'error' }, async (client) => {
    await assert.rejects(unary(client, 'assess', { transferId: 't' }), (error) => error.code === grpc.status.INTERNAL);
  });
});

test('delay makes a short client deadline expire', async () => {
  await withStub({ delayMs: 300 }, async (client) => {
    await assert.rejects(unary(client, 'assess', { transferId: 't' }, 100),
      (error) => error.code === grpc.status.DEADLINE_EXCEEDED);
  });
});

test('rejects an unknown mode and a negative delay', async () => {
  await assert.rejects(start({ port: 0, mode: 'chaos' }), /AI_STUB_MODE/);
  await assert.rejects(start({ port: 0, delayMs: -1 }), /AI_STUB_DELAY_MS/);
});

test('serves AssistantChat; invalid mode answers a blank answer', async () => {
  await withStub({}, async (client) => {
    const reply = await unary(client, 'assistantChat', { userRef: 'r', message: 'mã otp', history: [], locale: 'vi' });
    assert.ok(reply.answer.includes('OTP'));
    assert.ok(reply.suggestions.length >= 1);
  });
  await withStub({ mode: 'invalid' }, async (client) => {
    const reply = await unary(client, 'assistantChat', { userRef: 'r', message: 'x' });
    assert.equal(reply.answer, '');
  });
});
