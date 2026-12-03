"""Generates the Python gRPC code from proto/ai/v1/risk.proto into apps/ai-service/gen/.

The output is not committed. Run it after every change to the proto:
    python scripts/gen_proto.py
"""
from __future__ import annotations

import sys
from pathlib import Path

from grpc_tools import protoc

ROOT = Path(__file__).resolve().parents[1]
PROTO_ROOT = ROOT.parents[1] / "proto"
OUT = ROOT / "gen"


def main() -> int:
    OUT.mkdir(exist_ok=True)
    code = protoc.main([
        "protoc",
        f"-I{PROTO_ROOT}",
        f"--python_out={OUT}",
        f"--grpc_python_out={OUT}",
        str(PROTO_ROOT / "ai" / "v1" / "risk.proto"),
    ])
    if code != 0:
        return code
    for package in (OUT / "ai", OUT / "ai" / "v1"):
        package.mkdir(parents=True, exist_ok=True)
        (package / "__init__.py").touch()
    print(f"generated into {OUT}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
