import { defineConfig } from "vitest/config";

export default defineConfig({
  test: {
    // Allow headroom when all 33 API test files hit local PostgreSQL 16 + Redis 7 in parallel.
    testTimeout: 15_000,
    hookTimeout: 15_000,
  },
});
