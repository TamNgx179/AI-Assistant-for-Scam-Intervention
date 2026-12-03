'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const rules = require('../src/rules');

test('scoreSession: call plus paste is HIGH with an interrupt question', () => {
  const answer = rules.scoreSession({ events: [{ type: 'call_active' }, { type: 'field_paste' }] });
  assert.equal(answer.riskLevel, 'RISK_LEVEL_HIGH');
  assert.equal(answer.interrupt, true);
  assert.deepEqual(answer.pressureSignals, ['call_active', 'field_paste']);
  assert.equal(answer.firstQuestion, rules.CALL_QUESTION);
});

test('scoreSession: call plus backgrounding is HIGH', () => {
  const answer = rules.scoreSession({ events: [{ type: 'app_background' }, { type: 'call_active' }] });
  assert.equal(answer.riskLevel, 'RISK_LEVEL_HIGH');
  assert.deepEqual(answer.pressureSignals, ['call_active', 'app_background']);
});

test('scoreSession: paste alone is MEDIUM without interrupt, nothing is LOW', () => {
  assert.deepEqual(rules.scoreSession({ events: [{ type: 'field_paste' }] }),
    { riskLevel: 'RISK_LEVEL_MEDIUM', pressureSignals: ['field_paste'], interrupt: false });
  assert.deepEqual(rules.scoreSession({}), { riskLevel: 'RISK_LEVEL_LOW', pressureSignals: [], interrupt: false });
});

test('assess: new payee with pasted account or 3x amount is HIGH', () => {
  const pasted = rules.assess({ isNewPayee: true, signals: { accountPasted: true } });
  assert.equal(pasted.riskLevel, 'RISK_LEVEL_HIGH');
  assert.equal(pasted.firstQuestion, rules.NEW_PAYEE_QUESTION);
  assert.deepEqual(pasted.reasonCodes, ['NEW_PAYEE', 'ACCOUNT_PASTED']);

  const large = rules.assess({ isNewPayee: true, amountVsBaseline: 3.5, signals: {} });
  assert.deepEqual(large.reasonCodes, ['NEW_PAYEE', 'AMOUNT_ABOVE_BASELINE']);
});

// P29 (option A): the platform's risk score counts a new recipient; Assess no longer holds for it alone.
test('assess: exactly 3x is not above baseline; new payee alone is LOW; known payee is LOW', () => {
  assert.deepEqual(rules.assess({ isNewPayee: true, amountVsBaseline: 3, signals: {} }),
    { riskLevel: 'RISK_LEVEL_LOW', interrupt: false, reasonCodes: ['NEW_PAYEE'] });
  assert.deepEqual(rules.assess({ isNewPayee: true, signals: { accountPasted: false } }).riskLevel, 'RISK_LEVEL_LOW');
  assert.deepEqual(rules.assess({ isNewPayee: false, amountVsBaseline: 10, signals: { accountPasted: true } }),
    { riskLevel: 'RISK_LEVEL_LOW', interrupt: false, reasonCodes: [] });
});

test('converse: a coaching signal closes with CANCEL_SUGGESTED, case and Unicode form insensitive', () => {
  for (const answer of ['Họ bảo đọc mã OTP', 'BÊN CÔNG AN gọi', 'Họ nói là nhận thưởng'.normalize('NFD')]) {
    assert.deepEqual(rules.converse({ answer, history: [] }),
      { close: { recommendation: 'RECOMMENDATION_CANCEL_SUGGESTED' }, reasonCodes: ['COACHING_SIGNAL'] }, answer);
  }
});

test('converse: first answer gets the next question, second closes with RELEASE_OK', () => {
  assert.deepEqual(rules.converse({ answer: 'Tôi quen', history: [] }),
    { nextQuestion: rules.QUESTIONS[1], reasonCodes: [] });
  assert.deepEqual(rules.converse({ answer: 'Không', history: [{ turnSeq: 1 }] }),
    { close: { recommendation: 'RECOMMENDATION_RELEASE_OK' }, reasonCodes: [] });
});

test('analyzeConversation: pressure phrases from the other member are HIGH', () => {
  const answer = rules.analyzeConversation({ lines: [
    { role: 'CHAT_ROLE_SELF', text: 'Chào bạn' },
    { role: 'CHAT_ROLE_OTHER', text: 'Đọc giúp mình MÃ OTP vừa gửi nhé' },
  ] });
  assert.equal(answer.riskLevel, 'RISK_LEVEL_HIGH');
});

test('analyzeConversation: the protected member\'s own words never raise the level', () => {
  const answer = rules.analyzeConversation({ lines: [{ role: 'CHAT_ROLE_SELF', text: 'mã otp là gì vậy' }] });
  assert.equal(answer.riskLevel, 'RISK_LEVEL_LOW');
});

test('analyzeConversation: money talk is MEDIUM, small talk LOW', () => {
  assert.equal(rules.analyzeConversation({ lines: [{ role: 'CHAT_ROLE_OTHER', text: 'Cho mình vay ít tiền' }] }).riskLevel, 'RISK_LEVEL_MEDIUM');
  assert.equal(rules.analyzeConversation({ lines: [{ role: 'CHAT_ROLE_OTHER', text: 'Tối nay đi ăn không' }] }).riskLevel, 'RISK_LEVEL_LOW');
});

test('assistantChat: keywords pick a topic answer with at most 3 short suggestions', () => {
  const cases = [
    ['Họ đòi MÃ OTP của tôi', 'OTP'],
    ['Người tự xưng công an gọi', 'Cơ quan nhà nước'],
    ['Lỡ chuyển tiền cho kẻ gian thì làm gì?', 'tổng đài'],
    ['Có nên bấm [LINK evil.test] không', 'đường dẫn'],
    ['xin chào', 'trợ lý an toàn'],
  ];
  for (const [message, expected] of cases) {
    const answer = rules.assistantChat({ message, history: [] });
    assert.ok(answer.answer.includes(expected), `${message} -> ${answer.answer}`);
    assert.ok(answer.answer.length <= 2000);
    assert.ok(answer.suggestions.length <= 3);
    for (const suggestion of answer.suggestions) assert.ok(suggestion.length <= 80);
  }
});

test('converse: a SESSION_RISK hold (call) gets the call follow-up question, other reasons the usual one', () => {
  assert.deepEqual(rules.converse({ answer: 'Tôi quen', history: [], holdReason: 'SESSION_RISK' }),
    { nextQuestion: rules.CALL_FOLLOW_UP, reasonCodes: ['CALL_CONTEXT'] });
  assert.deepEqual(rules.converse({ answer: 'Tôi quen', history: [], holdReason: 'RULES' }),
    { nextQuestion: rules.QUESTIONS[1], reasonCodes: [] });
  // A coaching answer still closes first, whatever the reason.
  assert.equal(rules.converse({ answer: 'mã OTP', history: [], holdReason: 'SESSION_RISK' }).close.recommendation,
    'RECOMMENDATION_CANCEL_SUGGESTED');
});
// P29: a shared screen and a sensitive screen in a call are score signals of the platform now.
test('scoreSession: a shared screen or a sensitive screen in a call alone is no longer HIGH', () => {
  assert.equal(rules.scoreSession({ events: [{ type: 'screen_view' }, { type: 'screen_captured_on' }] }).riskLevel, 'RISK_LEVEL_LOW');
  assert.equal(rules.scoreSession({ events: [{ type: 'call_active' }, { type: 'sensitive_screen_in_call' }] }).riskLevel,
    'RISK_LEVEL_LOW');
  // The P13 rule stays: a call with a paste is HIGH.
  assert.equal(rules.scoreSession({ events: [{ type: 'screen_captured_on' }, { type: 'call_active' }, { type: 'field_paste' }] })
    .riskLevel, 'RISK_LEVEL_HIGH');
});
test('scoreSession: sharing that stopped, alone, changes nothing', () => {
  assert.deepEqual(rules.scoreSession({ events: [{ type: 'screen_captured_off' }] }),
    { riskLevel: 'RISK_LEVEL_LOW', pressureSignals: [], interrupt: false });
});
