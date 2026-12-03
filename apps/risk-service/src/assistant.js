'use strict';

// AssistantChat of risk-service (P29 and its addendum, docs/spec.md rules 77-79).
// - check_mode (the transfer precheck): the assistant asks fixed check questions (src/check.js).
// - otherwise (the general assistant screen): chips get written answers from presets.vi.json, never the
//   LLM; a chip already asked is not offered again; a typed question goes to DeepSeek; without a key or
//   when DeepSeek fails, the P19 topic answer of rules.js answers instead.

const presets = require('./presets.vi.json');
const rules = require('./rules');
const { createCheck } = require('./check');

const MAX_SUGGESTIONS = 3;

function normalize(value) {
  return (value || '').normalize('NFC').trim().toLowerCase().replace(/\s+/g, ' ');
}

/** Chips for these reasons first, then the general ones, without those already asked. */
function chipsFor(codes, asked, table = presets, limit = MAX_SUGGESTIONS) {
  const used = new Set(asked.map(normalize));
  const open = table.chips.filter((chip) => !used.has(normalize(chip.question)));
  const matching = open.filter((chip) => chip.for.some((reason) => codes.includes(reason)));
  const general = open.filter((chip) => chip.for.includes('default') && !matching.includes(chip));
  const rest = open.filter((chip) => !matching.includes(chip) && !general.includes(chip));
  return [...matching, ...general, ...rest].slice(0, limit).map((chip) => chip.question);
}

function createAssistant({ llm, table = presets }) {
  const check = createCheck({ llm });
  return async function assistantChat(request) {
    if (request.checkMode) return check(request);
    const codes = request.contextCodes || [];
    const history = request.history || [];
    const asked = history.filter((turn) => turn.role === 'ASSISTANT_ROLE_USER').map((turn) => turn.text);
    const message = normalize(request.message);
    const chip = table.chips.find((c) => normalize(c.question) === message);
    if (chip) {
      return { answer: chip.answer, suggestions: chipsFor(codes, [...asked, chip.question], table), source: 'PRESET' };
    }
    const reply = llm.enabled ? await llm.answer({ message: request.message, history, codes, userRef: request.userRef }) : null;
    if (reply && reply.source === 'LLM') {
      return { answer: reply.text, suggestions: chipsFor(codes, asked, table), source: 'LLM' };
    }
    const topic = rules.assistantChat(request);
    return { answer: topic.answer, suggestions: chipsFor(codes, asked, table), source: 'FALLBACK' };
  };
}

module.exports = { createAssistant, chipsFor, presets };
