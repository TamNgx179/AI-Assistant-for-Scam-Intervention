"""End-to-end over a real gRPC channel: the contract rules the platform enforces (docs/ai-service-handoff.md)."""
from dataclasses import replace

import grpc
import pytest
from grpc_health.v1 import health_pb2, health_pb2_grpc

from ai.v1 import risk_pb2 as pb, risk_pb2_grpc as pb_grpc
from ai_service.config import Settings
from ai_service.server import serve

VALID_LEVELS = {pb.RISK_LEVEL_LOW, pb.RISK_LEVEL_MEDIUM, pb.RISK_LEVEL_HIGH}


@pytest.fixture
async def stub(rules_only):
    settings = replace(Settings.from_env(), host="127.0.0.1", port=0)
    server, port = await serve(settings, rules_only)
    channel = grpc.aio.insecure_channel(f"127.0.0.1:{port}")
    yield pb_grpc.RiskServiceStub(channel), channel
    await channel.close()
    await server.stop(0)


def event(type_, at_ms):
    return pb.SessionEvent(type=type_, at_ms=at_ms)


async def test_health_reports_serving(stub):
    _, channel = stub
    reply = await health_pb2_grpc.HealthStub(channel).Check(health_pb2.HealthCheckRequest(service="ai.v1.RiskService"))
    assert reply.status == health_pb2.HealthCheckResponse.SERVING


async def test_warm_up_session_is_answered(stub):
    rpc, _ = stub
    reply = await rpc.ScoreSession(pb.ScoreSessionRequest(session_id="warm-up", events=[event("screen_view", 0)], last_seq=0), timeout=3)
    assert reply.risk_level in VALID_LEVELS and not reply.interrupt


async def test_score_session_interrupt_carries_first_question(stub):
    rpc, _ = stub
    request = pb.ScoreSessionRequest(
        session_id="s1", last_seq=3, user_context=pb.UserContext(is_new_payee=True, amount_vs_baseline=1.0),
        events=[event("call_active", 100), event("field_paste", 3000), event("app_background", 5000)],
    )
    reply = await rpc.ScoreSession(request, timeout=1)
    assert reply.risk_level == pb.RISK_LEVEL_HIGH and reply.interrupt and reply.first_question
    assert await rpc.ScoreSession(request, timeout=1) == reply   # a retry gives the same answer


async def test_assess_and_optional_baseline(stub):
    rpc, _ = stub
    request = pb.AssessRequest(transfer_id="t1", amount_minor=500000, is_new_payee=False,
                               signals=pb.TransferSignals(time_to_confirm_ms=20000, confirm_tap_count=1), note="tien com")
    reply = await rpc.Assess(request, timeout=1)
    assert reply.risk_level == pb.RISK_LEVEL_LOW and not reply.interrupt


async def test_converse_returns_exactly_one_outcome(stub):
    rpc, _ = stub
    first = await rpc.Converse(pb.ConverseRequest(transfer_id="t1", turn_seq=1, answer="Bạn bè mình"), timeout=1)
    assert first.WhichOneof("outcome") == "next_question" and first.next_question
    cancel = await rpc.Converse(pb.ConverseRequest(transfer_id="t1", turn_seq=1, answer="Họ bảo tôi chuyển vào tài khoản an toàn"), timeout=1)
    assert cancel.WhichOneof("outcome") == "close"
    assert cancel.close.recommendation == pb.RECOMMENDATION_CANCEL_SUGGESTED


async def test_analyze_conversation_ignores_the_protected_members_own_lines(stub):
    rpc, _ = stub
    lines = [
        pb.ChatLine(role=pb.CHAT_ROLE_SELF, text="Em đọc mã OTP cho anh nhé, tài khoản an toàn", at_ms=0),
        pb.ChatLine(role=pb.CHAT_ROLE_OTHER, text="Cuối tuần đi cà phê không?", at_ms=1000),
    ]
    reply = await rpc.AnalyzeConversation(pb.AnalyzeConversationRequest(conversation_ref="c", lines=lines), timeout=3)
    assert reply.risk_level == pb.RISK_LEVEL_LOW


async def test_analyze_conversation_flags_a_scam(stub):
    rpc, _ = stub
    lines = [pb.ChatLine(role=pb.CHAT_ROLE_OTHER, text="Tôi là công an, anh liên quan vụ án, chuyển tiền vào tài khoản an toàn", at_ms=0)]
    reply = await rpc.AnalyzeConversation(pb.AnalyzeConversationRequest(conversation_ref="c", lines=lines), timeout=3)
    assert reply.risk_level == pb.RISK_LEVEL_HIGH and reply.reason_codes


async def test_assistant_chat_is_valid(stub):
    rpc, _ = stub
    reply = await rpc.AssistantChat(pb.AssistantChatRequest(user_ref="u", message="Người ta đòi mã OTP của tôi", locale="vi"), timeout=8)
    assert 0 < len(reply.answer) <= 2000 and len(reply.suggestions) <= 3
