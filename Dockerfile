FROM python:3.12-slim

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY MAPT/ ./MAPT/
COPY demo-ui/demo_bridge.py ./demo-ui/demo_bridge.py

ENV PYTHONPATH=/app/MAPT
ENV OPENBLAS_NUM_THREADS=1
ENV OMP_NUM_THREADS=1
ENV MKL_NUM_THREADS=1

EXPOSE 8000

CMD ["sh", "-c", "uvicorn --app-dir demo-ui demo_bridge:app --host 0.0.0.0 --port ${PORT:-8000}"]
