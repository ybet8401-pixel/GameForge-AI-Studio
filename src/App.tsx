import React, { useEffect, useState } from 'react';
import {
  Activity,
  Cpu,
  Download,
  FolderCode,
  Gamepad2,
  Hammer,
  History,
  Menu,
  Play,
  Settings,
  Sparkles,
  Wrench,
  X,
} from 'lucide-react';
import type {
  BuildPreflightResult,
  EngineId,
  GameEngineRelease,
  Locale,
  ScreenId,
  WorkspaceProject,
} from './types/studio';
import { SCREEN_LABELS, t } from './lib/i18n';
import { BrandLogo } from './components/BrandLogo';
import {
  DownloadModelScreen,
  EngineSelectionScreen,
  EnvironmentSetupScreen,
  WelcomeScreen,
} from './components/OnboardingScreens';
import {
  ApkDownloadScreen,
  BuildConsoleScreen,
  GameStudioScreen,
  LiveAgentMonitorState,
  LiveProgressScreen,
  ProjectExplorerScreen,
  ProjectHistoryScreen,
  SettingsScreen,
} from './components/StudioScreens';
import { GamePreview3D } from './components/GamePreview3D';

const INITIAL_AGENT_STATE: LiveAgentMonitorState = {
  running: false,
  stage: 'prompt_analysis',
  percent: 0,
  prompt: '',
  logs: [],
  files: [],
  validation: null,
  error: null,
};

export default function App() {
  const [locale, setLocale] = useState<Locale>('ar');
  const [screen, setScreen] = useState<ScreenId>(() => {
    if (typeof window !== 'undefined') {
      const params = new URLSearchParams(window.location.search);
      if (params.get('autostart') === '1') return 'game_studio';
    }
    return 'welcome';
  });

  const [mobileNavOpen, setMobileNavOpen] = useState(false);
  const [envInfo, setEnvInfo] = useState({
    modelVerified: false,
    godotVersion: '',
    godotReady: false,
    setupCompleted: false,
    storageBytes: 0,
    totalRamMb: 0,
    freeRamMb: 0,
    projectCount: 0,
  });

  const [engines, setEngines] = useState<GameEngineRelease[]>([]);
  const [loadingEngines, setLoadingEngines] = useState(false);
  const [selectedEngine, setSelectedEngine] = useState<EngineId>('godot');

  const [projects, setProjects] = useState<WorkspaceProject[]>([]);
  const [activeProject, setActiveProject] = useState<WorkspaceProject | null>(null);

  const [agentState, setAgentState] = useState<LiveAgentMonitorState>(INITIAL_AGENT_STATE);
  const [modifying, setModifying] = useState(false);
  const [building, setBuilding] = useState(false);
  const [buildResult, setBuildResult] = useState<BuildPreflightResult | null>(null);
  const [restoringId, setRestoringId] = useState<string | null>(null);

  // Sync HTML lang/dir when language toggles
  useEffect(() => {
    document.documentElement.lang = locale;
    document.documentElement.dir = locale === 'ar' ? 'rtl' : 'ltr';
  }, [locale]);

  const hydrateState = async () => {
    try {
      const [envResp, projResp] = await Promise.all([
        fetch('/api/env/state'),
        fetch('/api/projects'),
      ]);
      if (envResp.ok) {
        const e = await envResp.json();
        setEnvInfo(e);
        // If user already completed environment setup previously and didn't force welcome, restore straight to studio
        const params = new URLSearchParams(window.location.search);
        if (e.setupCompleted && params.get('welcome') !== '1' && screen === 'welcome') {
          setScreen('game_studio');
        }
      }
      if (projResp.ok) {
        const p = await projResp.json();
        const list = (p.projects || []) as WorkspaceProject[];
        setProjects(list);
        if (list.length > 0 && !activeProject) {
          setActiveProject(list[0]);
        }
      }
    } catch {
      // Ignore transient boot error
    }
  };

  const discoverEngines = async () => {
    setLoadingEngines(true);
    try {
      const resp = await fetch('/api/engines/discover');
      if (resp.ok) {
        const data = await resp.json();
        setEngines(data.engines || []);
      }
    } finally {
      setLoadingEngines(false);
    }
  };

  useEffect(() => {
    hydrateState();
  }, []);

  useEffect(() => {
    if (
      (screen === 'engine_selection' || screen === 'environment_setup') &&
      engines.length === 0 &&
      !loadingEngines
    ) {
      discoverEngines();
    }
  }, [screen]);

  const godotEngine = engines.find((e) => e.id === 'godot');

  // Real 7-Stage Coding Agent Generator (SSE Stream)
  const handleGenerateGame = async (prompt: string) => {
    setScreen('live_progress');
    setBuildResult(null);
    setAgentState({
      running: true,
      stage: 'prompt_analysis',
      percent: 5,
      prompt,
      logs: [`[Agent] Starting 7-stage Godot 4 project generation...`],
      files: [],
      validation: null,
      error: null,
    });

    try {
      const response = await fetch('/api/agent/generate', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          prompt,
          engineVersion: envInfo.godotVersion || godotEngine?.stableVersion || '4.3-stable',
        }),
      });

      if (!response.ok || !response.body) {
        const errData = await response.json().catch(() => ({ error: `HTTP ${response.status}` }));
        throw new Error(errData.error || `HTTP ${response.status}`);
      }

      const reader = response.body.getReader();
      const decoder = new TextDecoder();
      let buffer = '';

      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const frames = buffer.split('\n\n');
        buffer = frames.pop() || '';

        for (const frame of frames) {
          const eventMatch = frame.match(/^event:\s*(.+)$/m);
          const dataMatch = frame.match(/^data:\s*(.+)$/m);
          if (!eventMatch || !dataMatch) continue;
          const eventName = eventMatch[1].trim();
          const payload = JSON.parse(dataMatch[1]);

          if (eventName === 'stage') {
            setAgentState((prev) => ({
              ...prev,
              stage: payload.stage,
              percent: payload.percent,
              logs: [...prev.logs, `[${payload.stage}] ${payload.log}`],
            }));
          } else if (eventName === 'analysis') {
            setAgentState((prev) => ({
              ...prev,
              logs: [
                ...prev.logs,
                `[Spec] Title="${payload.spec?.title}" Genre=${payload.spec?.genre} Systems=${(payload.systems || []).join(', ')}`,
              ],
            }));
          } else if (eventName === 'file') {
            setAgentState((prev) => {
              const existingIdx = prev.files.findIndex((f) => f.path === payload.path);
              const nextEntry = {
                path: payload.path,
                status: payload.status,
                sizeBytes: payload.sizeBytes,
                updatedAt: new Date().toISOString(),
              };
              const nextFiles =
                existingIdx >= 0
                  ? prev.files.map((f, idx) => (idx === existingIdx ? nextEntry : f))
                  : [...prev.files, nextEntry];
              return { ...prev, files: nextFiles };
            });
          } else if (eventName === 'validation') {
            setAgentState((prev) => ({
              ...prev,
              validation: payload,
              logs: [
                ...prev.logs,
                `[Tests] Checked ${payload.checkedFiles} files -> ${payload.passed ? 'PASSED' : `${payload.errors.length} error(s)`}`,
              ],
            }));
          } else if (eventName === 'complete') {
            const proj = payload.project as WorkspaceProject;
            setActiveProject(proj);
            setProjects((prev) => [proj, ...prev.filter((p) => p.id !== proj.id)]);
            setAgentState((prev) => ({
              ...prev,
              running: false,
              stage: 'final_build',
              percent: 100,
              files: proj.files,
              validation: proj.validation,
              logs: [...prev.logs, `[Done] Persisted "${proj.name}" (${proj.files.length} files) to local workspace.`],
            }));
            hydrateState();
          } else if (eventName === 'error') {
            setAgentState((prev) => ({
              ...prev,
              running: false,
              error: payload.message || 'Generation failed',
              logs: [...prev.logs, `[Error] ${payload.message}`],
            }));
          }
        }
      }
    } catch (err) {
      setAgentState((prev) => ({
        ...prev,
        running: false,
        error: err instanceof Error ? err.message : 'Generation error',
      }));
    }
  };

  // Real Incremental Prompt Modification
  const handleModifyGame = async (modPrompt: string) => {
    if (!activeProject) return;
    setModifying(true);
    try {
      const resp = await fetch('/api/agent/modify', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ projectId: activeProject.id, prompt: modPrompt }),
      });
      const data = await resp.json();
      if (!resp.ok) {
        throw new Error(data.error || `HTTP ${resp.status}`);
      }
      const updated = data.project as WorkspaceProject;
      setActiveProject(updated);
      setProjects((prev) => [updated, ...prev.filter((p) => p.id !== updated.id)]);
    } finally {
      setModifying(false);
    }
  };

  // Real Build Pre-flight & APK Export Packaging
  const handleRunBuild = async () => {
    if (!activeProject) return;
    setBuilding(true);
    try {
      const resp = await fetch(`/api/projects/${activeProject.id}/build-preflight`, {
        method: 'POST',
      });
      const data = await resp.json();
      if (resp.ok) {
        setBuildResult(data as BuildPreflightResult);
      }
    } finally {
      setBuilding(false);
    }
  };

  // Real Version History Rollback
  const handleRestoreVersion = async (versionId: string) => {
    if (!activeProject) return;
    setRestoringId(versionId);
    try {
      const resp = await fetch(`/api/projects/${activeProject.id}/history/${versionId}/restore`, {
        method: 'POST',
      });
      if (resp.ok) {
        const data = await resp.json();
        const restored = data.project as WorkspaceProject;
        setActiveProject(restored);
        setProjects((prev) => [restored, ...prev.filter((p) => p.id !== restored.id)]);
      }
    } finally {
      setRestoringId(null);
    }
  };

  const handleResetEnvironment = async () => {
    await fetch('/api/env/reset', { method: 'POST' });
    setEnvInfo((prev) => ({
      ...prev,
      modelVerified: false,
      godotReady: false,
      setupCompleted: false,
    }));
    setScreen('welcome');
  };

  // Screen 1 (Welcome) renders completely clean with ZERO complex controls (Section 1 requirement!)
  if (screen === 'welcome') {
    return (
      <WelcomeScreen
        locale={locale}
        onStartSetup={() => setScreen('download_model')}
      />
    );
  }

  // Onboarding wizard steps (Screens 2, 3, 4) show a clean minimal header focused on environment setup
  const isOnboardingStep =
    screen === 'download_model' || screen === 'engine_selection' || screen === 'environment_setup';

  if (isOnboardingStep) {
    return (
      <div className="min-h-screen bg-[#F8FAFC] flex flex-col">
        <header className="bg-white border-b border-slate-200 px-6 py-3.5 flex items-center justify-between gap-6">
          <BrandLogo size={32} />
          <nav aria-label="Setup Steps" className="hidden md:flex items-center gap-6 text-xs font-semibold">
            <button
              type="button"
              onClick={() => setScreen('download_model')}
              className={`cursor-pointer whitespace-nowrap ${
                screen === 'download_model' ? 'text-[#EA580C]' : 'text-slate-500 hover:text-slate-900'
              }`}
            >
              1. {SCREEN_LABELS.download_model[locale]}
            </button>
            <button
              type="button"
              onClick={() => setScreen('engine_selection')}
              className={`cursor-pointer whitespace-nowrap ${
                screen === 'engine_selection' ? 'text-[#EA580C]' : 'text-slate-500 hover:text-slate-900'
              }`}
            >
              2. {SCREEN_LABELS.engine_selection[locale]}
            </button>
            <button
              type="button"
              onClick={() => setScreen('environment_setup')}
              className={`cursor-pointer whitespace-nowrap ${
                screen === 'environment_setup' ? 'text-[#EA580C]' : 'text-slate-500 hover:text-slate-900'
              }`}
            >
              3. {SCREEN_LABELS.environment_setup[locale]}
            </button>
          </nav>
          <button
            type="button"
            onClick={() => setLocale((l) => (l === 'ar' ? 'en' : 'ar'))}
            className="px-3 py-1.5 rounded-lg border border-slate-200 text-xs font-semibold text-slate-700 hover:bg-slate-50 cursor-pointer whitespace-nowrap shrink-0"
          >
            {locale === 'ar' ? 'EN' : 'العربية'}
          </button>
        </header>

        <main className="flex-1">
          {screen === 'download_model' && (
            <DownloadModelScreen
              locale={locale}
              modelVerified={envInfo.modelVerified}
              onModelReady={() => {
                setEnvInfo((prev) => ({ ...prev, modelVerified: true }));
                setScreen('engine_selection');
              }}
            />
          )}
          {screen === 'engine_selection' && (
            <EngineSelectionScreen
              locale={locale}
              selectedEngine={selectedEngine}
              engines={engines}
              loadingEngines={loadingEngines}
              onRefreshEngines={discoverEngines}
              onSelectEngine={setSelectedEngine}
              onContinueToSetup={() => setScreen('environment_setup')}
            />
          )}
          {screen === 'environment_setup' && (
            <EnvironmentSetupScreen
              locale={locale}
              godotEngine={godotEngine}
              godotReady={envInfo.godotReady}
              onSetupComplete={(ver) => {
                setEnvInfo((prev) => ({
                  ...prev,
                  godotVersion: ver,
                  godotReady: true,
                  setupCompleted: true,
                }));
                setScreen('game_studio');
              }}
            />
          )}
        </main>
      </div>
    );
  }

  // Main IDE Studio Shell (Screens 5–12 + direct links to Setup Screens 2–4)
  const navItems: Array<{ id: ScreenId; icon: React.ComponentType<{ className?: string }> }> = [
    { id: 'game_studio', icon: Sparkles },
    { id: 'live_progress', icon: Activity },
    { id: 'project_explorer', icon: FolderCode },
    { id: 'game_preview', icon: Gamepad2 },
    { id: 'build_console', icon: Hammer },
    { id: 'apk_download', icon: Download },
    { id: 'project_history', icon: History },
    { id: 'settings', icon: Settings },
  ];

  const envLinks: Array<{ id: ScreenId; icon: React.ComponentType<{ className?: string }> }> = [
    { id: 'download_model', icon: Cpu },
    { id: 'engine_selection', icon: Wrench },
  ];

  return (
    <div className="min-h-screen bg-[#F8FAFC] flex flex-col lg:flex-row">
      {/* Left/Right Studio Navigation Sidebar */}
      <aside className="hidden lg:flex lg:w-64 lg:shrink-0 bg-white border-e border-slate-200 flex-col">
        <div className="px-5 py-4 border-b border-slate-200">
          <BrandLogo size={32} />
        </div>

        <nav aria-label="Studio Workspace Navigation" className="flex-1 p-3 space-y-1 overflow-y-auto">
          {navItems.map(({ id, icon: Icon }) => {
            const active = screen === id;
            return (
              <button
                key={id}
                type="button"
                onClick={() => setScreen(id)}
                className={`w-full flex items-center gap-3 px-3.5 py-2.5 rounded-lg text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap ${
                  active
                    ? 'bg-[#EA580C]/10 text-[#C2410C]'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`}
              >
                <Icon className="w-4 h-4 shrink-0" />
                <span className="truncate">{SCREEN_LABELS[id][locale]}</span>
              </button>
            );
          })}

          <div className="pt-4 mt-4 border-t border-slate-100">
            <div className="px-3.5 pb-1.5 text-[11px] font-semibold text-slate-400">
              {t(locale, 'بيئة التطوير', 'Environment')}
            </div>
            {envLinks.map(({ id, icon: Icon }) => (
              <button
                key={id}
                type="button"
                onClick={() => setScreen(id)}
                className="w-full flex items-center gap-3 px-3.5 py-2 rounded-lg text-xs font-medium text-slate-500 hover:bg-slate-100 hover:text-slate-900 cursor-pointer whitespace-nowrap"
              >
                <Icon className="w-4 h-4 shrink-0" />
                <span className="truncate">{SCREEN_LABELS[id][locale]}</span>
              </button>
            ))}
          </div>
        </nav>

        {activeProject && (
          <div className="p-4 border-t border-slate-200 bg-[#F8FAFC] text-xs">
            <div className="text-slate-400 mb-0.5">{t(locale, 'المشروع النشط', 'Active Project')}</div>
            <div className="font-display font-bold text-slate-900 truncate">{activeProject.name}</div>
            <div className="font-mono text-[11px] text-slate-500 mt-0.5 tabular-nums" dir="ltr">
              {activeProject.files.length} files · v{activeProject.history.length}
            </div>
          </div>
        )}
      </aside>

      {/* Main Content Area */}
      <div className="flex-1 min-w-0 flex flex-col">
        {/* Clean Contextual Top Bar */}
        <header className="bg-white border-b border-slate-200 px-4 sm:px-6 py-3 flex items-center justify-between gap-4">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              aria-label="Toggle Menu"
              onClick={() => setMobileNavOpen((o) => !o)}
              className="lg:hidden p-2 rounded-lg border border-slate-200 text-slate-700 cursor-pointer"
            >
              {mobileNavOpen ? <X className="w-4 h-4" /> : <Menu className="w-4 h-4" />}
            </button>
            <div className="text-xs sm:text-sm text-slate-500 truncate flex items-center gap-2">
              <bdi className="font-display font-bold text-slate-900">
                {SCREEN_LABELS[screen][locale]}
              </bdi>
              {activeProject && (
                <>
                  <span className="text-slate-300" aria-hidden="true">/</span>
                  <bdi className="text-slate-600 truncate">{activeProject.name}</bdi>
                </>
              )}
            </div>
          </div>

          <div className="flex items-center gap-2.5 shrink-0">
            {activeProject && screen !== 'game_preview' && (
              <button
                type="button"
                onClick={() => setScreen('game_preview')}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-xs font-semibold cursor-pointer whitespace-nowrap"
              >
                <Play className="w-3.5 h-3.5" />
                <span>{t(locale, 'معاينة', 'Preview')}</span>
              </button>
            )}
            <button
              type="button"
              onClick={() => setScreen('build_console')}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-xs font-semibold cursor-pointer whitespace-nowrap"
            >
              <Hammer className="w-3.5 h-3.5" />
              <span>{t(locale, 'بناء APK', 'Build APK')}</span>
            </button>
          </div>
        </header>

        {/* Mobile Drawer Navigation */}
        {mobileNavOpen && (
          <nav className="lg:hidden bg-white border-b border-slate-200 px-4 py-3 grid grid-cols-2 gap-1.5">
            {navItems.map(({ id, icon: Icon }) => (
              <button
                key={id}
                type="button"
                onClick={() => {
                  setScreen(id);
                  setMobileNavOpen(false);
                }}
                className={`flex items-center gap-2 px-3 py-2 rounded-lg text-xs font-semibold cursor-pointer ${
                  screen === id ? 'bg-[#EA580C]/10 text-[#C2410C]' : 'text-slate-600'
                }`}
              >
                <Icon className="w-4 h-4 shrink-0" />
                <span className="truncate">{SCREEN_LABELS[id][locale]}</span>
              </button>
            ))}
          </nav>
        )}

        {/* Active Screen Viewport */}
        <main className="flex-1 overflow-y-auto">
          {screen === 'game_studio' && (
            <GameStudioScreen
              locale={locale}
              godotVersion={envInfo.godotVersion || godotEngine?.stableVersion || '4.3-stable'}
              projects={projects}
              activeProjectId={activeProject?.id || null}
              isGenerating={agentState.running}
              onGenerateGame={handleGenerateGame}
              onOpenProject={(proj) => {
                setActiveProject(proj);
                setScreen('project_explorer');
              }}
            />
          )}

          {screen === 'live_progress' && (
            <LiveProgressScreen
              locale={locale}
              agentState={agentState}
              activeProject={activeProject}
              onOpenExplorer={() => setScreen('project_explorer')}
              onOpenPreview={() => setScreen('game_preview')}
              onOpenBuild={() => setScreen('build_console')}
              onBackToStudio={() => setScreen('game_studio')}
            />
          )}

          {screen === 'project_explorer' && (
            <ProjectExplorerScreen
              locale={locale}
              activeProject={activeProject}
              onProjectSaved={(proj) => {
                setActiveProject(proj);
                setProjects((prev) => [proj, ...prev.filter((p) => p.id !== proj.id)]);
              }}
              onGoToStudio={() => setScreen('game_studio')}
            />
          )}

          {screen === 'game_preview' && (
            <div className="max-w-7xl mx-auto px-6 py-6 h-full">
              {activeProject ? (
                <GamePreview3D
                  locale={locale}
                  projectTitle={activeProject.name}
                  spec={activeProject.runtimeSpec}
                  modifying={modifying}
                  onModifyPrompt={handleModifyGame}
                  onOpenExplorer={() => setScreen('project_explorer')}
                />
              ) : (
                <div className="bg-white border border-slate-200 rounded-xl p-10 text-center max-w-lg mx-auto mt-8">
                  <Gamepad2 className="w-10 h-10 text-slate-300 mx-auto mb-3" />
                  <h2 className="font-display text-lg font-bold text-slate-900 mb-1">
                    {t(locale, 'لا توجد لعبة للمعاينة بعد', 'No Generated Game to Preview Yet')}
                  </h2>
                  <p className="text-xs text-slate-500 mb-5">
                    {t(
                      locale,
                      'انتقل إلى استوديو الألعاب واكتب وصف لعبتك ليقوم الوكيل بإنشائها وتشغيلها هنا مباشرة.',
                      'Head to Game Studio and describe your game to generate and play it live here.'
                    )}
                  </p>
                  <button
                    type="button"
                    onClick={() => setScreen('game_studio')}
                    className="px-5 py-2.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-xs font-bold cursor-pointer"
                  >
                    {t(locale, 'إنشاء لعبة جديدة', 'Create Your Game')}
                  </button>
                </div>
              )}
            </div>
          )}

          {screen === 'build_console' && (
            <BuildConsoleScreen
              locale={locale}
              activeProject={activeProject}
              buildResult={buildResult}
              building={building}
              onRunBuild={handleRunBuild}
              onGoToApkDownload={() => setScreen('apk_download')}
              onGoToStudio={() => setScreen('game_studio')}
            />
          )}

          {screen === 'apk_download' && (
            <ApkDownloadScreen
              locale={locale}
              activeProject={activeProject}
              buildResult={buildResult}
              onBackToBuild={() => setScreen('build_console')}
            />
          )}

          {screen === 'project_history' && (
            <ProjectHistoryScreen
              locale={locale}
              activeProject={activeProject}
              restoringId={restoringId}
              onRestoreVersion={handleRestoreVersion}
              onGoToStudio={() => setScreen('game_studio')}
            />
          )}

          {screen === 'settings' && (
            <SettingsScreen
              locale={locale}
              onChangeLocale={setLocale}
              envInfo={envInfo}
              onResetEnvironment={handleResetEnvironment}
            />
          )}
        </main>
      </div>
    </div>
  );
}
