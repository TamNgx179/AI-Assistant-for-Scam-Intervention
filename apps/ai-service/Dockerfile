# Build from the repository root (the proto lives outside this folder):
#   python apps/ai-service/scripts/update_blocklist.py     # creates models/blocklist.npy
#   python apps/ai-service/training/train_fast.py          # creates models/fast.joblib
#   models/tactics/ from training/tactics/train_tactics.py + export_tactics.py (GPU env)
#   docker build -f apps/ai-service/Dockerfile -t ai-service .
FROM python:3.12-slim

WORKDIR /app
COPY apps/ai-service/requirements.txt ./requirements.txt
RUN pip install --no-cache-dir -r requirements.txt grpcio-tools

COPY proto /proto
COPY apps/ai-service/ai_service ./ai_service
COPY apps/ai-service/scripts ./scripts
# Only the runtime files: models/tactics/hf (the 390 MB training checkpoint) stays out of the image.
COPY apps/ai-service/models/fast.joblib apps/ai-service/models/blocklist.npy ./models/
COPY apps/ai-service/models/tactics/model.int8.onnx apps/ai-service/models/tactics/tokenizer.json apps/ai-service/models/tactics/thresholds.json ./models/tactics/
# Generated code is not committed; the proto path is relative to the repo layout, so point at /proto.
RUN python -c "from grpc_tools import protoc; import pathlib; out=pathlib.Path('gen'); out.mkdir(exist_ok=True); \
    raise SystemExit(protoc.main(['protoc','-I/proto','--python_out=gen','--grpc_python_out=gen','/proto/ai/v1/risk.proto']))" \
 && touch gen/ai/__init__.py gen/ai/v1/__init__.py \
 && pip uninstall -y grpcio-tools

ENV AI_SERVICE_HOST=0.0.0.0 AI_SERVICE_PORT=50051 AI_MODEL_DIR=/app/models
EXPOSE 50051
HEALTHCHECK --interval=15s --timeout=3s --start-period=20s CMD python -c "import grpc,sys; from grpc_health.v1 import health_pb2, health_pb2_grpc; c=grpc.insecure_channel('127.0.0.1:50051'); r=health_pb2_grpc.HealthStub(c).Check(health_pb2.HealthCheckRequest(), timeout=2); sys.exit(0 if r.status==1 else 1)"
USER nobody
CMD ["python", "-m", "ai_service.server"]
