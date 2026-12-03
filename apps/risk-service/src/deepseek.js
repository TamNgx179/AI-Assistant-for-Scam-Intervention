'use strict';

// DeepSeek client of the precheck assistant (P29, docs/spec.md rule 79). Built-in fetch only.
// One attempt has 8 s; a timeout, a network error or a 5xx is retried once; the whole answer has
// 11 s (the platform waits 12 s). Anything else ends in a written fallback, so the user always gets
// an answer. Logs carry token counts and latency, never the text or the key.

const text = require('./text');

const ENDPOINT = 'https://api.deepseek.com/chat/completions';
const DEFAULT_MODEL = 'deepseek-flash';
const ATTEMPT_MS = 8000;
const TOTAL_MS = 11000;
const MIN_ATTEMPT_MS = 500;
const SIMILAR = 0.6;
const PER_HOUR = 20;
const HOUR_MS = 60 * 60 * 1000;
const HISTORY = 10;
const BRIDGE_MS = 5000;
const BRIDGE_WORDS = 25;
const LABEL_WORDS = { YES: 'Có', NO: 'Không', UNSURE: 'Tôi không chắc' };
const RULES = [
  'Không bao giờ hỏi hay yêu cầu mã OTP, mã PIN, mật khẩu hay số tài khoản.',
  'Không bao giờ khẳng định giao dịch an toàn hay là lừa đảo, và không dùng từ "chắc chắn".',
  'Không đưa đường dẫn, số điện thoại hay lời khuyên tài chính. Không markdown.',
].join(' ');
const BRIDGE_PROMPT = 'Bạn là trợ lý an toàn của ứng dụng chuyển tiền Secure Shark, đang hỏi người dùng vài câu kiểm tra trước khi '
  + 'họ chuyển tiền. Xưng "mình", gọi người dùng là "bạn". Viết đúng 1 câu ngắn (tối đa 25 từ), bình tĩnh, đồng cảm, ghi nhận câu trả lời vừa rồi. Không đặt câu hỏi, '
  + 'câu hỏi tiếp theo do hệ thống hỏi. Không lặp lại ý đã nói. ' + RULES;
const CLASSIFY_PROMPT = 'Bạn phân loại câu trả lời của người dùng cho một câu hỏi Có/Không trong lúc kiểm tra chống lừa đảo. '
  + 'Trả về JSON đúng dạng {"label": "yes" | "no" | "unsure", "reply": "..."}. label: "yes" nếu câu trả lời mang nghĩa Có, '
  + '"no" nếu mang nghĩa Không, "unsure" nếu không rõ. reply: 1 câu ngắn (tối đa 25 từ), xưng "mình", gọi người dùng là "bạn", đồng cảm, không đặt câu hỏi. ' + RULES;

// Reason codes of the platform's risk score in plain words (codes only reach this service).
const REASONS = {
  CALL_ACTIVE: 'người dùng đang có cuộc gọi điện thoại',
  NEW_RECIPIENT: 'người nhận là người mới, chưa từng chuyển tiền',
  SENSITIVE_IN_CALL: 'người dùng vừa mở số dư hoặc mã QR trong lúc gọi',
  SCREEN_SHARED: 'màn hình vừa được chia sẻ trong phiên này',
  DRAINS_BALANCE: 'số tiền gần bằng toàn bộ số dư',
  LARGE_SHARE: 'số tiền chiếm phần lớn số dư',
  RAPID_NEW_PAYEES: 'vừa chuyển cho nhiều người mới trong thời gian ngắn',
  APP_SWITCHING: 'chuyển qua lại giữa các ứng dụng nhiều lần',
  AMOUNT_EDITS: 'sửa số tiền nhiều lần',
  HESITATION: 'do dự lâu ở màn xác nhận',
  ACCOUNT_PASTED: 'số tài khoản được dán từ nơi khác',
};

function systemPrompt(codes) {
  const reasons = (codes || []).map((code) => REASONS[code]).filter(Boolean);
  return [
    reasons.length
      ? 'Bạn là trợ lý an toàn của ứng dụng chuyển tiền Secure Shark. Người dùng đang dừng lại trước khi xác nhận một lệnh chuyển tiền'
        + ` vì hệ thống thấy: ${reasons.join('; ')}.`
      : 'Bạn là trợ lý an toàn của ứng dụng chuyển tiền Secure Shark. Người dùng hỏi về an toàn khi chuyển tiền và các kiểu lừa đảo.',
    'Quy tắc:',
    '- Trả lời bằng tiếng Việt, tối đa 3 câu và dưới 70 từ, giọng bình tĩnh, tôn trọng, không phán xét.',
    '- Không lặp lại ý đã nói ở các câu trả lời trước; nếu đã nói rồi thì nêu một bước kiểm tra khác.',
    '- Nếu người dùng đang trong một cuộc gọi lạ hoặc bị người khác hướng dẫn, khuyên họ cúp máy và tự gọi lại số chính thức mà họ tự tra.',
    '- Không bao giờ hỏi hay yêu cầu mã OTP, mã PIN, mật khẩu hay số tài khoản.',
    '- Không bao giờ khẳng định giao dịch an toàn hay là lừa đảo, và không dùng từ "chắc chắn"; người dùng tự quyết định chuyển hay huỷ.',
    '- Không đưa đường dẫn, số điện thoại, tên ngân hàng cụ thể hay lời khuyên đầu tư, tài chính.',
    '- Chỉ viết văn bản thường, không markdown, không gạch đầu dòng.',
  ].join('\n');
}

function createDeepSeek(options = {}) {
  const apiKey = options.apiKey ?? '';
  const model = options.model || DEFAULT_MODEL;
  const fetchImpl = options.fetch || ((...args) => globalThis.fetch(...args));
  const fallbacks = options.fallbacks || [];
  const log = options.log || ((line) => console.log(line));
  const now = options.now || Date.now;
  const attemptMs = options.attemptMs ?? ATTEMPT_MS;
  const totalMs = options.totalMs ?? TOTAL_MS;
  const perHour = options.perHour ?? PER_HOUR;
  const usage = new Map();

  function fallback(earlier, avoid = []) {
    const used = [...earlier, ...avoid];
    const fresh = fallbacks.find((candidate) => !used.includes(candidate) && text.maxSimilarity(candidate, used) < SIMILAR);
    return { text: fresh || fallbacks[earlier.length % Math.max(fallbacks.length, 1)] || '', source: 'FALLBACK' };
  }

  function allowed(userRef) {
    const t = now();
    const recent = (usage.get(userRef) || []).filter((at) => t - at < HOUR_MS);
    if (recent.length >= perHour) {
      usage.set(userRef, recent);
      return false;
    }
    recent.push(t);
    usage.set(userRef, recent);
    return true;
  }

  /**
   * One call with at most one retry; resolves with the raw content or null. Never throws.
   * {@code shape}: temperature, maxTokens, attempts (1 or 2) and json (DeepSeek JSON output).
   */
  async function complete(messages, deadline, shape = {}) {
    const attempts = shape.attempts ?? 2;
    for (let attempt = 1; attempt <= attempts; attempt += 1) {
      const budget = Math.min(attemptMs, deadline - now());
      if (budget < MIN_ATTEMPT_MS) return null;
      const started = now();
      let status = 0;
      try {
        const response = await fetchImpl(ENDPOINT, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${apiKey}` },
          body: JSON.stringify({
            model,
            messages,
            thinking: { type: 'disabled' },
            temperature: shape.temperature ?? 0.3,
            max_tokens: shape.maxTokens ?? 220,
            stream: false,
            ...(shape.json ? { response_format: { type: 'json_object' } } : {}),
          }),
          signal: AbortSignal.timeout(budget),
        });
        status = response.status;
        if (response.ok) {
          const body = await response.json();
          const content = body?.choices?.[0]?.message?.content;
          log(`deepseek_call status=${status} attempt=${attempt} latency_ms=${now() - started}`
            + ` tokens_in=${body?.usage?.prompt_tokens ?? 0} tokens_out=${body?.usage?.completion_tokens ?? 0}`);
          return typeof content === 'string' && content.trim() ? content : null;
        }
        log(`deepseek_call status=${status} attempt=${attempt} latency_ms=${now() - started}`);
        if (status < 500) return null;
      } catch (error) {
        log(`deepseek_call status=${error?.name === 'TimeoutError' ? 'timeout' : 'network'} attempt=${attempt}`
          + ` latency_ms=${now() - started}`);
      }
    }
    return null;
  }

  /**
   * An answer to a typed question: {text, source: 'LLM' | 'FALLBACK'}. {@code history} are masked
   * turns {role, text}, oldest first; {@code codes} the precheck's reason codes.
   */
  async function answer({ message, history = [], codes = [], userRef = '' }) {
    const earlier = history.filter((turn) => turn.role === 'ASSISTANT_ROLE_ASSISTANT').map((turn) => turn.text);
    if (!apiKey) return fallback(earlier);
    if (!allowed(userRef)) {
      log('deepseek_skipped reason=hourly_limit');
      return fallback(earlier);
    }
    const deadline = now() + totalMs;
    const messages = [
      { role: 'system', content: systemPrompt(codes) },
      ...history.slice(-HISTORY).map((turn) => ({
        role: turn.role === 'ASSISTANT_ROLE_USER' ? 'user' : 'assistant',
        content: turn.text,
      })),
      { role: 'user', content: message },
    ];
    let reply = await complete(messages, deadline);
    for (let round = 0; round < 2 && reply !== null; round += 1) {
      const reason = text.blocked(reply);
      if (reason) {
        log(`deepseek_blocked reason=${reason}`);
        return fallback(earlier);
      }
      const cleaned = text.limit(text.stripMarkdown(reply));
      if (text.maxSimilarity(cleaned, earlier) < SIMILAR) return { text: cleaned, source: 'LLM' };
      if (round === 1) break;
      log('deepseek_repeat reask=1');
      reply = await complete([...messages, { role: 'assistant', content: reply },
        { role: 'user', content: 'Câu trả lời này trùng ý với câu trước. Hãy nêu một ý khác, ngắn gọn.' }], deadline);
    }
    return fallback(earlier, reply === null ? [] : [text.limit(text.stripMarkdown(reply))]);
  }

  /** One short bridge sentence (≤ 25 words) or '' when blocked, repeated, too long or failed. */
  function cleanBridge(raw, earlier) {
    if (!raw || text.blocked(raw)) return '';
    const first = text.sentences(text.stripMarkdown(raw))[0] || '';
    if (!first || text.words(first).length > BRIDGE_WORDS || /\?\s*$/.test(first)) return '';
    return text.maxSimilarity(first, earlier) >= SIMILAR ? '' : first;
  }

  /**
   * The check before the PIN (P29 addendum): a bridge after a button answer. Never a question (the
   * next question comes from the fixed bank). '' when there is no key or the call fails.
   */
  async function bridge({ question = '', answer: given = '', earlier = [], userRef = '' }) {
    if (!apiKey || !allowed(userRef)) return '';
    const raw = await complete([
      { role: 'system', content: `${BRIDGE_PROMPT}` },
      { role: 'user', content: `Câu hỏi: ${question}\nNgười dùng trả lời: ${LABEL_WORDS[given] || given}` },
    ], now() + BRIDGE_MS, { attempts: 1, maxTokens: 80 });
    return cleanBridge(raw, earlier);
  }

  /**
   * A typed answer to a check question: {label: 'YES' | 'NO' | 'UNSURE' | '', reply}. JSON output at
   * temperature 0; anything unclear or failed is UNSURE ('' when {@code needLabel} is false and the call failed).
   */
  async function classify({ question = '', answer: given = '', earlier = [], userRef = '', needLabel = true }) {
    const unsure = { label: needLabel ? 'UNSURE' : '', reply: '' };
    if (!apiKey || !allowed(userRef)) return unsure;
    const raw = await complete([
      { role: 'system', content: CLASSIFY_PROMPT },
      { role: 'user', content: `Câu hỏi: ${question}\nCâu trả lời của người dùng: ${given}` },
    ], now() + totalMs, { temperature: 0, maxTokens: 120, json: true });
    if (!raw) return unsure;
    try {
      const parsed = JSON.parse(raw);
      const label = String(parsed.label || '').toUpperCase();
      return { label: ['YES', 'NO', 'UNSURE'].includes(label) ? label : 'UNSURE', reply: cleanBridge(String(parsed.reply || ''), earlier) };
    } catch {
      log('deepseek_classify invalid_json');
      return unsure;
    }
  }

  return { answer, bridge, classify, enabled: Boolean(apiKey), model };
}

module.exports = { createDeepSeek, systemPrompt, REASONS, ENDPOINT, DEFAULT_MODEL };
