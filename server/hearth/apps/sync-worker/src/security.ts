export type SyncSecurityErrorCode =
  | "PATH_INVALID"
  | "SYMLINK_REJECTED"
  | "FILE_TOO_LARGE"
  | "FILE_COUNT_EXCEEDED"
  | "QUOTA_EXCEEDED";

export class SyncSecurityError extends Error {
  public readonly code: SyncSecurityErrorCode;
  public readonly path?: string | undefined;
  public readonly actual?: number | undefined;
  public readonly limit?: number | undefined;

  constructor(
    code: SyncSecurityErrorCode,
    message: string,
    meta?: {
      path?: string | undefined;
      actual?: number | undefined;
      limit?: number | undefined;
    },
  ) {
    super(`sync security error (${code}): ${message}`);
    this.name = "SyncSecurityError";
    this.code = code;
    this.path = meta?.path;
    this.actual = meta?.actual;
    this.limit = meta?.limit;
  }
}

export interface SyncSecurityLimits {
  maxFileSizeBytes?: number | undefined;
  maxFilesPerSync?: number | undefined;
  maxTotalSyncBytes?: number | undefined;
  maxPathLength?: number | undefined;
  maxPathDepth?: number | undefined;
}

export const DEFAULT_SYNC_SECURITY_LIMITS = {
  maxFileSizeBytes: 50 * 1024 * 1024, // 50 MiB
  maxFilesPerSync: 10_000,
  maxPathLength: 1024,
  maxPathDepth: 32,
} as const;

// eslint-disable-next-line no-control-regex
const CONTROL_CHAR_RE = /[\x00-\x1f\x7f]/;
const WINDOWS_DRIVE_RE = /^[A-Za-z]:/;
const ENCODED_TRAVERSAL_RE = /%2e%2e|%2f|%5c|%00/i;
const S_IFMT = 0o170000;
const S_IFLNK = 0o120000;

/**
 * Validates that a sync path is a strictly safe, normalized relative POSIX path.
 * Rejects empty paths, leading `/`, Windows drive prefixes, backslashes, null bytes,
 * control characters, `.` or `..` segments, URL-encoded traversal, excessive length,
 * and excessive nesting depth.
 */
export function assertSafeSyncPath(
  rawPath: string,
  limits?: Pick<SyncSecurityLimits, "maxPathLength" | "maxPathDepth">,
): string {
  const maxLen = limits?.maxPathLength ?? DEFAULT_SYNC_SECURITY_LIMITS.maxPathLength;
  const maxDepth = limits?.maxPathDepth ?? DEFAULT_SYNC_SECURITY_LIMITS.maxPathDepth;

  if (typeof rawPath !== "string" || rawPath.length === 0) {
    throw new SyncSecurityError("PATH_INVALID", "Sync path must be a non-empty string", {
      path: String(rawPath),
    });
  }

  if (rawPath.length > maxLen) {
    throw new SyncSecurityError("PATH_INVALID", `Sync path exceeds maximum length of ${maxLen}`, {
      path: rawPath.slice(0, 64),
      actual: rawPath.length,
      limit: maxLen,
    });
  }

  if (CONTROL_CHAR_RE.test(rawPath)) {
    throw new SyncSecurityError("PATH_INVALID", "Sync path contains control or null characters");
  }

  if (rawPath.startsWith("/")) {
    throw new SyncSecurityError("PATH_INVALID", "Absolute sync paths are forbidden", {
      path: rawPath,
    });
  }

  if (rawPath.includes("\\")) {
    throw new SyncSecurityError("PATH_INVALID", "Backslashes are forbidden in sync paths", {
      path: rawPath,
    });
  }

  if (WINDOWS_DRIVE_RE.test(rawPath)) {
    throw new SyncSecurityError("PATH_INVALID", "Windows drive prefixes are forbidden", {
      path: rawPath,
    });
  }

  if (ENCODED_TRAVERSAL_RE.test(rawPath)) {
    throw new SyncSecurityError("PATH_INVALID", "URL-encoded path traversal is forbidden", {
      path: rawPath,
    });
  }

  if (rawPath.includes("%")) {
    try {
      const decoded = decodeURIComponent(rawPath);
      if (
        CONTROL_CHAR_RE.test(decoded) ||
        decoded.startsWith("/") ||
        decoded.includes("\\") ||
        WINDOWS_DRIVE_RE.test(decoded) ||
        ENCODED_TRAVERSAL_RE.test(decoded) ||
        decoded.split("/").some((seg) => seg === "." || seg === "..")
      ) {
        throw new SyncSecurityError("PATH_INVALID", "Decoded path traversal is forbidden", {
          path: rawPath,
        });
      }
    } catch (err) {
      if (err instanceof SyncSecurityError) throw err;
      // Malformed percent sequence is not traversal; allow literal filename if otherwise safe.
    }
  }

  const segments = rawPath.split("/");
  if (segments.length > maxDepth) {
    throw new SyncSecurityError("PATH_INVALID", `Sync path exceeds maximum depth of ${maxDepth}`, {
      path: rawPath,
      actual: segments.length,
      limit: maxDepth,
    });
  }

  for (const seg of segments) {
    if (seg.length === 0) {
      throw new SyncSecurityError("PATH_INVALID", "Empty path segment or trailing slash forbidden", {
        path: rawPath,
      });
    }
    if (seg === "." || seg === "..") {
      throw new SyncSecurityError("PATH_INVALID", "Dot traversal segments are forbidden", {
        path: rawPath,
      });
    }
  }

  return rawPath;
}

/**
 * Detects symlink entries either by explicit `type === "symlink"` or POSIX mode bits.
 */
export function isSymlinkEntry(entry: { type?: string | undefined; mode?: number | undefined }): boolean {
  if (entry.type === "symlink") {
    return true;
  }
  if (typeof entry.mode === "number" && (entry.mode & S_IFMT) === S_IFLNK) {
    return true;
  }
  return false;
}

export function assertFileSizeWithinLimit(
  relPath: string,
  sizeBytes: number,
  limits?: SyncSecurityLimits,
): void {
  const maxFile = limits?.maxFileSizeBytes ?? DEFAULT_SYNC_SECURITY_LIMITS.maxFileSizeBytes;
  if (!Number.isFinite(sizeBytes) || sizeBytes < 0 || sizeBytes > maxFile) {
    throw new SyncSecurityError(
      "FILE_TOO_LARGE",
      `File exceeds maximum sync size of ${maxFile} bytes`,
      { path: relPath, actual: sizeBytes, limit: maxFile },
    );
  }
}

export function assertFileCountWithinLimit(count: number, limits?: SyncSecurityLimits): void {
  const maxFiles = limits?.maxFilesPerSync ?? DEFAULT_SYNC_SECURITY_LIMITS.maxFilesPerSync;
  if (count > maxFiles) {
    throw new SyncSecurityError(
      "FILE_COUNT_EXCEEDED",
      `Sync exceeds maximum file count of ${maxFiles}`,
      { actual: count, limit: maxFiles },
    );
  }
}

export function assertTotalBytesWithinLimit(totalBytes: number, limits?: SyncSecurityLimits): void {
  if (limits?.maxTotalSyncBytes !== undefined && totalBytes > limits.maxTotalSyncBytes) {
    throw new SyncSecurityError(
      "QUOTA_EXCEEDED",
      `Sync exceeds total byte ceiling of ${limits.maxTotalSyncBytes} bytes`,
      { actual: totalBytes, limit: limits.maxTotalSyncBytes },
    );
  }
}
