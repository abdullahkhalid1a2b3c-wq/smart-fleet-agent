from fastapi.testclient import TestClient
from ai_server import app

client = TestClient(app)


def test_health_endpoint_returns_ok():
    response = client.get("/health")
    assert response.status_code == 200
    assert isinstance(response.json(), dict)


def test_dispatch_rejects_malformed_payload():
    response = client.post("/dispatch", json={})
    assert response.status_code in (400, 422)