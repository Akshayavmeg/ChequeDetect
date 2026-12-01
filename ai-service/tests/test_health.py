from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_health_is_reachable_without_auth():
    response = client.get("/ai/v1/health")
    assert response.status_code == 200
    body = response.json()
    assert body["status"] == "ok"


def test_health_does_not_fabricate_engine_info():
    # No OCR engine or OpenCV is wired up until M2/M3 - this must stay null,
    # never echo docs/api-design.md's illustrative example values.
    body = client.get("/ai/v1/health").json()
    assert body["ocrEngine"] is None
    assert body["openCvVersion"] is None
