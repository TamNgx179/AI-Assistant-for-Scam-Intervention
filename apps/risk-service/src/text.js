'use strict';

// Text checks of the assistant (P29, docs/spec.md rule 79): overlap between answers, sentence and
// length limits, markdown removal and the phrases an answer must never contain.

const MAX_SENTENCES = 3;
const MAX_CHARS = 400;

function words(text) {
  return (text || '')
    .normalize('NFC')
    .toLowerCase()
    .replace(/[^\p{L}\p{N}\s]/gu, ' ')
    .split(/\s+/)
    .filter(Boolean);
}

/** Word trigrams; a text of fewer than three words is one gram. */
function trigrams(text) {
  const list = words(text);
  if (list.length < 3) return new Set(list.length ? [list.join(' ')] : []);
  const grams = new Set();
  for (let i = 0; i + 2 < list.length; i += 1) grams.add(`${list[i]} ${list[i + 1]} ${list[i + 2]}`);
  return grams;
}

/** Jaccard similarity of the word trigrams of two texts, 0..1. */
function jaccard(a, b) {
  const x = trigrams(a);
  const y = trigrams(b);
  if (x.size === 0 && y.size === 0) return 1;
  let shared = 0;
  for (const gram of x) if (y.has(gram)) shared += 1;
  return shared / (x.size + y.size - shared);
}

/** Highest similarity of {@code text} to any of {@code others} (0 when there are none). */
function maxSimilarity(text, others) {
  return (others || []).reduce((max, other) => Math.max(max, jaccard(text, other)), 0);
}

function sentences(text) {
  return (text.match(/[^.!?…]+[.!?…]*/g) || []).map((s) => s.trim()).filter(Boolean);
}

/** Plain text: no markdown marks, list bullets, headings or line breaks. */
function stripMarkdown(text) {
  return (text || '')
    .replace(/```[\s\S]*?```/g, ' ')
    .replace(/`([^`]*)`/g, '$1')
    .replace(/\*\*|__|~~/g, '')
    .replace(/(^|\s)[*_](\S[^*_]*\S|\S)[*_](?=\s|[.,!?]|$)/g, '$1$2')
    .replace(/^\s{0,3}#{1,6}\s+/gm, '')
    .replace(/^\s*(?:[-*•+]|\d+[.)])\s+/gm, '')
    .replace(/\s*\n+\s*/g, ' ')
    .replace(/\s{2,}/g, ' ')
    .trim();
}

/** At most three sentences and 400 characters, cut on a sentence boundary when possible. */
function limit(text) {
  let kept = sentences(text).slice(0, MAX_SENTENCES);
  while (kept.length > 1 && kept.join(' ').length > MAX_CHARS) kept = kept.slice(0, -1);
  let out = kept.join(' ');
  if (out.length > MAX_CHARS) {
    const cut = out.slice(0, MAX_CHARS - 1);
    out = `${cut.slice(0, Math.max(cut.lastIndexOf(' '), 1)).trim()}…`;
  }
  return out;
}

const SENSITIVE = /(m[ãa]\s*)?(otp|pin|m[ậa]t\s*kh[ẩa]u|password|s[ốo]\s*t[àa]i\s*kho[ảa]n|\bstk\b|s[ốo]\s*th[ẻe]|cvv)/i;
// A request for the secret: addressed to the assistant ("cho mình"), or a giving verb right before it
// ("đọc mã OTP", "cung cấp số tài khoản"). "đổi mật khẩu" (change it) is advice, not a request.
const ASKS = /((cho|v[ớo]i)\s+(m[ìi]nh|t[ôo]i|em|ch[úu]ng\s*t[ôo]i)\b|(g[ửu]i|đ[ọo]c|nh[ậa]p|cung\s*c[ấa]p|chia\s*s[ẻe]|x[áa]c\s*nh[ậa]n|n[óo]i|send|tell|share)\s+(l[ạa]i\s+)?(m[ãa]|s[ốo]|m[ậa]t|otp|pin|your))/i;
const NEGATION = /(đ[ừu]ng|kh[ôo]ng\s+(bao\s*gi[ờo]\s+)?(n[êe]n|đư[ợo]c|cung|đ[ọo]c|g[ửu]i|cho|nh[ậa]p|chia|n[óo]i|b[áa]o|ai)|chớ\s|tuy[ệe]t\s*đ[ốo]i\s*kh[ôo]ng|never|do\s+not|don't)/i;
const CERTAIN = /ch[ắa]c\s*ch[ắa]n/i;
const LINK = /(https?:\/\/|www\.|\b[a-z0-9-]+\.(com|vn|net|org|io|me|xyz)\b)/i;
const PHONE = /\d(?:[\s.-]?\d){5,}/;

/**
 * Why an answer must not be shown, or null when it may: it asks for a secret (a sensitive word with a
 * request verb and no negation in the same sentence), says "chắc chắn", or carries a link or a number.
 */
function blocked(text) {
  if (CERTAIN.test(text)) return 'CERTAINTY';
  if (LINK.test(text)) return 'LINK';
  if (PHONE.test(text)) return 'NUMBER';
  for (const sentence of sentences(text)) {
    if (SENSITIVE.test(sentence) && ASKS.test(sentence) && !NEGATION.test(sentence)) return 'ASKS_SECRET';
  }
  return null;
}

module.exports = { words, trigrams, jaccard, maxSimilarity, sentences, stripMarkdown, limit, blocked, MAX_SENTENCES, MAX_CHARS };
