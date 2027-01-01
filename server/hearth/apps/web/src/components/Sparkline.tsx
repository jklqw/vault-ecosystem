"use client";

export function Sparkline({
  values,
  max,
  color = "var(--accent)",
  height = 48,
  width = 260,
  label,
}: {
  values: number[];
  max: number;
  color?: string;
  height?: number;
  width?: number;
  label: string;
}) {
  const safeMax = max > 0 ? max : Math.max(1, ...values);
  const pad = 2;
  const innerW = width - pad * 2;
  const innerH = height - pad * 2;

  if (values.length === 0) {
    return (
      <div
        aria-label={label}
        style={{
          height,
          display: "flex",
          alignItems: "center",
          justifyContent: "center",
          color: "var(--text-muted)",
          fontSize: 11.5,
          border: "1px dashed var(--border)",
          borderRadius: 4,
          background: "var(--bg-surface)",
        }}
      >
        No live samples yet
      </div>
    );
  }

  const pts = values.map((v, i) => {
    const x =
      values.length === 1
        ? pad + innerW
        : pad + (i / (values.length - 1)) * innerW;
    const ratio = Math.min(1, Math.max(0, v / safeMax));
    const y = pad + innerH - ratio * innerH;
    return `${x.toFixed(1)},${y.toFixed(1)}`;
  });

  const linePath = `M ${pts.join(" L ")}`;
  const areaPath =
    values.length === 1
      ? `${linePath} L ${(pad + innerW).toFixed(1)},${(height - pad).toFixed(1)} L ${pad},${(height - pad).toFixed(1)} Z`
      : `${linePath} L ${(pad + innerW).toFixed(1)},${(height - pad).toFixed(1)} L ${pad},${(height - pad).toFixed(1)} Z`;

  return (
    <svg
      role="img"
      aria-label={label}
      viewBox={`0 0 ${width} ${height}`}
      style={{
        width: "100%",
        height,
        display: "block",
        borderRadius: 4,
        background: "var(--bg-surface)",
        border: "1px solid var(--border)",
      }}
      preserveAspectRatio="none"
    >
      <path d={areaPath} fill={color} fillOpacity="0.12" />
      <path d={linePath} fill="none" stroke={color} strokeWidth="1.75" strokeLinejoin="round" strokeLinecap="round" />
    </svg>
  );
}
