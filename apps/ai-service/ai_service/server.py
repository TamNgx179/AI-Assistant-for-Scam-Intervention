"""gRPC server for ai.v1.RiskService. Run: python -m ai_service.server"""
from __future__ import annotations

import asyncio
import logging
import signal
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import grpc
from grpc_health.v1 import health, health_pb2, health_pb2_grpc

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "gen"))
from ai.v1 import risk_pb2 as pb, risk_pb2_grpc as pb_grpc  # noqa: E402

from . import dialogue  # noqa: E402
from .config import Settings  # noqa: E402
from .detector import Detector, Verdict  # noqa: E402

log = logging.getLogger("ai_service")
SERVICE_NAME = "ai.v1.RiskService"
LEVELS = {"LOW": pb.RISK_LEVEL_LOW, "MEDIUM": pb.RISK_LEVEL_MEDIUM, "HIGH": pb.RISK_LEVEL_HIGH}
RECOMMENDATIONS = {
    "RELEASE_OK": pb.RECOMMENDATION_RELEASE_OK,
    "CANCEL_SUGGESTED": pb.RECOMMENDATION_CANCEL_SUGGESTED,
    "UNSURE": pb.RECOMMENDATION_UNSURE,
}


def _optional(message, field: str):
    return getattr(message, field) if message.HasField(field) else None


class RiskServicer(pb_grpc.RiskServiceServicer):
    """Every RPC is a pure function of its request, so retrying (session_id, seq) or
    (transfer_id, turn_seq) is safe. Nothing from a request is stored or logged."""

    def __init__(self, detector: Detector, pool: ThreadPoolExecutor) -> None:
        self._detector = detector
        self._pool = pool

    async def _run(self, name: str, fn, *args):
        start = time.perf_counter()
        result = await asyncio.get_running_loop().run_in_executor(self._pool, fn, *args)
        log.debug("rpc=%s ms=%.1f", name, (time.perf_counter() - start) * 1000)   # never the request content
        return result

    async def ScoreSession(self, request, context):
        ctx = request.user_context
        verdict: Verdict = await self._run(
            "ScoreSession", self._detector.score_session,
            list(request.events), _optional(ctx, "is_new_payee"), _optional(ctx, "amount_vs_baseline"),
        )
        response = pb.ScoreSessionResponse(
            risk_level=LEVELS[verdict.level], pressure_signals=verdict.signals, interrupt=verdict.interrupt,
        )
        if verdict.interrupt:
            response.first_question = verdict.question
        return response

    async def Assess(self, request, context):
        s = request.signals
        verdict: Verdict = await self._run(
            "Assess", lambda: self._detector.assess(
                note=request.note, is_new_payee=request.is_new_payee,
                amount_vs_baseline=_optional(request, "amount_vs_baseline"),
                time_to_confirm_ms=s.time_to_confirm_ms, account_pasted=s.account_pasted,
                background_count=s.background_count, confirm_tap_count=s.confirm_tap_count,
            ),
        )
        response = pb.AssessResponse(
            risk_level=LEVELS[verdict.level], interrupt=verdict.interrupt, reason_codes=verdict.reasons,
        )
        if verdict.interrupt:
            response.first_question = verdict.question
        return response

    async def Converse(self, request, context):
        engine = self._detector.engine
        outcome = await self._run(
            "Converse", dialogue.converse, engine,
            [t.answer for t in request.history], [t.question for t in request.history], request.answer,
            self._detector.victims,
        )
        response = pb.ConverseResponse(reason_codes=outcome.reason_codes)
        if outcome.next_question:
            response.next_question = outcome.next_question
        else:
            response.close.recommendation = RECOMMENDATIONS[outcome.recommendation]
        return response

    async def AnalyzeConversation(self, request, context):
        others = [(line.text, line.at_ms) for line in request.lines if line.role == pb.CHAT_ROLE_OTHER]
        selves = ([line.text for line in request.lines if line.role == pb.CHAT_ROLE_SELF]
                  if self._detector.settings.use_self_lines else None)
        verdict: Verdict = await self._run("AnalyzeConversation", self._detector.analyze_conversation, others, selves)
        return pb.AnalyzeConversationResponse(risk_level=LEVELS[verdict.level], reason_codes=verdict.reasons)

    async def AssistantChat(self, request, context):
        reply = await self._run("AssistantChat", dialogue.assistant_chat, self._detector.engine, request.message)
        return pb.AssistantChatResponse(answer=reply.answer, suggestions=reply.suggestions)


async def serve(settings: Settings, detector: Detector | None = None) -> tuple[grpc.aio.Server, int]:
    detector = detector or Detector.build(settings)
    pool = ThreadPoolExecutor(max_workers=settings.max_workers, thread_name_prefix="rpc")
    # Beyond max_queue pending calls the server answers RESOURCE_EXHAUSTED at once; the platform
    # treats any error as "hold", so a fast refusal beats a late answer.
    server = grpc.aio.server(maximum_concurrent_rpcs=settings.max_queue)
    pb_grpc.add_RiskServiceServicer_to_server(RiskServicer(detector, pool), server)
    health_servicer = health.aio.HealthServicer()
    health_pb2_grpc.add_HealthServicer_to_server(health_servicer, server)
    await health_servicer.set("", health_pb2.HealthCheckResponse.SERVING)
    await health_servicer.set(SERVICE_NAME, health_pb2.HealthCheckResponse.SERVING)
    port = server.add_insecure_port(f"{settings.host}:{settings.port}")
    await server.start()
    return server, port


async def _main() -> None:
    settings = Settings.from_env()
    logging.basicConfig(level=settings.log_level, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    server, port = await serve(settings)
    # The contract test waits for this line, like the stub's.
    print(f"ai-service listening on {settings.host}:{port}", flush=True)
    stop = asyncio.Event()
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            loop.add_signal_handler(sig, stop.set)
        except NotImplementedError:   # Windows
            signal.signal(sig, lambda *_: loop.call_soon_threadsafe(stop.set))
    await stop.wait()
    await server.stop(grace=5)


if __name__ == "__main__":
    asyncio.run(_main())
