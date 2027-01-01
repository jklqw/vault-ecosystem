import { API_PREFIX as SHARED_API_PREFIX, LIMITS } from '@syncboard/shared';

export const API_PREFIX = SHARED_API_PREFIX.replace(/^\/+/, '');
export const WS_BASE_PATH = '/ws/boards';
export const REFRESH_COOKIE_NAME = 'refresh_token';
export const CSRF_HEADER = 'x-requested-with';
export const CSRF_HEADER_VALUE = 'XMLHttpRequest';

export const UPLOAD_MAX_BYTES = LIMITS.MAX_UPLOAD_BYTES;
export const IMAGE_MAX_DIMENSION = LIMITS.MAX_UPLOAD_DIMENSION;

export const WS_TOKEN_BUCKET_CAPACITY = LIMITS.MAX_WS_FRAMES_PER_SECOND;
export const WS_TOKEN_BUCKET_REFILL_PER_SECOND = LIMITS.MAX_WS_FRAMES_PER_SECOND;

export const WS_DEBOUNCE_MS = LIMITS.SNAPSHOT_DEBOUNCE_MS;
export const WS_CEILING_MS = LIMITS.SNAPSHOT_CEILING_MS;
export const PERSIST_LOCK_TTL_MS = 10_000;

export const WS_RECHECK_INTERVAL_MS = 10_000;
export const WS_SIZE_CHECK_INTERVAL = 100;

/** Hard cap per WebSocket frame; mirrors `@syncboard/shared` LIMITS.MAX_WS_FRAME_BYTES. */
export const MAX_WS_FRAME_BYTES = LIMITS.MAX_WS_FRAME_BYTES;
export const MAX_DOCUMENT_BYTES = LIMITS.MAX_DOCUMENT_BYTES;
