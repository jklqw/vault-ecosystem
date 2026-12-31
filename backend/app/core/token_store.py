"""Refresh/access token revocation with Redis primary and auto-recovering fallback.

Production deployments use Redis so that revocation is shared across workers.
If Redis becomes temporarily unreachable, the store falls back to an in-process
TTL map and retries Redis after a short cooldown rather than staying permanently
disconnected.
"""

import asyncio
import time

from redis import asyncio as aioredis

from app.core.config import settings

REDIS_RETRY_COOLDOWN_SECONDS = 10.0


class TokenRevocationStore:
    def __init__(self, retry_cooldown: float = REDIS_RETRY_COOLDOWN_SECONDS) -> None:
        self._redis = aioredis.from_url(settings.REDIS_URL, decode_responses=True)
        self._memory: dict[str, float] = {}
        self._redis_retry_after = 0.0
        self._retry_cooldown = retry_cooldown

    def _can_try_redis(self) -> bool:
        return time.monotonic() >= self._redis_retry_after

    def _mark_redis_down(self) -> None:
        self._redis_retry_after = time.monotonic() + self._retry_cooldown

    def _mark_redis_up(self) -> None:
        self._redis_retry_after = 0.0

    async def revoke(self, jti: str, ttl_seconds: int) -> None:
        ttl = max(int(ttl_seconds), 1)
        expires_at = time.time() + ttl
        self._memory[jti] = expires_at
        if self._can_try_redis():
            try:
                await asyncio.wait_for(self._redis.setex(f"sfmp:revoked:{jti}", ttl, "1"), 0.5)
                self._mark_redis_up()
            except Exception:
                self._mark_redis_down()

    async def is_revoked(self, jti: str) -> bool:
        expires_at = self._memory.get(jti)
        if expires_at is not None:
            if expires_at > time.time():
                return True
            self._memory.pop(jti, None)
        if self._can_try_redis():
            try:
                revoked = bool(await asyncio.wait_for(self._redis.exists(f"sfmp:revoked:{jti}"), 0.5))
                self._mark_redis_up()
                return revoked
            except Exception:
                self._mark_redis_down()
        return False


token_store = TokenRevocationStore()
