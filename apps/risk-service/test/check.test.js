'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const text = require('../src/text');
const { createCheck, plan, next, opening, quickLabel, bank, CLOSING } = require('../src/check');

const CALL_NEW = ['CALL_ACTIVE', 'NEW_RECIPIENT', 'CALL_NEW_RECIPIENT'];
const offline = { classify: async () => ({ label: 'UNSURE', reply: '' }), bridge: async () => '' };

test('bank: fixed, checked questions with a red-flag answer each', () => {
  assert.equal(bank.max, 3);
  assert.equal(bank.questions.length, 7);
  for (const q of bank.questions) {
    assert.ok(['YES', 'NO'].includes(q.redFlag), q.id);
    assert.ok(q.text.endsWith('?') && q.text.length <= 120, q.text);
    assert.equal(text.blocked(q.text), null, q.text);
  }
  assert.equal(bank.questions.find((q) => q.id === 'RECIPIENT_CALLBACK').redFlag, 'NO');
});

test('plan: the heaviest signal questions first, at most 3, never twice', () => {
  // In a call with a new recipient: the three call questions (a "yes" is a red flag for each).
  assert.deepEqual(plan(CALL_NEW).map((q) => q.id), ['CALL_ASKED', 'CALL_AUTHORITY', 'CALL_SECRET']);
  assert.deepEqual(plan(['DRAINS_BALANCE', 'CALL_ACTIVE', 'NEW_RECIPIENT']).map((q) => q.id),
    ['SAFE_ACCOUNT', 'CALL_ASKED', 'CALL_AUTHORITY']);
  assert.deepEqual(plan(['SCREEN_SHARED', 'NEW_RECIPIENT']).map((q) => q.id), ['SCREEN_GUIDED', 'RECIPIENT_CALLBACK', 'FALLBACK']);
  assert.deepEqual(plan(['SCREEN_SHARED']).map((q) => q.id), ['SCREEN_GUIDED', 'FALLBACK', 'CALL_SECRET']);
  // Not in a call: no question that speaks of "the caller".
  assert.ok(plan(['NEW_RECIPIENT', 'RAPID_NEW_PAYEES']).every((q) => !q.inCall));
  assert.deepEqual(plan([]).map((q) => q.id), ['FALLBACK', 'CALL_SECRET', 'RECIPIENT_CALLBACK']);
  const asked = [];
  for (let i = 0; i < 3; i += 1) asked.push(next(CALL_NEW, asked).id);
  assert.equal(new Set(asked).size, 3);
  assert.equal(next(CALL_NEW, asked), null);
});

test('opening: a calm line with the reasons in plain words', () => {
  assert.equal(opening(['CALL_ACTIVE', 'NEW_RECIPIENT']),
    'Mình thấy bạn đang trong cuộc gọi và chuyển cho người lần đầu nhận. Mình hỏi nhanh 3 câu để chắc bạn an toàn nhé.');
  assert.ok(opening([]).startsWith('Mình thấy giao dịch này có điểm cần kiểm tra.'));
});

test('quickLabel: clear answers need no model; anything ambiguous goes to it', () => {
  assert.equal(quickLabel('ừ họ bảo chuyển gấp'), 'YES');
  assert.equal(quickLabel('Dạ có'), 'YES');
  assert.equal(quickLabel('không'), 'NO');
  assert.equal(quickLabel('dạ không'), 'NO');
  assert.equal(quickLabel('chưa gọi'), 'NO');
  assert.equal(quickLabel('tôi không chắc lắm'), 'UNSURE');
  assert.equal(quickLabel('hình như vậy'), 'UNSURE');
  // "không được cúp máy" means yes to "were you told not to hang up": never a quick NO.
  assert.equal(quickLabel('không được cúp máy'), null);
  assert.equal(quickLabel(''), null);
});

test('flow: opening asks question 1; each answer gets the next one; nothing after 3', async () => {
  const bridged = [];
  const llm = { classify: async () => assert.fail('buttons are not classified'), bridge: async (q) => { bridged.push(q.answer); return 'Cảm ơn bạn đã trả lời.'; } };
  const check = createCheck({ llm });
  const first = await check({ checkMode: true, opening: true, contextCodes: CALL_NEW, askedIds: [] });
  assert.equal(first.source, 'PRESET');
  assert.equal(first.questionId, 'CALL_ASKED');
  assert.equal(first.questionRedFlag, 'YES');
  const second = await check({ checkMode: true, contextCodes: CALL_NEW, askedIds: ['CALL_ASKED'], choice: 'YES' });
  assert.equal(second.questionId, 'CALL_AUTHORITY');
  assert.equal(second.answer, 'Cảm ơn bạn đã trả lời.');
  assert.equal(second.classified, '');
  const done = await check({ checkMode: true, contextCodes: CALL_NEW, askedIds: ['CALL_ASKED', 'CALL_AUTHORITY', 'CALL_SECRET'], choice: 'NO' });
  assert.equal(done.questionId, '');
  assert.equal(done.answer, CLOSING, 'a closing line, no model call, after the last answer');
  assert.deepEqual(bridged, ['YES']);
});

test('typed answers: quick label first, then the model; unclear or failed is UNSURE and the check goes on', async () => {
  const yes = await createCheck({ llm: offline })({ checkMode: true, contextCodes: CALL_NEW, askedIds: ['CALL_ASKED'], message: 'ừ họ bảo chuyển gấp' });
  assert.equal(yes.classified, 'YES');
  assert.equal(yes.questionId, 'CALL_AUTHORITY');
  const judged = createCheck({ llm: { classify: async () => ({ label: 'NO', reply: 'Mình hiểu rồi.' }), bridge: async () => '' } });
  const no = await judged({ checkMode: true, contextCodes: CALL_NEW, askedIds: ['CALL_ASKED'], message: 'mình tự quyết định thôi' });
  assert.equal(no.classified, 'NO');
  assert.equal(no.answer, 'Mình hiểu rồi.');
  assert.equal(no.source, 'LLM');
  const failed = await createCheck({ llm: offline })({ checkMode: true, contextCodes: CALL_NEW, askedIds: ['CALL_ASKED'], message: 'để xem đã' });
  assert.equal(failed.classified, 'UNSURE');
  assert.equal(failed.questionId, 'CALL_AUTHORITY', 'still asks the next question');
  assert.equal(failed.answer, '');
});
