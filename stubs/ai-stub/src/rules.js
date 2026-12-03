'use strict';

// Fixed, deterministic rules so the platform can be developed and demoed before the real
// ai-service exists. This is NOT a scam detector: the AI team owns the real model.

const QUESTIONS = [
  'Bạn có quen người nhận này ngoài đời không?',
  'Có ai đang yêu cầu bạn chuyển khoản gấp không?',
];
const CALL_QUESTION = 'Có ai đang gọi điện và hướng dẫn bạn chuyển khoản không?';
const NEW_PAYEE_QUESTION = 'Đây là người nhận mới. Bạn đã xác minh số tài khoản này chưa?';
// P21: follow-up when the platform says the hold came from the behaviour session (usually a call).
const CALL_FOLLOW_UP = 'Người đang nói chuyện với bạn có bảo bạn giữ máy, giữ bí mật hoặc đọc mã OTP không?';

// Answers that suggest the user is being coached by someone else.
const COACHING_SIGNALS = ['otp', 'công an', 'bảo mật', 'nhận thưởng', 'đang trên điện thoại'];
const RELEASE_AFTER_TURNS = 2;
// P28a: the screen is shared or recorded (strong signal, interrupt right away).
const SCREEN_QUESTION = 'Có ai đang yêu cầu bạn chia sẻ màn hình hoặc đọc mã OTP không?';

function scoreSession(request) {
  const types = new Set((request.events || []).map((event) => event.type));
  if (types.has('screen_captured_on')) {
    const signals = ['screen_captured_on', 'call_active', 'sensitive_screen_in_call'].filter((type) => types.has(type));
    return { riskLevel: 'RISK_LEVEL_HIGH', pressureSignals: signals, interrupt: true, firstQuestion: SCREEN_QUESTION };
  }
  if (types.has('call_active') && types.has('sensitive_screen_in_call')) {
    return { riskLevel: 'RISK_LEVEL_HIGH', pressureSignals: ['call_active', 'sensitive_screen_in_call'], interrupt: true, firstQuestion: CALL_QUESTION };
  }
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
  if (request.holdReason === 'SESSION_RISK') return { nextQuestion: CALL_FOLLOW_UP, reasonCodes: ['CALL_CONTEXT'] };
  return { nextQuestion: QUESTIONS[Math.min(answered, QUESTIONS.length - 1)], reasonCodes: [] };
}

// Phrases that, coming from the other member, make the stub call a chat risky (P18 demo only).
const CHAT_HIGH_SIGNALS = ['mã otp', 'otp', 'chuyển gấp', 'công an', 'tài khoản an toàn', 'trúng thưởng', 'phí nhận thưởng'];
const CHAT_MEDIUM_SIGNALS = ['chuyển khoản', 'vay', 'đầu tư', 'link'];

function analyzeConversation(request) {
  const others = (request.lines || [])
    .filter((line) => line.role === 'CHAT_ROLE_OTHER')
    .map((line) => (line.text || '').normalize('NFC').toLowerCase());
  const high = CHAT_HIGH_SIGNALS.filter((signal) => others.some((text) => text.includes(signal)));
  if (high.length > 0) return { riskLevel: 'RISK_LEVEL_HIGH', reasonCodes: ['PRESSURE_PHRASE'] };
  if (CHAT_MEDIUM_SIGNALS.some((signal) => others.some((text) => text.includes(signal)))) {
    return { riskLevel: 'RISK_LEVEL_MEDIUM', reasonCodes: ['MONEY_TOPIC'] };
  }
  return { riskLevel: 'RISK_LEVEL_LOW', reasonCodes: [] };
}

// P19 demo answers of the safety assistant, picked by keywords in the (masked) question. Real
// answers, guardrails and wording are the AI team's; these only exercise the contract and the app.
const ASSISTANT_TOPICS = [
  {
    words: ['lỡ chuyển', 'đã chuyển', 'bị lừa', 'mất tiền'],
    answer: 'Nếu nghi đã chuyển tiền cho kẻ gian: gọi ngay tổng đài chính thức của ngân hàng hoặc ví, lưu lại tin nhắn và số tài khoản người nhận, rồi báo công an. Đừng chuyển thêm cho ai hứa "lấy lại giúp".',
    suggestions: ['Cần lưu lại những gì?', 'Báo công an ở đâu?'],
  },
  {
    words: ['otp', 'mật khẩu', 'mã pin', 'mã xác thực'],
    answer: 'Không ai được phép hỏi mã OTP, mật khẩu hay mã PIN của bạn, kể cả nhân viên ngân hàng. Nếu đã lỡ đưa, hãy đổi mật khẩu và gọi tổng đài chính thức ngay.',
    suggestions: ['Lỡ đưa OTP rồi thì sao?', 'Các kiểu lừa đảo phổ biến'],
  },
  {
    words: ['công an', 'ngân hàng', 'giả danh', 'viện kiểm sát', 'tòa án'],
    answer: 'Cơ quan nhà nước không làm việc qua điện thoại hay yêu cầu chuyển tiền để "xác minh". Hãy cúp máy và tự gọi lại số tổng đài chính thức.',
    suggestions: ['Làm sao biết số tổng đài thật?', 'Bị đòi mã OTP thì làm gì?'],
  },
  {
    words: ['việc nhẹ', 'lương cao', 'nhiệm vụ', 'cộng tác viên', 'chốt đơn'],
    answer: 'Việc làm thật không bắt bạn nạp tiền trước. Lời mời làm nhiệm vụ rồi nạp tiền để nhận hoa hồng là dấu hiệu cần dừng lại.',
    suggestions: ['Đã nạp tiền rồi thì sao?'],
  },
  {
    words: ['đầu tư', 'tiền ảo', 'crypto', 'lãi suất cao'],
    answer: 'Không có khoản đầu tư hợp pháp nào cam kết lãi cao mà không rủi ro. Hãy kiểm tra công ty có được cấp phép không trước khi nạp tiền.',
    suggestions: ['Kiểm tra giấy phép ở đâu?'],
  },
  {
    words: ['vay', 'giải ngân'],
    answer: 'Đơn vị cho vay hợp pháp không thu phí trước khi giải ngân. Đừng gửi ảnh giấy tờ hay danh bạ cho ứng dụng lạ.',
    suggestions: ['Vay ở đâu an toàn?'],
  },
  {
    words: ['[link', 'link', 'đường dẫn'],
    answer: 'Đừng bấm đường dẫn lạ trong tin nhắn. Tự gõ địa chỉ chính thức và chỉ cài ứng dụng từ cửa hàng chính thức.',
    suggestions: ['Lỡ bấm rồi thì sao?'],
  },
];

const ASSISTANT_GENERAL = {
  answer: 'Mình là trợ lý an toàn của Secure Shark. Hãy kể tình huống bạn gặp hoặc dán tin nhắn đáng ngờ, mình sẽ gợi ý cách kiểm tra. Dấu hiệu thường gặp: bị hối thúc, bị doạ, được hứa lợi lớn, bị yêu cầu giữ bí mật.',
  suggestions: ['Các kiểu lừa đảo phổ biến', 'Bị đòi mã OTP thì làm gì?', 'Lỡ chuyển tiền cho kẻ gian thì làm gì?'],
};

function assistantChat(request) {
  const text = (request.message || '').normalize('NFC').toLowerCase();
  const topic = ASSISTANT_TOPICS.find((t) => t.words.some((word) => text.includes(word))) || ASSISTANT_GENERAL;
  return { answer: topic.answer, suggestions: topic.suggestions };
}

module.exports = {
  scoreSession, assess, converse, analyzeConversation, assistantChat, QUESTIONS, CALL_QUESTION, NEW_PAYEE_QUESTION, CALL_FOLLOW_UP, SCREEN_QUESTION,
};
