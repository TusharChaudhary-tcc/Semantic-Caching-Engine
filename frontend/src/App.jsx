import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import Lenis from "lenis";
import useEmblaCarousel from "embla-carousel-react";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import {
  Activity,
  ChevronLeft,
  ChevronRight,
  Home,
  Maximize2,
  Minimize2,
  Moon,
  PanelLeft,
  PanelRight,
  Plus,
  RefreshCw,
  Search,
  Send,
  ShieldCheck,
  Sparkles,
  Sun,
  Terminal,
  User,
} from "lucide-react";
import { authApi, cacheApi } from "./api/client";
import AuthModal from "./components/AuthModal";
import BrandLogo from "./components/BrandLogo";
import HomePage from "./components/HomePage";
import MetricsInspector from "./components/MetricsInspector";
import "./App.css";

const DEMO_PROMPTS = [
  {
    group: "Password & Security",
    title: "Password Reset",
    text: "How do I reset my password?",
  },
  {
    group: "Password & Security",
    title: "Forgot Password",
    text: "I forgot my password, how can I reset it?",
  },
  {
    group: "Password & Security",
    title: "Password Strength",
    text: "What is a good password strength?",
  },
  {
    group: "Nature & Science",
    title: "Bamboo Diet",
    text: "which animal eats bamboo a lot",
  },
  {
    group: "Nature & Science",
    title: "Giant Panda Diet",
    text: "what does giant panda eat",
  },
  {
    group: "General Knowledge",
    title: "Healthy Living",
    text: "Share 3 ways to stay healthy",
  },
  {
    group: "General Knowledge",
    title: "Atomic Structure",
    text: "What is an atom made of?",
  },
  {
    group: "General Knowledge",
    title: "Air Pollution",
    text: "How can we cut down air pollution?",
  },
];

const INTRO_SEEN_KEY = "sc_intro_seen";
const HARD_RELOAD_KEY = "sc_hard_reload";

function shouldSkipIntro() {
  try {
    if (window.sessionStorage.getItem(HARD_RELOAD_KEY) === "1") {
      window.sessionStorage.removeItem(HARD_RELOAD_KEY);
      return false;
    }
    return window.localStorage.getItem(INTRO_SEEN_KEY) === "true";
  } catch {
    return false;
  }
}

function markIntroSeen() {
  try {
    window.localStorage.setItem(INTRO_SEEN_KEY, "true");
  } catch {
    // Ignore storage quota / privacy errors
  }
}

const PIPELINE_STEPS = [
  "Generating 768-dim Gemini Embedding...",
  "Searching Vector Index (Stage 1)...",
  "Running ONNX Dual-Verification (Stage 2)...",
  "Routing to Upstream LLM (Groq / Gemini)...",
];

export default function App() {
  const [skipIntro] = useState(() => shouldSkipIntro());
  const [activeView, setActiveView] = useState(skipIntro ? "console" : "home"); // "home" | "console"
  const [desktopRevealed, setDesktopRevealed] = useState(skipIntro);
  const [edgeGlowActive, setEdgeGlowActive] = useState(false);

  // Detect hard refresh shortcuts (Ctrl+Shift+R, Cmd+Shift+R, Ctrl+F5, Shift+F5) so next boot replays the scroll intro
  useEffect(() => {
    const onKeyDown = (e) => {
      const key = e.key?.toLowerCase();
      const isHardReload =
        ((e.ctrlKey || e.metaKey) && e.shiftKey && key === "r") ||
        ((e.ctrlKey || e.shiftKey) && key === "f5");
      if (isHardReload) {
        try {
          window.sessionStorage.setItem(HARD_RELOAD_KEY, "1");
        } catch {
          // Ignore storage quota / privacy errors
        }
      }
    };
    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);
  const [theme, setTheme] = useState(() => {
    try {
      const saved = window.localStorage.getItem("sc_theme");
      return saved === "light" ? "light" : "dark";
    } catch {
      return "dark";
    }
  });

  useEffect(() => {
    document.documentElement.dataset.theme = theme;
    try {
      window.localStorage.setItem("sc_theme", theme);
    } catch {
      // Ignore storage quota / privacy errors
    }
  }, [theme]);

  const handleToggleTheme = useCallback(() => {
    setTheme((prev) => (prev === "dark" ? "light" : "dark"));
  }, []);

  // Clean, spacious opening: only Chat + Telemetry visible by default (toggle Left Dock & Prompts Drawer anytime)
  const [leftOpen, setLeftOpen] = useState(false);
  const [promptsOpen, setPromptsOpen] = useState(false);
  const [rightOpen, setRightOpen] = useState(true);
  const [activeNavTab, setActiveNavTab] = useState("console");

  const [promptFilter, setPromptFilter] = useState("");
  const [user, setUser] = useState(null);
  const [showAuthModal, setShowAuthModal] = useState(false);

  const [provider, setProvider] = useState("auto");
  const [promptInput, setPromptInput] = useState("");
  const [messages, setMessages] = useState([]);
  const [queryHistory, setQueryHistory] = useState([]);
  const [lastResponse, setLastResponse] = useState(null);
  const [loading, setLoading] = useState(false);
  const [pipelineStepIdx, setPipelineStepIdx] = useState(0);

  const [metrics, setMetrics] = useState({
    totalRequests: 0,
    cacheHits: 0,
    cacheMisses: 0,
    hitRate: 0,
    geminiGenerationCalls: 0,
    qdrantOperations: 0,
  });
  const [healthUp, setHealthUp] = useState(null);

  const messagesEndRef = useRef(null);
  const chatScrollRef = useRef(null);
  const chatContentRef = useRef(null);
  const promptsScrollRef = useRef(null);
  const promptsContentRef = useRef(null);
  const inspectorScrollRef = useRef(null);
  const inspectorContentRef = useRef(null);

  const [emblaRef, emblaApi] = useEmblaCarousel({
    loop: false,
    align: "start",
    dragFree: true,
  });

  // Lenis buttery smooth scroll across Chat, Prompts Drawer, and Telemetry Inspector
  useEffect(() => {
    const instances = [];
    const pairs = [
      [chatScrollRef.current, chatContentRef.current],
      [promptsScrollRef.current, promptsContentRef.current],
      [inspectorScrollRef.current, inspectorContentRef.current],
    ];

    for (const [wrapper, content] of pairs) {
      if (!wrapper || !content) continue;
      instances.push(
        new Lenis({
          wrapper,
          content,
          lerp: 0.11,
          smoothWheel: true,
        })
      );
    }

    if (instances.length === 0) return;

    let rafId = 0;
    const raf = (time) => {
      for (const l of instances) {
        l.raf(time);
      }
      rafId = requestAnimationFrame(raf);
    };
    rafId = requestAnimationFrame(raf);

    return () => {
      cancelAnimationFrame(rafId);
      for (const l of instances) {
        l.destroy();
      }
    };
  }, [desktopRevealed, activeView]);

  const refreshTelemetry = useCallback(async () => {
    try {
      const [m, h] = await Promise.allSettled([cacheApi.getMetrics(), cacheApi.getHealth()]);
      if (m.status === "fulfilled" && m.value) {
        setMetrics(m.value);
      }
      if (h.status === "fulfilled" && h.value) {
        setHealthUp(h.value.status === "UP");
      } else {
        setHealthUp(false);
      }
    } catch {
      setHealthUp(false);
    }
  }, []);

  useEffect(() => {
    authApi.silentRefresh().catch(() => {});
    refreshTelemetry();
    const interval = setInterval(refreshTelemetry, 15000);
    return () => clearInterval(interval);
  }, [refreshTelemetry]);

  // Auto-fade subtle edge lighting ~3.2s after star strike
  useEffect(() => {
    if (!desktopRevealed) {
      setEdgeGlowActive(false);
      return;
    }
    setEdgeGlowActive(true);
    const timer = setTimeout(() => {
      setEdgeGlowActive(false);
    }, 3200);
    return () => clearTimeout(timer);
  }, [desktopRevealed]);

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages, loading]);

  useEffect(() => {
    if (!loading) return;
    setPipelineStepIdx(0);
    const id = setInterval(() => {
      setPipelineStepIdx((prev) => (prev + 1) % PIPELINE_STEPS.length);
    }, 650);
    return () => clearInterval(id);
  }, [loading]);

  const handleStrikeStart = useCallback(() => {
    setDesktopRevealed(true);
  }, []);

  const handleLaunchConsole = useCallback(() => {
    markIntroSeen();
    setDesktopRevealed(true);
    setActiveView("console");
  }, []);

  const handleReturnHome = () => {
    setDesktopRevealed(false);
    setActiveView("home");
  };

  const handleNewSession = () => {
    setMessages([]);
    setLastResponse(null);
  };

  const handleToggleZen = () => {
    if (leftOpen || rightOpen || promptsOpen) {
      setLeftOpen(false);
      setPromptsOpen(false);
      setRightOpen(false);
    } else {
      setLeftOpen(true);
      setPromptsOpen(true);
      setRightOpen(true);
    }
  };

  const handleSend = async (overridePrompt = null) => {
    const query = (overridePrompt ?? promptInput).trim();
    if (!query || loading) return;

    setMessages((prev) => [...prev, { id: Date.now(), role: "user", text: query }]);
    if (!overridePrompt) setPromptInput("");
    setLoading(true);

    try {
      const res = await cacheApi.queryPrompt(query, provider);
      const entry = {
        id: Date.now() + 1,
        role: "assistant",
        text: res.answer,
        cacheHit: res.cacheHit,
        stage1Similarity: res.stage1Similarity,
        stage2CrossEncoderScore: res.stage2CrossEncoderScore,
        verificationStage: res.verificationStage,
        latencyMs: res.latencyMs,
        provider: res.provider,
      };
      setMessages((prev) => [...prev, entry]);
      setLastResponse(res);
      setQueryHistory((prev) => [
        ...prev,
        { id: entry.id, latencyMs: res.latencyMs ?? 0, cacheHit: Boolean(res.cacheHit) },
      ]);
      refreshTelemetry();
    } catch (err) {
      setMessages((prev) => [
        ...prev,
        {
          id: Date.now() + 1,
          role: "error",
          text: `Backend error: ${err.message}. Please try again in a moment.`,
        },
      ]);
    } finally {
      setLoading(false);
    }
  };

  const handleLogout = async () => {
    await authApi.logout();
    setUser(null);
  };

  const filteredPrompts = useMemo(() => {
    const q = promptFilter.trim().toLowerCase();
    if (!q) return DEMO_PROMPTS;
    return DEMO_PROMPTS.filter(
      (p) => p.title.toLowerCase().includes(q) || p.text.toLowerCase().includes(q)
    );
  }, [promptFilter]);

  const hitRatePct = Math.round((metrics.hitRate || 0) * 100);

  return (
    <>
      {activeView === "home" && (
        <HomePage
          onStrikeStart={handleStrikeStart}
          onLaunchConsole={handleLaunchConsole}
          onOpenAuth={() => setShowAuthModal(true)}
          user={user}
          onLogout={handleLogout}
          healthUp={healthUp}
          theme={theme}
          onToggleTheme={handleToggleTheme}
        />
      )}

      {/* Always mounted underneath so star strike dissolves instantly with zero black void */}
      <div
        data-theme={theme}
        className={`vision-desktop theme-${theme} ${
          desktopRevealed ? "desktop-active" : "desktop-standby"
        } ${edgeGlowActive ? "edge-lit" : "edge-faded"}`}
        aria-hidden={activeView === "home" && !desktopRevealed}
      >
        {/* Glowing Obsidian & Yellowish Spatial Wallpaper */}
        <div className="vision-wallpaper" aria-hidden="true">
          <div className="wp-orb wp-orb-1" />
          <div className="wp-orb wp-orb-2" />
          <div className="wp-orb wp-orb-3" />
          <div className="wp-silk-wave" />
          <div className="wp-grid" />
        </div>

        {/* Ultra-Subtle Post-Strike Edge Glow (Dissolves smoothly after ~3.2s) */}
        <div className="dashboard-edge-light" aria-hidden="true">
          <span className="edge-corner tl" />
          <span className="edge-corner tr" />
          <span className="edge-corner bl" />
          <span className="edge-corner br" />
        </div>

        {/* Clean Editorial Top Header */}
        <header className="vision-topbar">
          <div className="topbar-left">
            <button
              type="button"
              className={`vision-icon-btn ${leftOpen ? "active" : ""}`}
              onClick={() => setLeftOpen((v) => !v)}
              title="Toggle Navigation Sidebar"
            >
              <PanelLeft size={15} />
            </button>
            <button
              type="button"
              className={`vision-icon-btn ${promptsOpen ? "active" : ""}`}
              onClick={() => setPromptsOpen((v) => !v)}
              title="Toggle Test Prompts"
            >
              {promptsOpen ? <ChevronLeft size={15} /> : <ChevronRight size={15} />}
            </button>

            <div className="topbar-title-stage" onClick={handleReturnHome}>
              <BrandLogo size={24} />
              <div className="topbar-title-copy">
                <h1>SemanticCache Engine</h1>
                <span>Two-Stage ONNX Gateway</span>
              </div>
            </div>
          </div>

          <div className="topbar-right">
            <div
              className={`status-indicator ${healthUp ? "up" : healthUp === false ? "down" : ""}`}
              title="Backend API Status"
            >
              <span className="status-indicator-dot" />
              <span>{healthUp === null ? "Checking" : healthUp ? "Engine Active" : "Standby"}</span>
            </div>

            <button
              type="button"
              className="vision-text-btn theme-toggle-btn"
              onClick={handleToggleTheme}
              title={
                theme === "dark"
                  ? "Switch to White Golden Marble Light Theme"
                  : "Switch to Obsidian Dark Theme"
              }
            >
              {theme === "dark" ? <Sun size={13} /> : <Moon size={13} />}
              <span>{theme === "dark" ? "Marble" : "Obsidian"}</span>
            </button>

            <button
              type="button"
              className="vision-text-btn"
              onClick={handleReturnHome}
              title="Return to Homepage"
            >
              <Home size={13} /> Home
            </button>

            <button
              type="button"
              className="vision-icon-btn"
              onClick={handleToggleZen}
              title={leftOpen || promptsOpen || rightOpen ? "Focus Mode" : "Restore Panels"}
            >
              {leftOpen || promptsOpen || rightOpen ? (
                <Maximize2 size={13} />
              ) : (
                <Minimize2 size={13} />
              )}
            </button>

            <button
              type="button"
              className="vision-icon-btn"
              onClick={refreshTelemetry}
              title="Refresh telemetry"
            >
              <RefreshCw size={13} />
            </button>

            <button
              type="button"
              className={`vision-icon-btn ${rightOpen ? "active" : ""}`}
              onClick={() => setRightOpen((v) => !v)}
              title="Toggle Telemetry Panel"
            >
              <PanelRight size={15} />
            </button>
          </div>
        </header>

        {/* 3 Floating Spatial Glass Windows */}
        <main className="vision-workspace">
          {/* WINDOW 1: Left Floating Navigation Dock */}
          <aside
            className={`vision-glass vision-left-dock ${
              leftOpen ? "pane-visible" : "pane-dissolved"
            }`}
          >
            <div className="dock-brand-row">
              <div className="dock-brand-left">
                <BrandLogo size={26} />
                <span>SemanticCache</span>
              </div>
              <button
                type="button"
                className="vision-icon-btn subtle"
                onClick={() => setLeftOpen(false)}
                title="Hide sidebar"
              >
                <ChevronLeft size={14} />
              </button>
            </div>

            <button type="button" className="vision-new-btn" onClick={handleNewSession}>
              <Plus size={14} /> New Session
            </button>

            <div className="dock-section-label">MAIN MENU</div>
            <div className="dock-menu">
              <button type="button" className="dock-item" onClick={handleReturnHome}>
                <Home size={14} /> Star Homepage
              </button>
              <button
                type="button"
                className={`dock-item ${activeNavTab === "console" ? "active" : ""}`}
                onClick={() => setActiveNavTab("console")}
              >
                <Terminal size={14} /> Query Console
              </button>
              <button
                type="button"
                className={`dock-item ${promptsOpen ? "active" : ""}`}
                onClick={() => {
                  setActiveNavTab("prompts");
                  setPromptsOpen((v) => !v);
                }}
              >
                <Sparkles size={14} /> Quick Prompts
              </button>
              <button
                type="button"
                className={`dock-item ${rightOpen ? "active" : ""}`}
                onClick={() => setRightOpen((v) => !v)}
              >
                <Activity size={14} /> Live Telemetry
              </button>
            </div>

            <div className="dock-spacer" />

            <div className="dock-promo-card">
              <span className="dock-promo-pill">
                <ShieldCheck size={12} /> Dual-Stage ONNX
              </span>
              <strong>Gate Pipeline Active</strong>
              <p>Stage-1 ≥ 0.75 · Query ≥ 0.85 · Answer ≥ 0.90 · K-Tail 100</p>
              <button
                type="button"
                className="dock-promo-btn"
                onClick={() => setRightOpen(true)}
              >
                Inspect Metrics
              </button>
            </div>

            <button
              type="button"
              className="dock-user-row"
              onClick={() => (user ? handleLogout() : setShowAuthModal(true))}
            >
              <span className="dock-avatar">
                <User size={14} />
              </span>
              <span className="dock-user-info">
                <strong>{user ? user.username : "Guest Researcher"}</strong>
                <span>{user ? "Click to Sign Out" : "Sign In · JWT Auth"}</span>
              </span>
            </button>
          </aside>

          {/* WINDOW 2: Center Split Spatial Console */}
          <section className="vision-glass vision-center-window">
            <div
              className={`center-prompts-col ${
                promptsOpen ? "col-visible" : "col-dissolved"
              }`}
            >
              <div className="col-header">
                <span>Test Prompts</span>
                <button
                  type="button"
                  className="vision-icon-btn subtle"
                  onClick={handleNewSession}
                  title="Clear conversation"
                >
                  <Plus size={14} />
                </button>
              </div>

              <div className="col-search-box">
                <Search size={13} />
                <input
                  type="text"
                  placeholder="Search prompts..."
                  value={promptFilter}
                  onChange={(e) => setPromptFilter(e.target.value)}
                />
              </div>

              <div className="col-prompts-scroll" ref={promptsScrollRef}>
                <div ref={promptsContentRef}>
                  {["Password & Security", "Nature & Science", "General Knowledge"].map((group) => {
                    const items = filteredPrompts.filter((p) => p.group === group);
                    if (items.length === 0) return null;
                    return (
                      <div key={group} className="prompt-group-block">
                        <div className="prompt-group-pill">{group}</div>
                        {items.map((item) => (
                          <button
                            key={item.text}
                            type="button"
                            className="prompt-list-item"
                            onClick={() => handleSend(item.text)}
                            disabled={loading}
                          >
                            <div className="prompt-item-top">
                              <strong>{item.title}</strong>
                            </div>
                            <p>{item.text}</p>
                          </button>
                        ))}
                      </div>
                    );
                  })}
                </div>
              </div>
            </div>

            {/* Inner Right Chat Column */}
            <div className="center-chat-col">
              <div className="chat-top-stage">
                <div className="chat-identity">
                  <BrandLogo size={38} />
                  <div>
                    <h2>SemanticCache Engine</h2>
                    <span>Query-Equivalence + Answer-Entailment Gateway</span>
                  </div>
                </div>

                <div className="provider-pills" role="group" aria-label="LLM Provider">
                  {[
                    { id: "auto", label: "Auto" },
                    { id: "groq", label: "Groq" },
                    { id: "gemini", label: "Gemini" },
                  ].map((p) => (
                    <button
                      key={p.id}
                      type="button"
                      className={`provider-pill ${provider === p.id ? "active" : ""}`}
                      onClick={() => setProvider(p.id)}
                    >
                      {p.label}
                    </button>
                  ))}
                </div>
              </div>

              <div className="chat-messages" ref={chatScrollRef}>
                <div className="chat-messages-inner" ref={chatContentRef}>
                  {messages.length === 0 ? (
                    <div className="empty-state">
                      <h3>Spatial Semantic Console Ready</h3>
                      <p>
                        Pick a prompt from the carousel below or type any query. Responses
                        render with full Markdown formatting and sub-25 ms cache telemetry.
                      </p>
                    </div>
                  ) : (
                    messages.map((msg) => (
                      <div key={msg.id} className={`msg-row ${msg.role} vision-bubble-in`}>
                        {msg.role === "assistant" && (
                          <div className="msg-author-head">
                            <BrandLogo size={18} />
                            <strong>SemanticCache</strong>
                            <span className="msg-model-chip">{msg.provider || "cache"}</span>
                          </div>
                        )}

                        {msg.role === "assistant" ? (
                          <div className="msg-bubble msg-markdown">
                            <ReactMarkdown remarkPlugins={[remarkGfm]}>
                              {msg.text}
                            </ReactMarkdown>
                          </div>
                        ) : (
                          <div className="msg-bubble">{msg.text}</div>
                        )}

                        {msg.role === "assistant" && (
                          <div className="subtle-telemetry">
                            <span
                              className={`subtle-dot ${
                                msg.cacheHit
                                  ? "hit"
                                  : msg.verificationStage === "CROSS_ENCODER_REJECTED"
                                  ? "rejected"
                                  : "miss"
                              }`}
                            />
                            <span>
                              {msg.cacheHit
                                ? msg.verificationStage === "ANSWER_ENTAILMENT_VERIFIED"
                                  ? "Cache hit · Answer-entailed"
                                  : msg.verificationStage === "REQUEST_COALESCED"
                                  ? "Cache hit · Coalesced"
                                  : "Cache hit"
                                : msg.verificationStage === "CROSS_ENCODER_REJECTED"
                                ? "Cross-encoder rejected → LLM"
                                : "Sent to LLM"}
                            </span>
                            {msg.latencyMs != null && <span>· {msg.latencyMs} ms</span>}
                            {typeof msg.stage1Similarity === "number" && (
                              <span>· S1 {(msg.stage1Similarity * 100).toFixed(1)}%</span>
                            )}
                            {typeof msg.stage2CrossEncoderScore === "number" && (
                              <span>· S2 {(msg.stage2CrossEncoderScore * 100).toFixed(1)}%</span>
                            )}
                          </div>
                        )}
                      </div>
                    ))
                  )}

                  {loading && (
                    <div className="pipeline-loader vision-bubble-in">
                      <span className="pulse-dot" />
                      {PIPELINE_STEPS[pipelineStepIdx]}
                    </div>
                  )}
                  <div ref={messagesEndRef} />
                </div>
              </div>

              {/* Embla Quick-Prompt Carousel Strip above Composer */}
              <div className="embla-strip">
                <button
                  type="button"
                  className="vision-icon-btn subtle"
                  onClick={() => emblaApi?.scrollPrev()}
                  aria-label="Previous prompt"
                >
                  <ChevronLeft size={14} />
                </button>
                <div className="embla-viewport" ref={emblaRef}>
                  <div className="embla-track">
                    {DEMO_PROMPTS.map((item) => (
                      <button
                        key={item.text}
                        type="button"
                        className="embla-chip"
                        onClick={() => handleSend(item.text)}
                        disabled={loading}
                      >
                        <span>{item.text}</span>
                      </button>
                    ))}
                  </div>
                </div>
                <button
                  type="button"
                  className="vision-icon-btn subtle"
                  onClick={() => emblaApi?.scrollNext()}
                  aria-label="Next prompt"
                >
                  <ChevronRight size={14} />
                </button>
              </div>

              <form
                className="chat-composer"
                onSubmit={(e) => {
                  e.preventDefault();
                  handleSend();
                }}
              >
                <input
                  type="text"
                  placeholder="Ask SemanticCache-LLM..."
                  value={promptInput}
                  onChange={(e) => setPromptInput(e.target.value)}
                  disabled={loading}
                />
                <button
                  type="submit"
                  className="vision-send-btn"
                  disabled={loading || !promptInput.trim()}
                  aria-label="Send query"
                >
                  <Send size={15} />
                </button>
              </form>
            </div>
          </section>

          {/* WINDOW 3: Right Floating Glass Telemetry & Graphs Window */}
          <aside
            className={`vision-glass vision-right-dock ${
              rightOpen ? "pane-visible" : "pane-dissolved"
            }`}
          >
            <div className="right-profile-head">
              <div className="right-profile-left">
                <BrandLogo size={32} />
                <div>
                  <strong>Live Engine Stats</strong>
                  <span>{hitRatePct}% Hit Ratio</span>
                </div>
              </div>
              <button
                type="button"
                className="vision-icon-btn subtle"
                onClick={() => setRightOpen(false)}
                title="Hide telemetry window"
              >
                <ChevronRight size={14} />
              </button>
            </div>

            <div className="right-stat-chips">
              <span className="stat-chip">
                Hits <strong>{metrics.cacheHits || 0}</strong>
              </span>
              <span className="stat-chip">
                Misses <strong>{metrics.cacheMisses || 0}</strong>
              </span>
              <span className="stat-chip accent">
                Total <strong>{metrics.totalRequests || 0}</strong>
              </span>
            </div>

            <div className="right-inspector-scroll" ref={inspectorScrollRef}>
              <div ref={inspectorContentRef}>
                <MetricsInspector
                  metrics={metrics}
                  queryHistory={queryHistory}
                  lastResponse={lastResponse}
                  theme={theme}
                />
              </div>
            </div>
          </aside>
        </main>
      </div>

      {showAuthModal && (
        <AuthModal
          onClose={() => setShowAuthModal(false)}
          onSuccess={(u) => setUser(u)}
        />
      )}
    </>
  );
}
