"""Request / response models for /api/v1/auth (Claude.md §12)."""

from dataclasses import dataclass
from datetime import datetime
from typing import Literal

from pydantic import BaseModel, Field

from app.core.response import CamelModel


@dataclass(frozen=True, slots=True)
class Principal:
    """The authenticated caller of one request."""

    user_id: str
    username: str
    role: str
    permissions: frozenset[str]
    session_id: str
    expires_at: datetime
    idle_timeout_seconds: int


# ---------- request ----------


class TokenRequest(BaseModel):
    username: str = Field(min_length=3, max_length=254)
    password: str = Field(min_length=1, max_length=256)


# ---------- response ----------


class TokenData(CamelModel):
    access_token: str
    token_type: Literal["Bearer"] = "Bearer"
    idle_timeout_seconds: int
    expires_at: datetime  # if no request is made before this time


class SessionData(CamelModel):
    username: str
    role: str
    permissions: list[str]
    session_id: str
    idle_timeout_seconds: int
    expires_at: datetime


class LogoutData(CamelModel):
    revoked: bool


class TokenResponse(BaseModel):
    status: Literal[0] = 0
    ref_id: str
    data: TokenData


class SessionResponse(BaseModel):
    status: Literal[0] = 0
    ref_id: str
    data: SessionData


class LogoutResponse(BaseModel):
    status: Literal[0] = 0
    ref_id: str
    data: LogoutData
