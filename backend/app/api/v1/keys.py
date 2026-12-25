"""Strata Contract A.2 KeyProvider endpoint (`POST /v1/keys:derive`, H013)."""

from __future__ import annotations

from fastapi import APIRouter, Depends
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from app.core.sandbox_auth import require_sandbox_service_token
from app.services.key_provider import derive_owner_key

# Strictly restricted to authenticated platform services — never user JWTs.
router = APIRouter(
    tags=["sandbox-keys"],
    dependencies=[Depends(require_sandbox_service_token)],
)


class KeyDeriveRequest(BaseModel):
    owner_id: str
    purpose: str = "owner"
    key_version: int | None = None


@router.post("/v1/keys:derive")
async def derive_key_endpoint(payload: KeyDeriveRequest) -> JSONResponse:
    result = derive_owner_key(
        owner_id=payload.owner_id,
        purpose=payload.purpose,
        key_version=payload.key_version,
    )
    return JSONResponse(
        content=result,
        headers={
            "Cache-Control": "no-store",
            "Pragma": "no-cache",
        },
    )
