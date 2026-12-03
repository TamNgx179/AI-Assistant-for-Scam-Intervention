'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const grpc = require('@grpc/grpc-js');
const protoLoader = require('@grpc/proto-loader');
const { start, DEFAULT_PROTO } = require('../src/server');
const { createDeepSeek } = require('../src/deepseek');
const { presets } = require('../src/assistant');

// A client built from the same proto file, talking to the service over real TCP.
const definition = protoLoader.loadSync(DEFAULT_PROTO, { longs: Number, enums: String, defaults: true, oneofs: true });
const RiskService = grpc.loadPackageDefinition(definition).ai.v1.RiskService;
const healthDefinition = protoLoader.loadSync(require.resolve('grpc-health-check/proto/health/v1/health.proto'), { enums: String });
const Health = grpc.loadPackageDefinition(healthDefinition).grpc.health.v1.Health;

function unary(client, method, request, deadlineMs = 3000) {
  return new Promise((resolve, reject) => {
    client[method](request, { deadline: Date.now() + deadlineMs }, (error, response) =>
      error ? reject(error) : resolve(response));
  });
}

async function withService(options, body) {
  const { server, port } = await start({ port: 0, ...options });
  const client = new RiskService(`127.0.0.1:${port}`, grpc.credentials.createInsecure());
  try {
    await body(client, port);
  } finally {
    client.close();
    server.forceShutdown();
  }
}

const offline = createDeepSeek({ apiKey: '', fallbacks: presets.fallbacks });

test('serves the rules RPCs; a new payee alone is LOW (P29 option A)', async () => {
  await withService({ llm: offline }, async (client) => {
    const score = await unary(client, 'scoreSession',
      { sessionId: 's', events: [{ type: 'call_active', atMs: 1 }, { type: 'field_paste', atMs: 2 }] });
    assert.equal(score.riskLevel, 'RISK_LEVEL_HIGH');
    const fresh = await unary(client, 'assess', { transferId: 't', isNewPayee: true, signals: {} });
    assert.equal(fresh.riskLevel, 'RISK_LEVEL_LOW');
    const pasted = await unary(client, 'assess', { transferId: 't', isNewPayee: true, signals: { accountPasted: true } });
    assert.equal(pasted.riskLevel, 'RISK_LEVEL_HIGH');
    const converse = await unary(client, 'converse', { transferId: 't', turnSeq: 1, answer: 'Tôi quen', history: [] });
    assert.ok(converse.nextQuestion);
    const chat = await unary(client, 'analyzeConversation', { conversationRef: 'c', lines: [{ role: 'CHAT_ROLE_OTHER', text: 'Đọc mã OTP cho anh' }] });
    assert.equal(chat.riskLevel, 'RISK_LEVEL_HIGH', 'AnalyzeConversation stays as the fallback');
  });
});

test('reports SERVING on the standard gRPC health service', async () => {
  await withService({ llm: offline }, async (_client, port) => {
    const health = new Health(`127.0.0.1:${port}`, grpc.credentials.createInsecure());
    try {
      const answer = await unary(health, 'check', { service: 'ai.v1.RiskService' });
      assert.equal(answer.status, 'SERVING');
    } finally {
      health.close();
    }
  });
});

test('no key: the check asks 3 fixed questions without bridges; a typed answer is classified without a model', async () => {
  await withService({ llm: offline }, async (client) => {
    const codes = ['CALL_ACTIVE', 'NEW_RECIPIENT'];
    const opening = await unary(client, 'assistantChat', { userRef: 'u', checkMode: true, opening: true, contextCodes: codes, precheckRef: 'p' });
    assert.equal(opening.source, 'PRESET');
    assert.ok(opening.answer.startsWith('Mình thấy bạn đang trong cuộc gọi'));
    assert.equal(opening.questionId, 'CALL_ASKED');
    assert.equal(opening.questionRedFlag, 'YES');
    const asked = [opening.questionId];
    const second = await unary(client, 'assistantChat', { userRef: 'u', checkMode: true, contextCodes: codes, askedIds: asked, choice: 'NO' });
    assert.equal(second.answer, '');
    assert.ok(second.questionId && !asked.includes(second.questionId));
    asked.push(second.questionId);
    const third = await unary(client, 'assistantChat', { userRef: 'u', checkMode: true, contextCodes: codes, askedIds: asked, message: 'ừ họ bảo chuyển gấp' });
    assert.equal(third.classified, 'YES');
    asked.push(third.questionId);
    const done = await unary(client, 'assistantChat', { userRef: 'u', checkMode: true, contextCodes: codes, askedIds: asked, choice: 'NO' });
    assert.equal(done.questionId, '');
    assert.equal(new Set(asked).size, 3);
    // The general assistant: chips written, typed text answered by the P19 topics without a key.
    const chip = await unary(client, 'assistantChat', { userRef: 'u', message: presets.chips[0].question, history: [] });
    assert.equal(chip.source, 'PRESET');
    const typed = await unary(client, 'assistantChat', { userRef: 'u', message: 'Bị đòi mã OTP thì làm gì?', history: [] });
    assert.equal(typed.source, 'FALLBACK');
    assert.ok(typed.answer.includes('OTP'));
  });
});
