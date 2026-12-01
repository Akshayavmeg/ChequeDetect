import logging
from datetime import datetime, timezone

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel
from starlette.exceptions import HTTPException


# Matches docs/api-design.md §1 Error Format exactly - the same envelope the
# Java backend returns, so a client doesn't need to handle two shapes.
class ErrorResponse(BaseModel):
    timestamp: datetime
    status: int
    errorCode: str
    message: str
    path: str


def _error_body(status: int, error_code: str, message: str, path: str) -> dict:
    return ErrorResponse(
        timestamp=datetime.now(timezone.utc),
        status=status,
        errorCode=error_code,
        message=message,
        path=path,
    ).model_dump(mode="json")


logger = logging.getLogger("app.errors")


def register_exception_handlers(app: FastAPI) -> None:
    # Starlette's base HTTPException, not fastapi.HTTPException: the router's
    # own "no route matched" 404 raises the Starlette class directly, and
    # fastapi.HTTPException is a subclass of it, so registering here catches both.
    @app.exception_handler(HTTPException)
    async def handle_http_exception(request: Request, exc: HTTPException) -> JSONResponse:
        error_code = exc.detail if isinstance(exc.detail, str) and exc.detail.isupper() else "REQUEST_ERROR"
        message = exc.detail if isinstance(exc.detail, str) else "Request failed."
        return JSONResponse(
            status_code=exc.status_code,
            content=_error_body(exc.status_code, error_code, message, str(request.url.path)),
        )

    @app.exception_handler(RequestValidationError)
    async def handle_validation_error(request: Request, exc: RequestValidationError) -> JSONResponse:
        message = "; ".join(f"{'.'.join(str(p) for p in e['loc'])}: {e['msg']}" for e in exc.errors())
        return JSONResponse(
            status_code=400,
            content=_error_body(400, "VALIDATION_FAILED", message, str(request.url.path)),
        )

    @app.exception_handler(Exception)
    async def handle_unexpected(request: Request, exc: Exception) -> JSONResponse:
        # Never leak internal details to the client, but never suppress the
        # error either: registering this handler stops Starlette's own
        # server-error logging, so log it explicitly.
        logger.exception("Unhandled exception on %s", request.url.path)
        return JSONResponse(
            status_code=500,
            content=_error_body(500, "INTERNAL_ERROR", "An unexpected error occurred.", str(request.url.path)),
        )
