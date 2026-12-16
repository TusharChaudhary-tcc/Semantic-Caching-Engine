export default function BrandLogo({ size = 30 }) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 64 64"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
    >
      <defs>
        <linearGradient id="scBgGrad" x1="0" y1="0" x2="64" y2="64" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#1c180e" />
          <stop offset="100%" stopColor="#070709" />
        </linearGradient>
        <linearGradient id="scGoldGrad" x1="12" y1="10" x2="52" y2="54" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#fef9c3" />
          <stop offset="50%" stopColor="#fde047" />
          <stop offset="100%" stopColor="#eab308" />
        </linearGradient>
        <linearGradient id="scLayerGrad" x1="12" y1="30" x2="52" y2="50" gradientUnits="userSpaceOnUse">
          <stop offset="0%" stopColor="#fef08a" stopOpacity="0.34" />
          <stop offset="100%" stopColor="#eab308" stopOpacity="0.14" />
        </linearGradient>
      </defs>
      <rect width="64" height="64" rx="16" fill="url(#scBgGrad)" />
      <rect
        x="1.25"
        y="1.25"
        width="61.5"
        height="61.5"
        rx="14.75"
        stroke="#fde047"
        strokeOpacity="0.38"
        strokeWidth="1.5"
      />
      {/* Stage-1 Vector Layer */}
      <path
        d="M32 49L13 39.5L32 30L51 39.5L32 49Z"
        fill="url(#scLayerGrad)"
        stroke="#fde047"
        strokeOpacity="0.6"
        strokeWidth="1.8"
        strokeLinejoin="round"
      />
      {/* Stage-2 Semantic Verification Layer */}
      <path
        d="M32 37L13 27.5L32 18L51 27.5L32 37Z"
        fill="url(#scLayerGrad)"
        stroke="url(#scGoldGrad)"
        strokeWidth="2"
        strokeLinejoin="round"
      />
      {/* Instant Cache Hit Spark */}
      <path d="M34.5 11L25.5 26H32.5L29.5 39L39 23.5H32L34.5 11Z" fill="url(#scGoldGrad)" />
    </svg>
  );
}
