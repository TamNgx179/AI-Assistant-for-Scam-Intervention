'use strict';

// The check before the PIN (P29 addendum, docs/spec.md rules 77-79): the ASSISTANT asks. Questions
// come only from the fixed bank (check-questions.vi.json), one at a time, at most `max`, never twice,
// picked for the precheck's reason codes (heaviest first). DeepSeek only writes the short bridge
// between questions and classifies a typed answer; when it fails the bridge is dropped and a typed
// answer counts as UNSURE, so the check always goes on. The verdict is the platform's, from the
// red-flag answer of each question.

const bank = require('./check-questions.vi.json');
const text = require('./text');

/** Said after the last answer (the app then shows the verdict card). */
const CLOSING = 'Cảm ơn bạn đã trả lời.';
const CALL_CODES = new Set(['CALL_ACTIVE', 'CALL_NEW_RECIPIENT', 'SENSITIVE_IN_CALL']);
const LABELS = new Set(['YES', 'NO', 'UNSURE']);
const YES_WORDS = new Set(['có', 'co', 'ừ', 'ừm', 'ờ', 'uh', 'um', 'vâng', 'đúng', 'phải', 'rồi', 'yes', 'yep', 'ok']);
const NO_WORDS = new Set(['không', 'ko', 'k', 'hông', 'hok', 'chưa', 'chẳng', 'no', 'nope']);
const POLITE = new Set(['dạ', 'da', 'vâng', 'ạ']);
const UNSURE_PHRASES = ['không chắc', 'ko chắc', 'không biết', 'ko biết', 'không rõ', 'không nhớ', 'hình như', 'có lẽ',
  'chắc vậy', 'chắc là', 'phân vân', 'không hiểu', 'tôi không chắc'];

/**
 * The questions for these codes, heaviest signal first: every question of the first code, then of the
 * next, then the call group (in a call), then general ones; at most `max`.
 */
function plan(codes, table = bank) {
  const inCall = codes.some((code) => CALL_CODES.has(code));
  const usable = table.questions.filter((q) => !q.inCall || inCall);
  const picked = [];
  const add = (q) => {
    if (q && !picked.includes(q)) picked.push(q);
  };
  for (const code of codes) usable.filter((q) => q.for.includes(code)).forEach(add);
  for (const q of usable.filter((item) => item.inCall)) add(q);
  add(usable.find((q) => q.id === 'FALLBACK'));
  add(usable.find((q) => q.id === 'CALL_SECRET'));
  add(usable.find((q) => q.id === 'RECIPIENT_CALLBACK'));
  return picked.slice(0, table.max);
}

/** The next question not asked yet, or null when `max` were asked. */
function next(codes, asked, table = bank) {
  if (asked.length >= table.max) return null;
  return plan(codes, table).find((q) => !asked.includes(q.id)) ?? null;
}

/** "Mình thấy bạn đang trong cuộc gọi và chuyển cho người lần đầu nhận. Mình hỏi nhanh 3 câu …" */
function opening(codes, table = bank) {
  const words = [...new Set(codes.map((code) => table.reasonWords[code]).filter(Boolean))].slice(0, 2);
  const why = words.length ? `Mình thấy bạn ${words.join(' và ')}.` : 'Mình thấy giao dịch này có điểm cần kiểm tra.';
  return `${why} Mình hỏi nhanh ${table.max} câu để chắc bạn an toàn nhé.`;
}

/**
 * A typed answer that needs no model: "có", "ừ họ bảo chuyển gấp" → YES; a short "không" / "chưa" → NO;
 * "không chắc", "hình như" → UNSURE. Anything else (for example "không được cúp máy") → null.
 */
function quickLabel(answer) {
  const tokens = text.words(answer);
  if (!tokens.length) return null;
  const joined = tokens.join(' ');
  if (UNSURE_PHRASES.some((phrase) => joined.includes(phrase))) return 'UNSURE';
  const first = POLITE.has(tokens[0]) && tokens.length > 1 ? tokens[1] : tokens[0];
  const hasNo = tokens.some((token) => NO_WORDS.has(token));
  if (YES_WORDS.has(first) && !hasNo) return 'YES';
  if (NO_WORDS.has(first) && tokens.length <= 3) return 'NO';
  return null;
}

function createCheck({ llm, table = bank }) {
  return async function check(request) {
    const codes = request.contextCodes || [];
    const asked = request.askedIds || [];
    const history = request.history || [];
    const earlier = history.filter((turn) => turn.role === 'ASSISTANT_ROLE_ASSISTANT').map((turn) => turn.text);
    const askedQuestion = asked.length ? table.questions.find((q) => q.id === asked[asked.length - 1]) : null;
    if (request.opening || asked.length === 0) {
      const first = next(codes, [], table);
      return reply(opening(codes, table), 'PRESET', first, '');
    }
    const choice = LABELS.has(request.choice) ? request.choice : '';
    let classified = '';
    let bridge = '';
    let source = 'PRESET';
    const following = next(codes, asked, table);
    if (!choice) {
      classified = quickLabel(request.message);
      const judged = await llm.classify({ question: askedQuestion?.text || '', answer: request.message || '', earlier,
        userRef: request.userRef, needLabel: !classified });
      if (!classified) classified = LABELS.has(judged.label) ? judged.label : 'UNSURE';
      if (judged.reply) {
        bridge = judged.reply;
        source = 'LLM';
      }
    } else if (following) {
      const written = await llm.bridge({ question: askedQuestion?.text || '', answer: choice, earlier, userRef: request.userRef });
      if (written) {
        bridge = written;
        source = 'LLM';
      }
    }
    if (!following && !bridge) bridge = CLOSING;
    return reply(bridge, source, following, classified);
  };
}

function reply(answer, source, question, classified) {
  return {
    answer,
    suggestions: [],
    source,
    questionId: question ? question.id : '',
    question: question ? question.text : '',
    questionRedFlag: question ? question.redFlag : '',
    classified,
  };
}

module.exports = { createCheck, plan, next, opening, quickLabel, bank, CLOSING };
