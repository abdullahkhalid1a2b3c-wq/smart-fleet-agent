"""
Lightweight CORS-enabled launcher for the STACE Mission-Control Demo UI.
Imports the untouched FastAPI app from MAPT/ai_server.py and enables browser
requests from http://127.0.0.1:5500 (or any local origin) to http://127.0.0.1:8000.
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

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=False,
    allow_methods=["*"],
    allow_headers=["*"],
)


if __name__ == "__main__":
    os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
    os.environ.setdefault("OMP_NUM_THREADS", "1")
    os.environ.setdefault("MKL_NUM_THREADS", "1")
    uvicorn.run(app, host="127.0.0.1", port=8000, log_level="info")
