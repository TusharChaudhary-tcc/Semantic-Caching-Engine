import { useEffect, useRef, useState } from "react";
import {
  ArrowDown,
  Cpu,
  FileText,
  Layers,
  LogIn,
  LogOut,
  Maximize2,
  Menu,
  Minimize2,
  Moon,
  ShieldCheck,
  Sun,
  Terminal,
  X,
  Zap,
} from "lucide-react";
import BrandLogo from "./BrandLogo";
import "./HomePage.css";

const NAV_MODAL_DATA = {
  "how-it-works": {
    tab: "How It Works",
    badge: "3-GATE PIPELINE",
    title: "How SemanticCache-LLM Works",
    summary:
      "Every incoming prompt passes through fast vector retrieval, in-process ONNX Dual-Verification, and cost-aware eviction before touching expensive LLM APIs.",
    bullets: [
      "Stage 1 (Bi-Encoder + HNSW): Embeds queries into 768-dim vectors and retrieves Top-3 candidates (>= 0.75 cosine).",
      "Stage 2a (Query-Equivalence): INT8 ONNX quora-distilroberta-base verifies symmetric intent (>= 0.85, 0.9738 ROC-AUC).",
      "Stage 2b (Answer-Entailment): INT8 ONNX ms-marco-MiniLM-L-6-v2 checks if cached answers already satisfy differently-phrased queries (>= 0.90).",
      "Stampede Defense: Concurrent identical cold requests coalesce onto 1 leader via CompletableFuture (98% call reduction).",
    ],
  },
  "dual-stage": {
    badge: "STAGE-2 DUAL-VERIFICATION",
    tab: "Dual-Stage",
    title: "Query-Equivalence + Answer-Entailment",
    summary:
      "Solves both false-positive keyword traps and false-negative phrasings by running two specialized ONNX models natively inside Java 21.",
    bullets: [
      "Asymmetric MS-MARCO alone fails on query-query matching (0.3866 ROC-AUC), whereas symmetric quora-distilroberta-base reaches 0.9738 ROC-AUC.",
      "False-positive rate on GLUE QQP hard negatives drops 19x: from 77.40% (Stage-1) down to 4.00% (94.83% precision).",
      "Answer-Entailment fallback achieves 1.0000 ROC-AUC on asymmetric QA pairs (e.g. 'which animal eats bamboo' -> 'what does giant panda eat').",
    ],
  },
  eviction: {
    tab: "Eviction",
    badge: "O(K) DUSTY-CORNER EVICTION",
    title: "Semantic Density & Cost-Weighted Eviction",
    summary:
      "Replaces cost-blind LRU with a multi-factor utility score bounded to O(K) K-Tail sampling (K = 100).",
    bullets: [
      "Score = 0.30*Recency + 0.25*Frequency + 0.25*ClusterDensity + 0.20*GenerationCost.",
      "Saves +34.9% more tokens than LRU at 500-entry capacity (1,578,980 vs. 1,170,482 tokens on 50K replay).",
      "Under non-stationary topic drift, static LFU collapses to 18.31% while our policy sustains 36.48% (+116.7% tokens saved).",
    ],
  },
  benchmarks: {
    tab: "Benchmarks",
    badge: "EMPIRICAL RESULTS",
    title: "50K Replay, Latency & 5-Seed Confidence Intervals",
    summary:
      "Validated across 50,000 conversational queries, 2,000 GLUE QQP pairs, 4 vector backends, and 5 bootstrap seeds.",
    bullets: [
      "End-to-End Two-Stage Hit Latency: 23.46 ms median (26.70 ms p95) — 61x faster than Gemini Flash (1,434.22 ms).",
      "5-Seed Stationary Token Savings (cap=1,000): 37.17% +/- 0.45% (beats LRU, LFU-DA, and GDSF).",
      "Vector Store Tradeoff: Exact HashMap scores 0.0000 recall@3 on paraphrases; HNSW achieves 0.995-1.000 recall@3.",
    ],
  },
};

export default function HomePage({
  onStrikeStart,
  onLaunchConsole,
  onOpenAuth,
  user,
  onLogout,
  healthUp,
  theme = "dark",
  onToggleTheme,
}) {
  const canvasRef = useRef(null);
  const themeRef = useRef(theme);
  const targetProgressRef = useRef(0);
  const currentProgressRef = useRef(0);
  const autoLaunchingRef = useRef(false);
  const strikeTriggeredRef = useRef(false);
  const trailParticlesRef = useRef([]);

  useEffect(() => {
    themeRef.current = theme;
  }, [theme]);

  const [progress, setProgress] = useState(0);
  const [striking, setStriking] = useState(false);
  const [exiting, setExiting] = useState(false);
  const [menuOpen, setMenuOpen] = useState(false);
  const [menuCompact, setMenuCompact] = useState(false);
  const [activeInfoKey, setActiveInfoKey] = useState(null);
  const [windowState, setWindowState] = useState("normal");

  // Single 60fps canvas: twinkling stars + rising Gemini comet trail + top strike shockwave
  useEffect(() => {
    const canvas = canvasRef.current;
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    let rafId = 0;

    const resize = () => {
      const dpr = Math.min(window.devicePixelRatio || 1, 2);
      canvas.width = Math.floor(window.innerWidth * dpr);
      canvas.height = Math.floor(window.innerHeight * dpr);
      canvas.style.width = `${window.innerWidth}px`;
      canvas.style.height = `${window.innerHeight}px`;
      ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    };
    resize();

    const stars = Array.from({ length: 145 }, (_, idx) => ({
      x: Math.random() * window.innerWidth,
      y: Math.random() * window.innerHeight,
      r: idx % 7 === 0 ? 1.55 : Math.random() * 1.1 + 0.35,
      alpha: Math.random() * 0.6 + 0.2,
      speed: Math.random() * 0.015 + 0.005,
      phase: Math.random() * Math.PI * 2,
      warm: idx % 5 === 0,
    }));

    let prevStarY = window.innerHeight * 0.83;

    const render = (time) => {
      const w = window.innerWidth;
      const h = window.innerHeight;
      ctx.clearRect(0, 0, w, h);

      // Smoothly interpolate scroll/launch progress
      if (autoLaunchingRef.current) {
        targetProgressRef.current = Math.min(1, targetProgressRef.current + 0.026);
      }
      const prev = currentProgressRef.current;
      const next = prev + (targetProgressRef.current - prev) * 0.14;
      currentProgressRef.current = Math.abs(targetProgressRef.current - next) < 0.0008
        ? targetProgressRef.current
        : next;

      if (Math.abs(currentProgressRef.current - prev) > 0.0005) {
        setProgress(currentProgressRef.current);
      }

      const p = currentProgressRef.current;
      const isLight = themeRef.current === "light";

      // 1. Background twinkling starfield / gold-leaf marble motes
      for (const s of stars) {
        const twinkle = 0.55 + 0.45 * Math.sin(time * s.speed * 0.12 + s.phase);
        ctx.beginPath();
        ctx.arc(s.x, s.y, s.r, 0, Math.PI * 2);
        if (isLight) {
          ctx.fillStyle = s.warm
            ? `rgba(180, 125, 12, ${s.alpha * twinkle * 0.55})`
            : `rgba(161, 114, 24, ${s.alpha * twinkle * 0.34})`;
        } else {
          ctx.fillStyle = s.warm
            ? `rgba(254, 240, 138, ${s.alpha * twinkle})`
            : `rgba(255, 252, 240, ${s.alpha * twinkle * 0.85})`;
        }
        ctx.fill();
      }

      // 2. Compute Gemini Star Y position (accelerates upward from 83% -> 4%)
      const travel = Math.min(1, p / 0.88);
      const easedTravel = travel * travel * (3 - 2 * travel) * 0.45 + Math.pow(travel, 1.65) * 0.55;
      const starX = w * 0.5;
      const starY = h * (0.83 - easedTravel * 0.8);

      // Spawn glowing trail particles whenever the star moves or ascends
      const dy = prevStarY - starY;
      if (p > 0.008 && p < 0.93 && (Math.abs(dy) > 0.6 || p > 0.05)) {
        const count = Math.min(6, Math.max(1, Math.ceil(Math.abs(dy) * 0.45) + 1));
        for (let i = 0; i < count; i++) {
          trailParticlesRef.current.push({
            x: starX + (Math.random() - 0.5) * (8 + p * 14),
            y: starY + Math.random() * Math.max(8, Math.abs(dy) + 10),
            vx: (Math.random() - 0.5) * 0.75,
            vy: 0.7 + Math.random() * 1.9,
            size: Math.random() * 2.6 + 1.1,
            life: 1.0,
            decay: 0.022 + Math.random() * 0.018,
          });
        }
      }
      prevStarY = starY;

      // 3. Draw luminous continuous comet ribbon trail behind the Gemini star
      if (p > 0.01 && p < 0.96) {
        const tailLen = Math.min(h * 0.48, 70 + easedTravel * h * 0.45);
        const tailGrad = ctx.createLinearGradient(starX, starY, starX, starY + tailLen);
        if (isLight) {
          tailGrad.addColorStop(0, "rgba(234, 179, 8, 0.96)");
          tailGrad.addColorStop(0.28, "rgba(202, 138, 4, 0.72)");
          tailGrad.addColorStop(0.68, "rgba(180, 122, 8, 0.25)");
          tailGrad.addColorStop(1, "rgba(180, 122, 8, 0)");
        } else {
          tailGrad.addColorStop(0, "rgba(255, 252, 220, 0.95)");
          tailGrad.addColorStop(0.25, "rgba(254, 240, 138, 0.68)");
          tailGrad.addColorStop(0.65, "rgba(250, 204, 21, 0.22)");
          tailGrad.addColorStop(1, "rgba(250, 204, 21, 0)");
        }

        ctx.save();
        ctx.beginPath();
        ctx.moveTo(starX - (2.5 + p * 2.5), starY + 4);
        ctx.lineTo(starX + (2.5 + p * 2.5), starY + 4);
        ctx.lineTo(starX, starY + tailLen);
        ctx.closePath();
        ctx.fillStyle = tailGrad;
        ctx.shadowBlur = isLight ? 18 : 24;
        ctx.shadowColor = isLight ? "rgba(202, 138, 4, 0.62)" : "rgba(254, 240, 138, 0.85)";
        ctx.fill();
        ctx.restore();
      }

      // 4. Update & draw trailing stardust particles
      const alive = [];
      for (const pt of trailParticlesRef.current) {
        pt.x += pt.vx;
        pt.y += pt.vy;
        pt.life -= pt.decay;
        if (pt.life > 0) {
          alive.push(pt);
          ctx.beginPath();
          ctx.arc(pt.x, pt.y, pt.size * pt.life, 0, Math.PI * 2);
          ctx.fillStyle = isLight
            ? `rgba(180, 125, 12, ${pt.life * 0.88})`
            : `rgba(254, 243, 150, ${pt.life * 0.9})`;
          ctx.fill();
        }
      }
      trailParticlesRef.current = alive.slice(-220);

      // 5. Trigger Final Strike when star hits top (>= 0.88) — zero-void instant crossfade
      if (p >= 0.88 && !strikeTriggeredRef.current) {
        strikeTriggeredRef.current = true;
        setStriking(true);
        onStrikeStart?.();
        for (let i = 0; i < 32; i++) {
          const angle = (Math.PI * 2 * i) / 32;
          const speed = 2.0 + Math.random() * 5.0;
          trailParticlesRef.current.push({
            x: starX,
            y: Math.max(16, starY),
            vx: Math.cos(angle) * speed,
            vy: Math.sin(angle) * speed * 0.55 + 1.0,
            size: 1.8 + Math.random() * 2.0,
            life: 1.0,
            decay: 0.024 + Math.random() * 0.015,
          });
        }
        setExiting(true);
        setTimeout(() => {
          onLaunchConsole?.();
        }, 380);
      }

      rafId = requestAnimationFrame(render);
    };

    rafId = requestAnimationFrame(render);
    window.addEventListener("resize", resize);
    return () => {
      cancelAnimationFrame(rafId);
      window.removeEventListener("resize", resize);
    };
  }, [onLaunchConsole, onStrikeStart]);

  // Wheel / touch / keyboard scroll drives the Gemini star upward
  useEffect(() => {
    let touchStartY = null;

    const adjustProgress = (delta) => {
      if (strikeTriggeredRef.current || autoLaunchingRef.current) return;
      targetProgressRef.current = Math.max(
        0,
        Math.min(1, targetProgressRef.current + delta)
      );
    };

    const onWheel = (e) => {
      if (activeInfoKey && windowState !== "minimized") return;
      adjustProgress(e.deltaY * 0.00115);
    };

    const onTouchStart = (e) => {
      touchStartY = e.touches?.[0]?.clientY ?? null;
    };

    const onTouchMove = (e) => {
      if (touchStartY == null || (activeInfoKey && windowState !== "minimized")) return;
      const y = e.touches?.[0]?.clientY ?? touchStartY;
      const deltaY = touchStartY - y;
      touchStartY = y;
      adjustProgress(deltaY * 0.0024);
    };

    const onKeyDown = (e) => {
      if (activeInfoKey && windowState !== "minimized") return;
      if (e.key === "ArrowDown" || e.key === "PageDown" || e.key === " ") {
        adjustProgress(0.18);
      } else if (e.key === "ArrowUp" || e.key === "PageUp") {
        adjustProgress(-0.18);
      }
    };

    window.addEventListener("wheel", onWheel, { passive: true });
    window.addEventListener("touchstart", onTouchStart, { passive: true });
    window.addEventListener("touchmove", onTouchMove, { passive: true });
    window.addEventListener("keydown", onKeyDown);
    return () => {
      window.removeEventListener("wheel", onWheel);
      window.removeEventListener("touchstart", onTouchStart);
      window.removeEventListener("touchmove", onTouchMove);
      window.removeEventListener("keydown", onKeyDown);
    };
  }, [activeInfoKey, windowState]);

  const triggerLaunch = () => {
    if (strikeTriggeredRef.current) return;
    setMenuOpen(false);
    autoLaunchingRef.current = true;
  };

  const openWindow = (key) => {
    setMenuOpen(false);
    setActiveInfoKey(key);
    setWindowState("normal");
  };

  const activeModal = activeInfoKey ? NAV_MODAL_DATA[activeInfoKey] : null;

  // Compute DOM star position & hero parallax
  const travel = Math.min(1, progress / 0.88);
  const easedTravel = travel * travel * (3 - 2 * travel) * 0.45 + Math.pow(travel, 1.65) * 0.55;
  const starTopPercent = 83 - easedTravel * 80;
  const starScale = 1 + Math.sin(travel * Math.PI) * 0.45;
  const heroFade = Math.max(0, 1 - progress * 1.45);
  const heroLiftPx = progress * -54;

  return (
    <div
      className={`cosmic-home theme-${theme} ${striking ? "is-striking" : ""} ${
        exiting ? "is-exiting" : ""
      }`}
    >
      <canvas ref={canvasRef} className="cosmic-stars-canvas" aria-hidden="true" />

      {/* Top Solar Eclipse Sphere */}
      <div className="cosmic-atmosphere" aria-hidden="true">
        <div
          className="eclipse-halo"
          style={{ transform: `translateX(-50%) scale(${1 + progress * 0.45})` }}
        />
        <div className="eclipse-orb" />
      </div>

      {/* Strike Shockwave & Perimeter Yellow Edge-Lighting Surge */}
      {striking && (
        <div className="strike-overlay" aria-hidden="true">
          <div className="strike-impact-flash" />
          <div className="strike-shockwave" />
          <div className="strike-edge-perimeter" />
        </div>
      )}

      {/* Minimalist Floating Top Navigation */}
      <header className="cosmic-nav">
        <div className="cosmic-brand" onClick={() => setActiveInfoKey(null)}>
          <BrandLogo size={32} />
          <span className="brand-wordmark">
            <strong>SemanticCache</strong>
            <span>Engine</span>
          </span>
        </div>

        {/* Minimalist Right Actions: Theme Switcher + Single Glassy macOS Menu */}
        <div className="cosmic-nav-actions">
          <button
            type="button"
            className="cosmic-theme-pill"
            onClick={() => onToggleTheme?.()}
            title={
              theme === "dark"
                ? "Switch to White Golden Marble Light Theme"
                : "Switch to Obsidian Dark Theme"
            }
          >
            {theme === "dark" ? <Sun size={14} /> : <Moon size={14} />}
            <span>{theme === "dark" ? "White Marble" : "Obsidian"}</span>
          </button>

          <div
            className="cosmic-menu-anchor"
            onMouseEnter={() => setMenuOpen(true)}
            onMouseLeave={() => setMenuOpen(false)}
          >
          <button
            type="button"
            className={`cosmic-hamburger-btn ${menuOpen ? "open" : ""}`}
            onClick={() => setMenuOpen((v) => !v)}
            aria-label="Open menu and system info"
            aria-expanded={menuOpen}
          >
            {menuOpen ? <X size={17} /> : <Menu size={17} />}
          </button>

          {menuOpen && (
            <div className={`cosmic-glass-menu ${menuCompact ? "compact" : ""}`}>
              <div className="mac-titlebar mac-popover-bar">
                <div className="mac-lights">
                  <button
                    type="button"
                    className="mac-dot close"
                    title="Close menu"
                    onClick={() => setMenuOpen(false)}
                    aria-label="Close menu"
                  >
                    <X size={7} strokeWidth={3} />
                  </button>
                  <button
                    type="button"
                    className="mac-dot minimize"
                    title="Minimize menu (compact)"
                    onClick={() => setMenuCompact(true)}
                    aria-label="Minimize menu"
                  >
                    <Minimize2 size={7} strokeWidth={3} />
                  </button>
                  <button
                    type="button"
                    className="mac-dot maximize"
                    title="Expand full menu"
                    onClick={() => setMenuCompact(false)}
                    aria-label="Maximize menu"
                  >
                    <Maximize2 size={7} strokeWidth={3} />
                  </button>
                </div>
                <span className="mac-bar-label">System · Menu</span>
              </div>

              <div className="glass-menu-status">
                <span className={`cosmic-dot ${healthUp ? "up" : "down"}`} />
                <span>
                  {healthUp === null ? "Checking backend..." : healthUp ? "Engine Online" : "Backend Offline"}
                </span>
              </div>

              {!menuCompact && (
                <>
                  <div className="glass-menu-divider" />
                  <button type="button" onClick={() => openWindow("how-it-works")}>
                    <Layers size={14} /> How It Works
                  </button>
                  <button type="button" onClick={() => openWindow("dual-stage")}>
                    <ShieldCheck size={14} /> Dual-Stage Verification
                  </button>
                  <button type="button" onClick={() => openWindow("eviction")}>
                    <Cpu size={14} /> K-Tail Eviction Policy
                  </button>
                  <button type="button" onClick={() => openWindow("benchmarks")}>
                    <FileText size={14} /> Research Benchmarks
                  </button>
                </>
              )}

              <div className="glass-menu-divider" />

              <button
                type="button"
                onClick={() => onToggleTheme?.()}
              >
                {theme === "dark" ? <Sun size={14} /> : <Moon size={14} />}
                {theme === "dark" ? "White Marble Theme" : "Obsidian Dark Theme"}
              </button>

              <button type="button" className="glass-menu-accent" onClick={triggerLaunch}>
                <Terminal size={14} /> Open Query Console
              </button>

              {user ? (
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onLogout?.();
                  }}
                >
                  <LogOut size={14} /> Sign Out ({user.username})
                </button>
              ) : (
                <button
                  type="button"
                  onClick={() => {
                    setMenuOpen(false);
                    onOpenAuth?.();
                  }}
                >
                  <LogIn size={14} /> Sign In
                </button>
              )}
            </div>
          )}
        </div>
        </div>
      </header>

      {/* Clean Minimalist Center Hero Stage */}
      <main
        className="cosmic-hero"
        style={{
          opacity: heroFade,
          transform: `translateY(${heroLiftPx}px)`,
        }}
      >
        <div className="cosmic-hero-pill">
          <Zap size={13} />
          <span>23.46 ms p50 · 0.9738 ROC-AUC · 61× Faster Than LLM</span>
        </div>

        <h1 className="cosmic-display-title">Semantic Cache</h1>

        <p className="cosmic-subtitle">
          Eliminate redundant LLM token spend with in-process ONNX Dual-Verification and
          O(K) Semantic Density-Cost eviction. Achieve sub-25 ms semantic hits while
          blocking false-positive keyword traps in real time.
        </p>
      </main>

      {/* Pop-Up Glowing Gemini 4-Pointed Star (Launches Upward on Scroll) */}
      <div
        className={`gemini-star-carrier ${progress > 0.01 ? "is-moving" : ""} ${striking ? "is-struck" : ""}`}
        style={{
          top: `${starTopPercent}%`,
          transform: `translate(-50%, -50%) scale(${starScale})`,
        }}
        onClick={triggerLaunch}
        title="Scroll down or click to launch the star"
      >
        <div className="gemini-star-aura" />
        <svg className="gemini-star-svg" viewBox="0 0 64 64" fill="none" aria-hidden="true">
          <defs>
            <radialGradient id="geminiStarGrad" cx="50%" cy="50%" r="50%">
              {theme === "light" ? (
                <>
                  <stop offset="0%" stopColor="#fffbeb" />
                  <stop offset="40%" stopColor="#facc15" />
                  <stop offset="78%" stopColor="#ca8a04" />
                  <stop offset="100%" stopColor="#9a5b00" />
                </>
              ) : (
                <>
                  <stop offset="0%" stopColor="#ffffff" />
                  <stop offset="42%" stopColor="#fef9c3" />
                  <stop offset="80%" stopColor="#fde047" />
                  <stop offset="100%" stopColor="#facc15" stopOpacity="0.9" />
                </>
              )}
            </radialGradient>
          </defs>
          <path
            d="M32 2C34.2 19.8 44.2 29.8 62 32C44.2 34.2 34.2 44.2 32 62C29.8 44.2 19.8 34.2 2 32C19.8 29.8 29.8 19.8 32 2Z"
            fill="url(#geminiStarGrad)"
          />
        </svg>
      </div>

      {/* Bottom-Center Scroll Prompt */}
      <button
        type="button"
        className="cosmic-scroll-hint"
        onClick={triggerLaunch}
        style={{ opacity: Math.max(0, 1 - progress * 2.5) }}
      >
        <span>Scroll to launch</span>
        <ArrowDown size={13} />
      </button>

      {/* macOS Minimized Dock Pill */}
      {activeModal && windowState === "minimized" && (
        <div className="mac-dock-pill">
          <button
            type="button"
            className="mac-dock-restore"
            onClick={() => setWindowState("normal")}
          >
            <BrandLogo size={18} />
            <span>{activeModal.tab}</span>
          </button>
          <button
            type="button"
            className="mac-dock-close"
            onClick={() => setActiveInfoKey(null)}
            aria-label="Close minimized window"
          >
            <X size={12} />
          </button>
        </div>
      )}

      {/* macOS Architecture & Benchmarks Window */}
      {activeModal && windowState !== "minimized" && (
        <div
          className={`cosmic-info-backdrop ${windowState === "maximized" ? "is-max" : ""}`}
          onClick={() => setActiveInfoKey(null)}
        >
          <div
            className={`mac-window ${windowState === "maximized" ? "maximized" : ""}`}
            onClick={(e) => e.stopPropagation()}
          >
            <div
              className="mac-titlebar mac-window-bar"
              onDoubleClick={() =>
                setWindowState((s) => (s === "maximized" ? "normal" : "maximized"))
              }
            >
              <div className="mac-lights">
                <button
                  type="button"
                  className="mac-dot close"
                  title="Close"
                  onClick={() => setActiveInfoKey(null)}
                  aria-label="Close window"
                >
                  <X size={8} strokeWidth={3} />
                </button>
                <button
                  type="button"
                  className="mac-dot minimize"
                  title="Minimize to dock"
                  onClick={() => setWindowState("minimized")}
                  aria-label="Minimize window"
                >
                  <Minimize2 size={8} strokeWidth={3} />
                </button>
                <button
                  type="button"
                  className="mac-dot maximize"
                  title={windowState === "maximized" ? "Restore size" : "Maximize"}
                  onClick={() =>
                    setWindowState((s) => (s === "maximized" ? "normal" : "maximized"))
                  }
                  aria-label="Maximize or restore window"
                >
                  <Maximize2 size={8} strokeWidth={3} />
                </button>
              </div>

              <div className="mac-window-tabs">
                {Object.entries(NAV_MODAL_DATA).map(([k, item]) => (
                  <button
                    key={k}
                    type="button"
                    className={`mac-tab ${activeInfoKey === k ? "active" : ""}`}
                    onClick={() => setActiveInfoKey(k)}
                  >
                    {item.tab}
                  </button>
                ))}
              </div>
            </div>

            <div className="mac-window-body">
              <span className="cosmic-info-badge">
                {activeInfoKey === "how-it-works" && <Layers size={12} />}
                {activeInfoKey === "dual-stage" && <ShieldCheck size={12} />}
                {activeInfoKey === "eviction" && <Cpu size={12} />}
                {activeInfoKey === "benchmarks" && <FileText size={12} />}
                {activeModal.badge}
              </span>
              <h2>{activeModal.title}</h2>
              <p className="cosmic-info-summary">{activeModal.summary}</p>
              <ul className="cosmic-info-list">
                {activeModal.bullets.map((b) => (
                  <li key={b}>{b}</li>
                ))}
              </ul>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
