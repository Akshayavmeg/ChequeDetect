from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)


def test_unknown_route_returns_shared_error_envelope():
    response = client.get("/ai/v1/does-not-exist")
    assert response.status_code == 404
    body = response.json()
    # Matches docs/api-design.md §1 exactly - same shape the Java backend returns.
    assert set(body.keys()) == {"timestamp", "status", "errorCode", "message", "path"}
    assert body["status"] == 404
    assert body["path"] == "/ai/v1/does-not-exist"
