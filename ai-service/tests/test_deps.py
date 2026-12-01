import asyncio

import pytest
from fastapi import HTTPException

from app.api.deps import require_internal_api_key


def test_rejects_missing_key():
    with pytest.raises(HTTPException) as exc_info:
        asyncio.run(require_internal_api_key(None))
    assert exc_info.value.status_code == 401


def test_rejects_wrong_key():
    with pytest.raises(HTTPException):
        asyncio.run(require_internal_api_key("wrong-key"))


def test_accepts_configured_key():
    # conftest.py sets INTERNAL_API_KEY=test-only-internal-api-key
    asyncio.run(require_internal_api_key("test-only-internal-api-key"))
