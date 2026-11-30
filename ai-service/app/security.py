"""
Service-to-service authentication for the internal AI service.

Spring Boot sends `X-Nexus-Service-Token: <shared secret>` on every call. This dependency rejects
any request without the correct token. It is attached to every router except the liveness probe.

Security notes:
* hmac.compare_digest compares in constant time, so an attacker cannot recover the token one
  character at a time by measuring how long a comparison takes (a timing attack).
* The same 401 body is returned for "missing" and "wrong", so the response reveals nothing.
* This is NOT user authentication. It proves only that "the caller is our backend".
  User identity and permissions are enforced in Spring Boot.
"""

import hmac
from typing import Annotated

from fastapi import Depends, Header, HTTPException, status

from app.config import Settings, get_settings

SERVICE_TOKEN_HEADER = "X-Nexus-Service-Token"


def require_service_token(
    settings: Annotated[Settings, Depends(get_settings)],
    token: Annotated[str | None, Header(alias=SERVICE_TOKEN_HEADER)] = None,
) -> None:
    expected = settings.service_token.get_secret_value()
    if token is None or not hmac.compare_digest(token.encode(), expected.encode()):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="invalid service credentials")
