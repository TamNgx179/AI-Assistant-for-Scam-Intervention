'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const text = require('../src/text');
const { createAssistant, chipsFor, presets } = require('../src/assistant');

const USER = 'ASSISTANT_ROLE_USER';
const BOT = 'ASSISTANT_ROLE_ASSISTANT';
const noLlm = { enabled: true, answer: async () => assert.fail('a chip must not reach the LLM'), classify: async () => ({}), bridge: async () => '' };

test('presets: no two written answers overlap (Jaccard of word trigrams below 0.4)', () => {
  const answers = [...presets.chips.map((chip) => chip.answer), ...presets.fallbacks];
  for (let i = 0; i < answers.length; i += 1) {
    for (let j = i + 1; j < answers.length; j += 1) {
      const similarity = text.jaccard(answers[i], answers[j]);
      assert.ok(similarity < 0.4, `${similarity.toFixed(2)}: "${answers[i]}" / "${answers[j]}"`);
    }
  }
});

test('presets: at most 3 sentences, no number, no link, nothing the post-check would block', () => {
  const all = [...presets.chips.map((chip) => chip.answer), ...presets.fallbacks];
  for (const answer of all) {
    assert.ok(text.sentences(answer).length <= 3, answer);
    assert.ok(answer.length <= text.MAX_CHARS, answer);
    assert.equal(/\d/.test(answer), false, answer);
    assert.equal(text.blocked(answer), null, answer);
  }
  assert.equal(presets.chips.length, 5);
  for (const chip of presets.chips) assert.ok(chip.question.length <= 80, chip.question);
});

test('general assistant: two chips give two different written answers, a used chip is not offered again', async () => {
  const chat = createAssistant({ llm: noLlm });
  const firstChip = chipsFor([], [])[0];
  const first = await chat({ message: firstChip, history: [] });
  assert.equal(first.source, 'PRESET');
  assert.ok(!first.suggestions.includes(firstChip));
  const history = [{ role: USER, text: firstChip }, { role: BOT, text: first.answer }];
  const second = await chat({ message: first.suggestions[0], history });
  assert.equal(second.source, 'PRESET');
  assert.notEqual(second.answer, first.answer);
  assert.ok(text.jaccard(first.answer, second.answer) < 0.4);
  assert.ok(!second.suggestions.includes(firstChip));
  assert.ok(!second.suggestions.includes(first.suggestions[0]));
});

test('general assistant: typed text goes to the LLM; no key or a failure gives the topic answer', async () => {
  const seen = [];
  const llm = { enabled: true, answer: async (query) => { seen.push(query); return { text: 'Hãy dừng lại và tự kiểm tra.', source: 'LLM' }; } };
  const reply = await createAssistant({ llm })({ message: 'Có người nhắn mượn tiền gấp', history: [] });
  assert.equal(reply.source, 'LLM');
  assert.deepEqual(seen[0].codes, []);
  const offline = await createAssistant({ llm: { enabled: false } })({ message: 'Bị đòi mã OTP thì làm gì?', history: [] });
  assert.equal(offline.source, 'FALLBACK');
  assert.ok(offline.answer.includes('OTP'));
  const failing = { enabled: true, answer: async () => ({ text: presets.fallbacks[0], source: 'FALLBACK' }) };
  const failed = await createAssistant({ llm: failing })({ message: 'Lỡ chuyển tiền cho kẻ gian thì làm gì?', history: [] });
  assert.equal(failed.source, 'FALLBACK');
  assert.ok(failed.answer.includes('tổng đài'));
});

test('check mode is the assistant asking, never chips', async () => {
  const reply = await createAssistant({ llm: noLlm })({ checkMode: true, opening: true, contextCodes: ['CALL_ACTIVE'], askedIds: [] });
  assert.equal(reply.questionId, 'CALL_ASKED');
  assert.deepEqual(reply.suggestions, []);
});
