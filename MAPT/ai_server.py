import os

os.environ.setdefault("OPENBLAS_NUM_THREADS", "1")
os.environ.setdefault("OMP_NUM_THREADS", "1")
os.environ.setdefault("MKL_NUM_THREADS", "1")

import math
from fastapi import FastAPI
from pydantic import BaseModel, Field
import uvicorn


app = FastAPI(title="MAPT Smart Fleet AI Bridge", version="1.0.0")


class DispatchRequest(BaseModel):
    vehicle_id: str
    battery: int = Field(ge=0, le=100)
    active_orders: int = Field(ge=0)
    request_id: str
    priority: int = Field(ge=1, le=5)
    pickup_lat: float
    pickup_lon: float
    dropoff_lat: float
    dropoff_lon: float


class DispatchResponse(BaseModel):
    recommended_action: str
    assigned_zone: str
    confidence: float
    source: str


def _haversine_km(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    r = 6371.0
    phi1 = math.radians(lat1)
    phi2 = math.radians(lat2)
    dphi = math.radians(lat2 - lat1)
    dlambda = math.radians(lon2 - lon1)
    a = math.sin(dphi / 2.0) ** 2 + math.cos(phi1) * math.cos(phi2) * math.sin(dlambda / 2.0) ** 2
    return 2.0 * r * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


def _score_dispatch(req: DispatchRequest) -> DispatchResponse:
    """Deterministic MAPT-CPU heuristic scoring for fast, bounded dispatch decisions."""
    trip_km = _haversine_km(req.pickup_lat, req.pickup_lon, req.dropoff_lat, req.dropoff_lon)

    if req.battery < 20:
        return DispatchResponse(
            recommended_action="DISPATCH_CHARGE_STATION",
            assigned_zone="CHARGE_HUB",
            confidence=0.96,
            source="MAPT-CPU",
        )

    if req.priority >= 4 and req.active_orders < 3:
        zone = "ZONE_ALPHA" if req.pickup_lat >= 31.52 else "ZONE_BETA"
        confidence = round(min(0.99, 0.85 + 0.02 * req.priority - 0.01 * min(trip_km, 5.0)), 4)
        return DispatchResponse(
            recommended_action="DISPATCH_PRIORITY_PICKUP",
            assigned_zone=zone,
            confidence=confidence,
            source="MAPT-CPU",
        )

    if req.battery <= 25 or req.active_orders == 0:
        return DispatchResponse(
            recommended_action="DISPATCH_IDLE_RETURN",
            assigned_zone="ZONE_GAMMA",
            confidence=0.84,
            source="MAPT-CPU",
        )

    zone = "ZONE_BETA" if req.dropoff_lon >= 74.35 else "ZONE_ALPHA"
    return DispatchResponse(
        recommended_action="DISPATCH_STANDARD_PICKUP",
        assigned_zone=zone,
        confidence=0.82,
        source="MAPT-CPU",
    )


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok", "engine": "MAPT-CPU"}


@app.post("/dispatch", response_model=DispatchResponse)
def dispatch(request: DispatchRequest) -> DispatchResponse:
    return _score_dispatch(request)


if __name__ == "__main__":
    uvicorn.run(app, host="127.0.0.1", port=8000, log_level="warning")
