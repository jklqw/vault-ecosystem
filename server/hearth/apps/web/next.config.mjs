/** @type {import('next').NextConfig} */
function buildConnectSrc() {
  const sources = new Set([
    "'self'",
    "http://localhost:3001",
    "ws://localhost:3001",
    "http://127.0.0.1:3001",
    "ws://127.0.0.1:3001",
    "http://localhost:4100",
    "ws://localhost:4100",
    "http://127.0.0.1:4100",
    "ws://127.0.0.1:4100",
  ]);
  for (const candidate of [
    process.env.NEXT_PUBLIC_API_URL,
    process.env.NEXT_PUBLIC_TEMPLATE_BUILDER_URL,
  ]) {
    if (!candidate) continue;
    try {
      const parsed = new URL(candidate);
      sources.add(parsed.origin);
      const wsProtocol = parsed.protocol === "https:" ? "wss:" : "ws:";
      sources.add(`${wsProtocol}//${parsed.host}`);
    } catch {
      // Ignore malformed env values; keep strict defaults.
    }
  }
  return Array.from(sources).join(" ");
}

const nextConfig = {
  reactStrictMode: true,
  transpilePackages: ["@ide/contracts", "@ide/editor"],
  async headers() {
    return [
      {
        source: "/(.*)",
        headers: [
          { key: "X-Content-Type-Options", value: "nosniff" },
          { key: "X-Frame-Options", value: "DENY" },
          { key: "Referrer-Policy", value: "strict-origin-when-cross-origin" },
          { key: "Cross-Origin-Opener-Policy", value: "same-origin" },
          { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=()" },
          {
            key: "Content-Security-Policy",
            value: [
              "default-src 'self'",
              "script-src 'self' 'unsafe-inline' 'unsafe-eval' blob:",
              "style-src 'self' 'unsafe-inline'",
              "img-src 'self' data: blob:",
              "font-src 'self' data:",
              `connect-src ${buildConnectSrc()}`,
              "worker-src 'self' blob:",
              "child-src blob:",
              "frame-src 'none'",
              "object-src 'none'",
              "base-uri 'self'",
              "frame-ancestors 'none'",
              "form-action 'self'",
            ].join("; "),
          },
        ],
      },
    ];
  },
};
export default nextConfig;
