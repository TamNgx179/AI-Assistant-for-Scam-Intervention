'use strict';

// Fixed, deterministic rules so the platform can be developed and demoed before the real
// ai-service exists. This is NOT a scam detector: the AI team owns the real model.

const QUESTIONS = [
  'Bạn có quen người nhận này ngoài đời không?',
  'Có ai đang yêu cầu bạn chuyển khoản gấp không?',
];
const CALL_QUESTION = 'Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?';
const NEW_PAYEE_QUESTION = 'Đây là người nhận mới. Bạn đã xác minh số tài khoản này chưa?';

// Answers that suggest the user is being coached by someone else.
const COACHING_SIGNALS = ['otp', 'công an', 'bảo mật', 'nhận thưởng', 'đang trên điện thoại'];
const RELEASE_AFTER_TURNS = 2;

function scoreSession(request) {
  const types = new Set((request.events || []).map((event) => event.type));
  if (types.has('call_active') && (types.has('field_paste') || types.has('app_background'))) {
    const signals = ['call_active', 'field_paste', 'app_background'].filter((type) => types.has(type));
    return { riskLevel: 'RISK_LEVEL_HIGH', pressureSignals: signals, interrupt: true, firstQuestion: CALL_QUESTION };
  }
  if (types.has('field_paste')) {
    return { riskLevel: 'RISK_LEVEL_MEDIUM', pressureSignals: ['field_paste'], interrupt: false };
  }
  return { riskLevel: 'RISK_LEVEL_LOW', pressureSignals: [], interrupt: false };
}

function assess(request) {
  const signals = request.signals || {};
  const ratio = request.amountVsBaseline;
  if (request.isNewPayee) {
    const reasons = ['NEW_PAYEE'];
    if (signals.accountPasted) reasons.push('ACCOUNT_PASTED');
    if (typeof ratio === 'number' && ratio > 3) reasons.push('AMOUNT_ABOVE_BASELINE');
    if (reasons.length > 1) {
      return { riskLevel: 'RISK_LEVEL_HIGH', interrupt: true, firstQuestion: NEW_PAYEE_QUESTION, reasonCodes: reasons };
    }
    return { riskLevel: 'RISK_LEVEL_MEDIUM', interrupt: false, reasonCodes: reasons };
  }
  return { riskLevel: 'RISK_LEVEL_LOW', interrupt: false, reasonCodes: [] };
}

function converse(request) {
  const answer = (request.answer || '').normalize('NFC').toLowerCase();
  if (COACHING_SIGNALS.some((signal) => answer.includes(signal))) {
    return { close: { recommendation: 'RECOMMENDATION_CANCEL_SUGGESTED' }, reasonCodes: ['COACHING_SIGNAL'] };
  }
  const answered = (request.history || []).length + 1;
  if (answered >= RELEASE_AFTER_TURNS) {
    return { close: { recommendation: 'RECOMMENDATION_RELEASE_OK' }, reasonCodes: [] };
  }
  return { nextQuestion: QUESTIONS[Math.min(answered, QUESTIONS.length - 1)], reasonCodes: [] };
}

module.exports = { scoreSession, assess, converse, QUESTIONS, CALL_QUESTION, NEW_PAYEE_QUESTION };
