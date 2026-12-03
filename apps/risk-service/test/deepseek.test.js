'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const text = require('../src/text');
const { createDeepSeek, ENDPOINT } = require('../src/deepseek');
const { presets } = require('../src/assistant');

const BOT = 'ASSISTANT_ROLE_ASSISTANT';

function reply(content, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => ({ choices: [{ message: { content } }], usage: { prompt_tokens: 120, completion_tokens: 40 } }),
  };
}

function client(responses, extra = {}) {
  const calls = [];
  const lines = [];
  const fetch = async (url, init) => {
    calls.push({ url, init, body: JSON.parse(init.body) });
    const next = responses.shift();
    if (next instanceof Error) throw next;
    if (typeof next === 'function') return next(init);
    return next;
  };
  const llm = createDeepSeek({ apiKey: 'test-key', fallbacks: presets.fallbacks, fetch, log: (line) => lines.push(line), ...extra });
  return { llm, calls, lines };
}

test('success: the request has the agreed shape and the answer is at most 3 sentences', async () => {
  const { llm, calls, lines } = client([reply('**Hãy cúp máy.** Tự gọi lại số chính thức mà bạn tự tra. Hỏi người thân trước khi chuyển. Câu thứ tư bị bỏ.')]);
  const answer = await llm.answer({ message: 'Người gọi bảo tôi giữ máy', codes: ['CALL_ACTIVE', 'NEW_RECIPIENT'], userRef: 'u1' });
  assert.equal(answer.source, 'LLM');
  assert.ok(text.sentences(answer.text).length <= 3, answer.text);
  assert.ok(!answer.text.includes('**'));
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, ENDPOINT);
  const body = calls[0].body;
  assert.equal(body.model, 'deepseek-flash');
  assert.deepEqual(body.thinking, { type: 'disabled' });
  assert.equal(body.temperature, 0.3);
  assert.equal(body.max_tokens, 220);
  assert.equal(body.messages[0].role, 'system');
  assert.ok(body.messages[0].content.includes('đang có cuộc gọi'));
  assert.equal(calls[0].init.headers.Authorization, 'Bearer test-key');
  // Logs: tokens and latency, never the text or the key.
  assert.ok(lines.some((line) => /tokens_in=120 tokens_out=40/.test(line) && /latency_ms=\d+/.test(line)));
  assert.ok(lines.every((line) => !line.includes('test-key') && !line.includes('cúp máy')));
});

test('timeout or 5xx is retried once, then the written fallback answers', async () => {
  const timeout = Object.assign(new Error('timed out'), { name: 'TimeoutError' });
  const retried = client([timeout, reply('Bạn hãy tự gọi lại số chính thức để hỏi.')]);
  assert.equal((await retried.llm.answer({ message: 'a' })).source, 'LLM');
  assert.equal(retried.calls.length, 2);

  const down = client([reply('', 503), reply('', 500)]);
  const answer = await down.llm.answer({ message: 'a' });
  assert.equal(answer.source, 'FALLBACK');
  assert.ok(presets.fallbacks.includes(answer.text));
  assert.equal(down.calls.length, 2);

  const refused = client([reply('', 401)]);
  assert.equal((await refused.llm.answer({ message: 'a' })).source, 'FALLBACK');
  assert.equal(refused.calls.length, 1, 'a 4xx is not retried');
});

test('a real timeout: the attempt is aborted within its budget', async () => {
  const hang = (init) => new Promise((resolve, reject) => {
    init.signal.addEventListener('abort', () => reject(Object.assign(new Error('aborted'), { name: 'TimeoutError' })));
  });
  const { llm, calls } = client([hang, hang], { attemptMs: 600, totalMs: 1500 });
  const started = Date.now();
  // AbortSignal.timeout does not keep the event loop alive (the gRPC server does in production).
  const keepAlive = setTimeout(() => {}, 5000);
  const answer = await llm.answer({ message: 'a' });
  clearTimeout(keepAlive);
  assert.equal(answer.source, 'FALLBACK');
  assert.ok(Date.now() - started < 1600);
  assert.ok(calls.length >= 1 && calls.length <= 2);
});

test('an answer that asks for the OTP or says "chắc chắn" is replaced; advice not to share it is kept', async () => {
  const asks = client([reply('Bạn hãy đọc mã OTP cho mình để kiểm tra giúp nhé.')]);
  assert.equal((await asks.llm.answer({ message: 'a' })).source, 'FALLBACK');
  const certain = client([reply('Giao dịch này chắc chắn an toàn.')]);
  assert.equal((await certain.llm.answer({ message: 'a' })).source, 'FALLBACK');
  const number = client([reply('Gọi số 0912345678 để được hỗ trợ.')]);
  assert.equal((await number.llm.answer({ message: 'a' })).source, 'FALLBACK');
  const advice = client([reply('Đừng đọc mã OTP cho ai, kể cả người xưng là nhân viên ngân hàng.')]);
  assert.equal((await advice.llm.answer({ message: 'a' })).source, 'LLM');
});

test('an answer repeating an earlier one is asked again once, then a different fallback', async () => {
  const earlier = 'Hãy cúp máy và tự gọi lại số chính thức mà bạn tự tra để hỏi cho chắc.';
  const history = [{ role: 'ASSISTANT_ROLE_USER', text: 'q' }, { role: BOT, text: earlier }];
  const fixed = client([reply(earlier), reply('Bạn có thể hỏi người thân trước khi chuyển.')]);
  const answer = await fixed.llm.answer({ message: 'còn gì nữa', history });
  assert.equal(answer.source, 'LLM');
  assert.equal(fixed.calls.length, 2);
  assert.ok(fixed.calls[1].body.messages.at(-1).content.includes('trùng ý'));

  const stubborn = client([reply(earlier), reply(earlier)]);
  const repeated = await stubborn.llm.answer({ message: 'còn gì nữa', history: [...history, { role: BOT, text: presets.fallbacks[0] }] });
  assert.equal(repeated.source, 'FALLBACK');
  assert.notEqual(repeated.text, presets.fallbacks[0]);
  assert.equal(stubborn.calls.length, 2);
});

test('without a key nothing is sent and the fallback answers', async () => {
  let called = false;
  const llm = createDeepSeek({ apiKey: '', fallbacks: presets.fallbacks, fetch: async () => { called = true; } });
  assert.equal(llm.enabled, false);
  const answer = await llm.answer({ message: 'a' });
  assert.equal(answer.source, 'FALLBACK');
  assert.equal(called, false);
});

test('at most 20 LLM questions per user and hour, then fallback', async () => {
  const responses = Array.from({ length: 21 }, (_, i) => reply(`Ý số ${'mới '.repeat(i + 1)}khác hẳn.`));
  const { llm, calls } = client(responses, { perHour: 20 });
  for (let i = 0; i < 20; i += 1) await llm.answer({ message: 'a', userRef: 'same' });
  assert.equal((await llm.answer({ message: 'a', userRef: 'same' })).source, 'FALLBACK');
  assert.equal(calls.length, 20);
});

test('text helpers: markdown is stripped and long answers are cut on a sentence boundary', () => {
  assert.equal(text.stripMarkdown('- **Một**\n- `Hai`\n# Ba'), 'Một Hai Ba');
  const long = `${'Câu dài '.repeat(30)}kết thúc. ${'Câu khác '.repeat(30)}kết thúc.`;
  const cut = text.limit(long);
  assert.ok(cut.length <= text.MAX_CHARS);
  assert.ok(cut.endsWith('.'));
});

test('check: a typed answer is classified with JSON at temperature 0, with one short reply', async () => {
  const { llm, calls } = client([reply('{"label":"yes","reply":"Mình hiểu, cảm ơn bạn đã nói thật."}')]);
  const judged = await llm.classify({ question: 'Người đang gọi có bảo bạn chuyển khoản này không?', answer: 'họ bảo làm luôn', userRef: 'u' });
  assert.deepEqual(judged, { label: 'YES', reply: 'Mình hiểu, cảm ơn bạn đã nói thật.' });
  assert.equal(calls[0].body.temperature, 0);
  assert.deepEqual(calls[0].body.response_format, { type: 'json_object' });
});

test('check: an unclear, invalid or failed classification is UNSURE', async () => {
  assert.equal((await client([reply('{"label":"maybe","reply":""}')]).llm.classify({ answer: 'a' })).label, 'UNSURE');
  assert.equal((await client([reply('không phải json')]).llm.classify({ answer: 'a' })).label, 'UNSURE');
  assert.equal((await client([reply('', 503), reply('', 503)]).llm.classify({ answer: 'a' })).label, 'UNSURE');
  const offline = createDeepSeek({ apiKey: '', fallbacks: presets.fallbacks });
  assert.deepEqual(await offline.classify({ answer: 'a' }), { label: 'UNSURE', reply: '' });
});

test('check: a bridge is one sentence of at most 25 words, never a question, never a repeat', async () => {
  assert.equal(await client([reply('Cảm ơn bạn. Câu thứ hai bị bỏ.')]).llm.bridge({ answer: 'NO' }), 'Cảm ơn bạn.');
  assert.equal(await client([reply('Bạn có chắc không?')]).llm.bridge({ answer: 'NO' }), '');
  assert.equal(await client([reply('Từ '.repeat(30) + 'cuối.')]).llm.bridge({ answer: 'NO' }), '');
  assert.equal(await client([reply('Bạn hãy đọc mã OTP cho mình.')]).llm.bridge({ answer: 'NO' }), '');
  const earlier = ['Cảm ơn bạn đã trả lời thật lòng nhé.'];
  assert.equal(await client([reply('Cảm ơn bạn đã trả lời thật lòng nhé.')]).llm.bridge({ answer: 'NO', earlier }), '');
  const slow = client([reply('', 500)]);
  assert.equal(await slow.llm.bridge({ answer: 'YES' }), '');
  assert.equal(slow.calls.length, 1, 'a bridge is not retried');
});
