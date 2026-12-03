"""Victim-state signals: what the protected user's own words add, and the limits on them."""
from dataclasses import replace

import grpc
import pytest

from ai.v1 import risk_pb2 as pb, risk_pb2_grpc as pb_grpc
from ai_service import dialogue
from ai_service.config import Settings
from ai_service.fusion import LOW, LineSignals, fuse
from ai_service.server import serve
from ai_service.victim import VictimReader, VictimState


@pytest.fixture(scope="module")
def reader():
    return VictimReader()


@pytest.mark.parametrize("text, code", [
    ("Em sợ quá, giờ phải làm sao anh", "VICTIM_FEAR"),
    ("Em có bị bắt không ạ", "VICTIM_FEAR"),
    ("Em không hiểu, là sao ạ", "VICTIM_CONFUSION"),
    ("Họ bảo em không được nói với ai", "VICTIM_COERCED"),
    ("Em đang nghe máy với bên đó", "VICTIM_COERCED"),
    ("Dạ vâng em chuyển ngay ạ", "VICTIM_COMPLIANCE"),
    ("Mã OTP của em là 482913", "VICTIM_DISCLOSURE"),
    ("Có phải lừa đảo không vậy", "VICTIM_DOUBT"),
])
def test_victim_codes(reader, text, code):
    assert code in reader.read([text]).codes


def test_not_afraid_is_not_fear(reader):
    assert "VICTIM_FEAR" not in reader.read(["Em không sợ đâu"]).codes


def test_empty_input(reader):
    state = reader.read(["", "  "])
    assert not state.codes and state.lines == 0


# ---- fusion: victim signals never raise risk alone

def test_victim_fear_alone_adds_nothing():
    calm = fuse([LineSignals()])
    scared = fuse([LineSignals()], victim=VictimState({"VICTIM_FEAR", "VICTIM_COERCED", "VICTIM_COMPLIANCE"}))
    assert scared.probability == calm.probability and scared.level == LOW
    assert "VICTIM_FEAR" in scared.reasons            # still reported


def test_victim_signals_raise_risk_next_to_scam_evidence():
    scam = [LineSignals(hits={"MONEY_REQUEST": "action", "URGENCY": "pressure"})]
    without = fuse(scam)
    with_victim = fuse(scam, victim=VictimState({"VICTIM_FEAR", "VICTIM_COERCED"}))
    assert with_victim.probability > without.probability
    assert "VULNERABLE_UNDER_PRESSURE" in with_victim.reasons


def test_victim_evidence_is_capped():
    scam = [LineSignals(hits={"MONEY_REQUEST": "action"})]
    many = fuse(scam, victim=VictimState(set(dialogue.VICTIM_CANCEL | dialogue.VICTIM_VULNERABLE | {"VICTIM_DOUBT"})))
    assert many.contributions["victim_evidence"] == 3.0


# ---- Converse with victim state

def test_coerced_answer_cancels(engine, reader):
    out = dialogue.converse(engine, [], [], "Anh ấy dặn em đừng nói với ai", reader)
    assert out.recommendation == "CANCEL_SUGGESTED" and "VICTIM_COERCED" in out.reason_codes


def test_frightened_user_is_not_released(engine, reader):
    history = ["Là em trai tôi"]
    questions = [dialogue.NEXT_QUESTIONS[0]]
    before = dialogue.converse(engine, history, questions, "Tôi tự quyết định, trả tiền nhà")
    after = dialogue.converse(engine, history, questions, "Tôi tự quyết định, trả tiền nhà nhưng tôi sợ quá", reader)
    assert before.recommendation == "RELEASE_OK"
    assert after.recommendation != "RELEASE_OK"
    assert after.next_question == dialogue.PRESSURE_QUESTION and "VICTIM_VULNERABLE" in after.reason_codes


def test_frightened_user_ends_unsure_not_released(engine, reader):
    questions = list(dialogue.NEXT_QUESTIONS)
    out = dialogue.converse(engine, ["Là em trai tôi", "Trả tiền nhà"], questions, "Không có ai, nhưng em lo quá", reader)
    assert out.recommendation == "UNSURE"


def test_calm_genuine_user_still_released(engine, reader):
    out = dialogue.converse(engine, ["Là em trai tôi"], [dialogue.NEXT_QUESTIONS[0]], "Tôi tự quyết định, trả tiền nhà", reader)
    assert out.recommendation == "RELEASE_OK"


def test_converse_with_victims_still_returns_exactly_one_outcome(engine, reader):
    for answer in ["hi", "em sợ quá", "họ bảo chuyển gấp", "mẹ tôi", "dạ em chuyển ngay"]:
        out = dialogue.converse(engine, [], [], answer, reader)
        assert (out.next_question is None) != (out.recommendation is None)


# ---- self lines are off by default over gRPC

async def _analyze(use_self_lines, rules_only):
    settings = replace(Settings.from_env(), host="127.0.0.1", port=0, use_self_lines=use_self_lines)
    rules_only.settings = settings
    server, port = await serve(settings, rules_only)
    channel = grpc.aio.insecure_channel(f"127.0.0.1:{port}")
    try:
        lines = [
            pb.ChatLine(role=pb.CHAT_ROLE_OTHER, text="Anh chuyển giúp em 5 triệu gấp nhé", at_ms=0),
            pb.ChatLine(role=pb.CHAT_ROLE_SELF, text="Em sợ quá, họ bảo em không được nói với ai", at_ms=1000),
        ]
        return await pb_grpc.RiskServiceStub(channel).AnalyzeConversation(
            pb.AnalyzeConversationRequest(conversation_ref="c", lines=lines), timeout=3)
    finally:
        await channel.close()
        await server.stop(0)


async def test_self_lines_ignored_by_default(rules_only):
    reply = await _analyze(False, rules_only)
    assert not any(code.startswith("VICTIM_") for code in reply.reason_codes)


async def test_self_lines_used_when_enabled(rules_only):
    try:
        reply = await _analyze(True, rules_only)
    finally:
        rules_only.settings = Settings.from_env()
    assert "VICTIM_COERCED" in reply.reason_codes
