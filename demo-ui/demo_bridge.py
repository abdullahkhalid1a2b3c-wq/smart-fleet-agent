"""
Lightweight CORS-enabled launcher for the STACE Mission-Control Demo UI.
Imports the untouched FastAPI app from MAPT/ai_server.py and enables browser
requests from configurable ALLOWED_ORIGINS (defaulting to '*' for demo use).
"""

import os
import sys
from pathlib import Path

from fastapi.middleware.cors import CORSMiddleware
import uvicorn

REPO_ROOT = Path(__file__).resolve().parent.parent
MAPT_DIR = REPO_ROOT / "MAPT"
if str(MAPT_DIR) not in sys.path:
    sys.path.insert(0, str(MAPT_DIR))

from ai_server import app  # noqa: E402

raw_origins = os.environ.get("ALLOWED_ORIGINS", "*").strip()
allowed_origins = (
    ["*"]
    if raw_origins == "*" or not raw_origins
    else [origin.strip() for origin in raw_origins.split(",") if origin.strip()]
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=allowed_origins,
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)


if __name__ == "__main__":
    os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
    os.environ.setdefault("OMP_NUM_THREADS", "1")
    os.environ.setdefault("MKL_NUM_THREADS", "1")
    port = int(os.environ.get("PORT", 8000))
    uvicorn.run(app, host="0.0.0.0", port=port, log_level="info")
