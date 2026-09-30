from fastapi.testclient import TestClient
from app.main import app


def test_health_does_not_claim_inference():
    response = TestClient(app).get("/health")
    assert response.status_code == 200
    assert response.json()["inference"] == "UNAVAILABLE"


def test_inference_is_explicitly_unavailable():
    response = TestClient(app).post("/internal/v1/infer", json={})
    assert response.status_code == 503
    assert response.json()["detail"] == "PUBLISHED_MODEL_NOT_CONFIGURED"
