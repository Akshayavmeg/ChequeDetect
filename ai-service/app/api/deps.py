from fastapi import Header, HTTPException, status

from app.config import settings


async def require_internal_api_key(x_internal_api_key: str | None = Header(default=None)) -> None:
    """Gate for every endpoint except /health. Per docs/api-design.md, only the
    Spring Boot backend calls this service, authenticated with a shared key."""
    if x_internal_api_key != settings.internal_api_key:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="UNAUTHENTICATED")
