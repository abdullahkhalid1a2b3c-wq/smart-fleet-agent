# STACE Mission-Control Demo UI

Lightweight, zero-dependency HTML/CSS/JS mission-control dashboard for screen-recording and live-demoing the **STACE Smart Fleet Agent** (`SE-314 Software Construction`).

## 1. (Optional) Start the Python MAPT FastAPI Bridge with CORS

From `E:\smart-fleet-agent`:

```powershell
.\MAPT\venv\Scripts\python.exe .\demo-ui\demo_bridge.py
```

- Exposes `GET http://127.0.0.1:8000/health` and `POST http://127.0.0.1:8000/dispatch` using the untouched scoring logic in `MAPT/ai_server.py`.
- If you skip this step (or click the **MAPT-CPU Online** pill in the top bar), the dashboard automatically switches to **`LOCAL_ROUTER_FALLBACK`** using the in-browser `RecursiveDetourRouter` mirror.

## 2. Serve `demo-ui/` Locally on Windows

In a second PowerShell terminal from `E:\smart-fleet-agent`:

```powershell
python -m http.server 5500 --directory demo-ui
```

Then open **http://127.0.0.1:5500** in your browser (1080p / 16:9 recommended for screen recording).
