import React, { useEffect, useState } from 'react';
import {
  AlertCircle,
  CheckCircle2,
  Clock,
  Code2,
  Cpu,
  Download,
  FileCode2,
  FolderGit2,
  FolderOpen,
  Hammer,
  History,
  Layers,
  Loader2,
  Play,
  RotateCcw,
  Save,
  Sparkles,
  Terminal,
  Trash2,
} from 'lucide-react';
import type {
  AgentStageId,
  BuildPreflightResult,
  Locale,
  ProjectFileEntry,
  ValidationReport,
  WorkspaceProject,
} from '../types/studio';
import { EXAMPLE_CAR_PROMPT_AR, formatBytes, t } from '../lib/i18n';

const AGENT_STAGES: Array<{ id: AgentStageId; ar: string; en: string }> = [
  { id: 'prompt_analysis', ar: '1. تحليل الوصف (Prompt Analysis)', en: '1. Prompt Analysis' },
  { id: 'project_planning', ar: '2. تخطيط المشروع (Project Planning)', en: '2. Project Planning' },
  { id: 'asset_planning', ar: '3. تخطيط الأصول (Asset Planning)', en: '3. Asset Planning' },
  { id: 'code_generation', ar: '4. توليد الأكواد (Code Generation)', en: '4. Code Generation' },
  { id: 'project_integration', ar: '5. دمج الملفات (Project Integration)', en: '5. Project Integration' },
  { id: 'testing', ar: '6. الاختبار والإصلاح (Testing)', en: '6. Testing & Verification' },
  { id: 'final_build', ar: '7. البناء النهائي (Final Build)', en: '7. Final Build' },
];

/* ============================================================================
   SCREEN 5: GAME STUDIO (Single Prompt Box + GENERATE MY GAME)
   ============================================================================ */
interface GameStudioScreenProps {
  locale: Locale;
  godotVersion: string;
  projects: WorkspaceProject[];
  activeProjectId: string | null;
  isGenerating: boolean;
  onGenerateGame: (prompt: string) => void;
  onOpenProject: (project: WorkspaceProject) => void;
}

export const GameStudioScreen: React.FC<GameStudioScreenProps> = ({
  locale,
  godotVersion,
  projects,
  activeProjectId,
  isGenerating,
  onGenerateGame,
  onOpenProject,
}) => {
  const [prompt, setPrompt] = useState(EXAMPLE_CAR_PROMPT_AR);
  const [validationErr, setValidationErr] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (prompt.trim().length < 6) {
      setValidationErr(
        t(locale, 'يرجى كتابة وصف واضح للعبة لا يقل عن 6 أحرف.', 'Please enter a game description of at least 6 characters.')
      );
      return;
    }
    setValidationErr(null);
    onGenerateGame(prompt.trim());
  };

  return (
    <div className="max-w-4xl mx-auto px-6 py-10 space-y-10">
      <section>
        <div className="flex flex-wrap items-center justify-between gap-3 mb-2">
          <h1 className="font-display text-2xl sm:text-3xl font-bold text-slate-900">
            {t(locale, 'استوديو إنشاء الألعاب بالذكاء الاصطناعي', 'AI Game Creation Studio')}
          </h1>
          <span className="text-xs font-mono text-slate-500" dir="ltr">
            Godot {godotVersion || '4.3-stable'} · Android Target
          </span>
        </div>
        <p className="text-sm text-slate-600 mb-6">
          {t(
            locale,
            'اكتب وصف لعبتك في مربع واحد فقط. سيقوم وكيل البرمجة الذكي بتحليل اللعبة، وتخطيط البنية، وكتابة ملفات Godot 4 الحقيقية على القرص، واختبارها وتجهيزها للمعاينة والتصدير.',
            'Describe your game in one focused prompt. The multi-stage coding agent analyzes systems, writes real Godot 4 files to disk, runs integrity tests, and launches a live playable preview.'
          )}
        </p>

        <form onSubmit={handleSubmit} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
          <div className="flex items-center justify-between gap-4">
            <label htmlFor="game-prompt-input" className="text-sm font-semibold text-slate-900">
              {t(locale, 'وصف اللعبة المطلوبة', 'Game Description Prompt')}
            </label>
            <button
              type="button"
              onClick={() => setPrompt(EXAMPLE_CAR_PROMPT_AR)}
              className="text-xs font-medium text-[#2563EB] hover:underline cursor-pointer whitespace-nowrap"
            >
              {t(locale, 'تعبئة مثال لعبة السيارات 3D', 'Fill 3D Open-World Car Example')}
            </button>
          </div>

          <textarea
            id="game-prompt-input"
            rows={5}
            value={prompt}
            onChange={(e) => setPrompt(e.target.value)}
            placeholder={EXAMPLE_CAR_PROMPT_AR}
            className="w-full p-4 rounded-lg border border-slate-200 bg-[#F8FAFC] text-slate-900 text-sm sm:text-base leading-relaxed focus:outline-none focus:bg-white focus:border-[#2563EB] resize-y"
          />

          {validationErr && (
            <p className="text-xs font-medium text-red-600">{validationErr}</p>
          )}

          <div className="pt-1 flex flex-wrap items-center justify-between gap-4">
            <div className="text-xs text-slate-500">
              {t(
                locale,
                'ينشئ ملفات project.godot و scenes/ و scripts/ و shaders/ و UI/ و tests/ الفعلية.',
                'Creates real project.godot, scenes/, scripts/, shaders/, UI/, and tests/ on disk.'
              )}
            </div>
            <button
              type="submit"
              disabled={isGenerating}
              className="inline-flex items-center justify-center gap-2.5 px-7 py-3.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] disabled:opacity-50 text-white font-display font-bold text-sm tracking-wide cursor-pointer whitespace-nowrap"
            >
              {isGenerating ? <Loader2 className="w-4 h-4 animate-spin" /> : <Sparkles className="w-4 h-4" />}
              <span dir="ltr">GENERATE MY GAME</span>
            </button>
          </div>
        </form>
      </section>

      {/* Persisted Projects on Disk */}
      <section>
        <h2 className="font-display text-base font-bold text-slate-900 mb-3">
          {t(locale, 'المشاريع المحفوظة محلياً', 'Persisted Local Projects')}
        </h2>
        {projects.length === 0 ? (
          <div className="bg-white border border-slate-200 rounded-xl p-6 text-sm text-slate-500">
            {t(
              locale,
              'لا توجد مشاريع منشأة بعد. اضغط على GENERATE MY GAME لإنشاء أول مشروع Godot حقيقي وحفظه على القرص.',
              'No generated projects on disk yet. Click GENERATE MY GAME above to create your first real Godot 4 workspace.'
            )}
          </div>
        ) : (
          <div className="divide-y divide-slate-200 bg-white border border-slate-200 rounded-xl overflow-hidden">
            {projects.map((proj) => {
              const isCurrent = proj.id === activeProjectId;
              return (
                <div
                  key={proj.id}
                  className="p-4 sm:px-5 flex flex-wrap items-center justify-between gap-4 hover:bg-slate-50 transition-colors"
                >
                  <div className="min-w-0">
                    <div className="flex items-center gap-2">
                      <span className="font-display font-bold text-sm text-slate-900 truncate">
                        {proj.name}
                      </span>
                      {isCurrent && (
                        <span className="text-xs font-semibold text-[#2563EB]">
                          {t(locale, 'نشط', 'Active')}
                        </span>
                      )}
                    </div>
                    <div className="text-xs text-slate-500 mt-1 flex flex-wrap items-center gap-x-2.5 gap-y-1 font-mono tabular-nums" dir="ltr">
                      <span>{proj.files.length} files</span>
                      <span aria-hidden="true">·</span>
                      <span>{proj.history.length} version(s)</span>
                      <span aria-hidden="true">·</span>
                      <span>Godot {proj.engineVersion}</span>
                      <span aria-hidden="true">·</span>
                      <span>{proj.validation.passed ? 'Tests Passed' : `${proj.validation.errors.length} Issues`}</span>
                    </div>
                  </div>
                  <button
                    type="button"
                    onClick={() => onOpenProject(proj)}
                    className="px-4 py-2 rounded-lg border border-slate-200 bg-white hover:bg-slate-100 text-xs font-semibold text-slate-800 cursor-pointer whitespace-nowrap"
                  >
                    {t(locale, 'فتح المشروع', 'Open Workspace')}
                  </button>
                </div>
              );
            })}
          </div>
        )}
      </section>
    </div>
  );
};

/* ============================================================================
   SCREEN 7: LIVE CODING PROGRESS (7-Stage Agent Monitor)
   ============================================================================ */
export interface LiveAgentMonitorState {
  running: boolean;
  stage: AgentStageId;
  percent: number;
  prompt: string;
  logs: string[];
  files: ProjectFileEntry[];
  validation: ValidationReport | null;
  error: string | null;
}

interface LiveProgressScreenProps {
  locale: Locale;
  agentState: LiveAgentMonitorState;
  activeProject: WorkspaceProject | null;
  onOpenExplorer: () => void;
  onOpenPreview: () => void;
  onOpenBuild: () => void;
  onBackToStudio: () => void;
}

export const LiveProgressScreen: React.FC<LiveProgressScreenProps> = ({
  locale,
  agentState,
  activeProject,
  onOpenExplorer,
  onOpenPreview,
  onOpenBuild,
  onBackToStudio,
}) => {
  const stageIndex = AGENT_STAGES.findIndex((s) => s.id === agentState.stage);

  return (
    <div className="max-w-6xl mx-auto px-6 py-8 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="font-display text-2xl font-bold text-slate-900">
            {t(locale, 'مراقبة إنشاء المشروع بالوكيل الذكي', 'Live Coding Agent Monitor')}
          </h1>
          <p className="text-xs text-slate-500 mt-1 max-w-2xl truncate">
            {agentState.prompt || activeProject?.lastPrompt || t(locale, 'بانتظار بدء عملية إنشاء لعبة...', 'Waiting for a generation task...')}
          </p>
        </div>

        <div className="flex items-center gap-3">
          <span className="font-mono text-lg font-bold text-[#7C3AED] tabular-nums" dir="ltr">
            {agentState.percent}%
          </span>
          {!agentState.running && activeProject && (
            <button
              type="button"
              onClick={onOpenPreview}
              className="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-xs font-bold cursor-pointer whitespace-nowrap"
            >
              <Play className="w-3.5 h-3.5" />
              <span>{t(locale, 'معاينة اللعبة الآن', 'Launch Live Preview')}</span>
            </button>
          )}
        </div>
      </div>

      {/* Progress Bar */}
      <div className="w-full h-2.5 bg-slate-200 rounded-full overflow-hidden">
        <div
          className={`h-full transition-all duration-300 ${
            agentState.error ? 'bg-red-500' : agentState.percent === 100 ? 'bg-emerald-600' : 'bg-[#7C3AED]'
          }`}
          style={{ width: `${agentState.percent}%` }}
        />
      </div>

      {agentState.error && (
        <div className="p-4 rounded-xl bg-red-50 border border-red-200 text-sm text-red-800 flex items-center justify-between gap-4">
          <div className="flex items-center gap-2.5">
            <AlertCircle className="w-5 h-5 text-red-600 shrink-0" />
            <span>{agentState.error}</span>
          </div>
          <button
            type="button"
            onClick={onBackToStudio}
            className="px-3.5 py-1.5 rounded-lg bg-red-600 text-white text-xs font-semibold cursor-pointer whitespace-nowrap"
          >
            {t(locale, 'العودة للاستوديو', 'Back to Studio')}
          </button>
        </div>
      )}

      {/* 3-Column Agent Pipeline Grid */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
        {/* Column 1: 7 Stages */}
        <section className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-5">
          <h2 className="font-display text-sm font-bold text-slate-900 mb-4">
            {t(locale, 'مراحل الوكيل البرمجي (7 مراحل)', '7-Stage Coding Pipeline')}
          </h2>
          <ol className="space-y-3">
            {AGENT_STAGES.map((st, idx) => {
              const isDone =
                (!agentState.running && agentState.percent === 100) || idx < stageIndex;
              const isCurrent = agentState.running && idx === stageIndex;
              return (
                <li
                  key={st.id}
                  className={`flex items-center justify-between gap-2 text-xs py-2 px-3 rounded-lg border ${
                    isCurrent
                      ? 'border-[#7C3AED]/40 bg-[#7C3AED]/5 text-slate-900 font-semibold'
                      : isDone
                        ? 'border-emerald-200 bg-emerald-50/50 text-emerald-900'
                        : 'border-slate-100 text-slate-400'
                  }`}
                >
                  <span>{locale === 'ar' ? st.ar : st.en}</span>
                  {isCurrent ? (
                    <Loader2 className="w-3.5 h-3.5 animate-spin text-[#7C3AED] shrink-0" />
                  ) : isDone ? (
                    <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 shrink-0" />
                  ) : (
                    <Clock className="w-3.5 h-3.5 text-slate-300 shrink-0" />
                  )}
                </li>
              );
            })}
          </ol>
        </section>

        {/* Column 2: Real Project Files Being Created/Done */}
        <section className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-5 flex flex-col">
          <div className="flex items-center justify-between mb-4">
            <h2 className="font-display text-sm font-bold text-slate-900">
              {t(locale, 'شجرة الملفات الحقيقية', 'Real Workspace Files')}
            </h2>
            <span className="text-xs font-mono text-slate-500 tabular-nums" dir="ltr">
              {(agentState.files.length > 0 ? agentState.files : activeProject?.files || []).length} files
            </span>
          </div>

          <div className="flex-1 max-h-[340px] overflow-y-auto divide-y divide-slate-100" dir="ltr">
            {(agentState.files.length > 0 ? agentState.files : activeProject?.files || []).length === 0 ? (
              <p className="text-xs text-slate-400 py-6 text-center">
                Files appear here only as they are written to disk.
              </p>
            ) : (
              (agentState.files.length > 0 ? agentState.files : activeProject?.files || []).map((f) => (
                <div key={f.path} className="py-2 flex items-center justify-between gap-2 text-xs font-mono">
                  <span className="truncate text-slate-800">{f.path}</span>
                  <span
                    className={`shrink-0 ${
                      f.status === 'creating'
                        ? 'text-[#7C3AED]'
                        : f.status === 'error'
                          ? 'text-red-600'
                          : 'text-emerald-700'
                    }`}
                  >
                    {f.status === 'creating' ? 'writing...' : formatBytes(f.sizeBytes)}
                  </span>
                </div>
              ))
            )}
          </div>

          {activeProject && (
            <button
              type="button"
              onClick={onOpenExplorer}
              className="mt-4 w-full py-2 rounded-lg border border-slate-200 hover:bg-slate-50 text-xs font-semibold text-slate-800 cursor-pointer"
            >
              {t(locale, 'فحص وتحرير الملفات في Project Explorer', 'Inspect Files in Project Explorer')}
            </button>
          )}
        </section>

        {/* Column 3: Operations Log & Test Results */}
        <section className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-5 flex flex-col gap-4">
          <div>
            <h2 className="font-display text-sm font-bold text-slate-900 mb-3">
              {t(locale, 'سجل العمليات والاختبارات', 'Operations Log & Tests')}
            </h2>
            <div
              dir="ltr"
              className="rounded-lg bg-slate-900 text-slate-100 p-3.5 font-mono text-[11px] leading-relaxed h-[210px] overflow-y-auto"
            >
              {agentState.logs.length === 0 ? (
                <div className="text-slate-400">No operations logged yet.</div>
              ) : (
                agentState.logs.map((line, i) => (
                  <div key={i} className="mb-1.5 text-slate-200">
                    {line}
                  </div>
                ))
              )}
            </div>
          </div>

          {(agentState.validation || activeProject?.validation) && (
            <div className="border-t border-slate-100 pt-3">
              <div className="text-xs font-bold text-slate-800 mb-2">
                {t(locale, 'نتائج الاختبارات الفعلية', 'Automated Test Results')}
              </div>
              <ul className="space-y-1.5">
                {(agentState.validation || activeProject!.validation).checks.map((chk) => (
                  <li key={chk.id} className="flex items-start gap-2 text-xs">
                    {chk.passed ? (
                      <CheckCircle2 className="w-3.5 h-3.5 text-emerald-600 shrink-0 mt-0.5" />
                    ) : (
                      <AlertCircle className="w-3.5 h-3.5 text-red-600 shrink-0 mt-0.5" />
                    )}
                    <span className="text-slate-700">
                      <strong className="font-semibold text-slate-900">{chk.label}:</strong> {chk.detail}
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          )}

          {activeProject && !agentState.running && (
            <button
              type="button"
              onClick={onOpenBuild}
              className="mt-auto w-full py-2.5 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-xs font-bold cursor-pointer"
            >
              {t(locale, 'الانتقال إلى بناء وتصدير APK', 'Proceed to Build & APK Export')}
            </button>
          )}
        </section>
      </div>
    </div>
  );
};

/* ============================================================================
   SCREEN 6: PROJECT EXPLORER (Google AI Studio-style Split File Tree + Editor)
   ============================================================================ */
interface ProjectExplorerScreenProps {
  locale: Locale;
  activeProject: WorkspaceProject | null;
  onProjectSaved: (proj: WorkspaceProject) => void;
  onGoToStudio: () => void;
}

export const ProjectExplorerScreen: React.FC<ProjectExplorerScreenProps> = ({
  locale,
  activeProject,
  onProjectSaved,
  onGoToStudio,
}) => {
  const [sourceMode, setSourceMode] = useState<'godot' | 'android'>(activeProject ? 'godot' : 'android');
  const [androidFiles, setAndroidFiles] = useState<Array<{ path: string; sizeBytes: number }>>([]);
  const [selectedPath, setSelectedPath] = useState<string>('');
  const [fileContent, setFileContent] = useState<string>('');
  const [originalContent, setOriginalContent] = useState<string>('');
  const [loadingFile, setLoadingFile] = useState(false);
  const [saving, setSaving] = useState(false);
  const [saveNotice, setSaveNotice] = useState<string | null>(null);

  useEffect(() => {
    fetch('/api/android-repo/files')
      .then((r) => r.json())
      .then((d) => setAndroidFiles(d.files || []))
      .catch(() => {});
  }, []);

  useEffect(() => {
    if (sourceMode === 'godot' && activeProject && activeProject.files.length > 0) {
      if (!activeProject.files.some((f) => f.path === selectedPath)) {
        const preferred =
          activeProject.files.find((f) => f.path === 'project.godot') ||
          activeProject.files.find((f) => f.path.endsWith('.gd')) ||
          activeProject.files[0];
        setSelectedPath(preferred.path);
      }
    } else if (sourceMode === 'android' && androidFiles.length > 0) {
      if (!androidFiles.some((f) => f.path === selectedPath)) {
        setSelectedPath(androidFiles[0].path);
      }
    }
  }, [sourceMode, activeProject, androidFiles]);

  useEffect(() => {
    if (!selectedPath) {
      setFileContent('');
      setOriginalContent('');
      return;
    }
    setLoadingFile(true);
    setSaveNotice(null);
    const url =
      sourceMode === 'godot' && activeProject
        ? `/api/projects/${activeProject.id}/file?path=${encodeURIComponent(selectedPath)}`
        : `/api/android-repo/file?path=${encodeURIComponent(selectedPath)}`;

    fetch(url)
      .then((r) => r.json())
      .then((d) => {
        const text = typeof d.content === 'string' ? d.content : '';
        setFileContent(text);
        setOriginalContent(text);
      })
      .catch(() => setFileContent(''))
      .finally(() => setLoadingFile(false));
  }, [selectedPath, sourceMode, activeProject?.id, activeProject?.updatedAt]);

  const handleSave = async () => {
    if (sourceMode !== 'godot' || !activeProject || !selectedPath) return;
    setSaving(true);
    setSaveNotice(null);
    try {
      const resp = await fetch(`/api/projects/${activeProject.id}/file`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ path: selectedPath, content: fileContent }),
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = await resp.json();
      setOriginalContent(fileContent);
      if (data.project) onProjectSaved(data.project);
      setSaveNotice(t(locale, 'تم حفظ التعديلات على القرص وإعادة التحقق.', 'Saved changes to disk and re-validated.'));
    } catch (err) {
      setSaveNotice(err instanceof Error ? err.message : 'Save failed');
    } finally {
      setSaving(false);
    }
  };

  const fileList =
    sourceMode === 'godot' ? activeProject?.files || [] : androidFiles;
  const isDirty = sourceMode === 'godot' && fileContent !== originalContent;

  return (
    <div className="max-w-7xl mx-auto px-6 py-8 h-full flex flex-col gap-5">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="font-display text-2xl font-bold text-slate-900">
            {t(locale, 'مستكشف ملفات المشروع', 'Project Explorer')}
          </h1>
          <p className="text-xs text-slate-500 mt-1">
            {t(
              locale,
              'اعرض وعدّل ملفات مشروع Godot 4 الحقيقية، أو استعرض الكود الكامل لتطبيق Android (Kotlin + Jetpack Compose + llama.cpp + GitHub Actions).',
              'Inspect and edit real generated Godot 4 project files, or browse the complete Android Kotlin, Jetpack Compose, llama.cpp JNI, and GitHub Actions repository.'
            )}
          </p>
        </div>

        {/* Segmented Filter Control */}
        <div className="inline-flex items-center gap-1 p-1 bg-slate-200/75 rounded-lg">
          <button
            type="button"
            onClick={() => setSourceMode('godot')}
            className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap ${
              sourceMode === 'godot' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            <span dir="ltr">GAME_PROJECT/ ({activeProject?.files.length || 0})</span>
          </button>
          <button
            type="button"
            onClick={() => setSourceMode('android')}
            className={`px-3.5 py-1.5 rounded-md text-xs font-semibold transition-colors cursor-pointer whitespace-nowrap ${
              sourceMode === 'android' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            <span dir="ltr">Android Kotlin + CI ({androidFiles.length})</span>
          </button>
        </div>
      </div>

      {sourceMode === 'godot' && !activeProject ? (
        <div className="bg-white border border-slate-200 rounded-xl p-10 text-center">
          <FolderOpen className="w-10 h-10 text-slate-300 mx-auto mb-3" />
          <h2 className="font-display text-base font-bold text-slate-900 mb-1">
            {t(locale, 'لا يوجد مشروع Godot نشط بعد', 'No Active Godot Project Yet')}
          </h2>
          <p className="text-xs text-slate-500 mb-5">
            {t(
              locale,
              'أنشئ لعبتك من استوديو الألعاب أولاً لعرض ملفاتها الحقيقية هنا، أو بدّل إلى تبويب Android Kotlin + CI لاستعراض كود تطبيق Android.',
              'Generate a game from Game Studio to inspect its files here, or switch to the Android Kotlin + CI tab to browse the Android repository.'
            )}
          </p>
          <button
            type="button"
            onClick={onGoToStudio}
            className="px-5 py-2.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-xs font-bold cursor-pointer"
          >
            {t(locale, 'الانتقال إلى استوديو الألعاب', 'Go to Game Studio')}
          </button>
        </div>
      ) : (
        <div
          dir="ltr"
          className="grid grid-cols-1 lg:grid-cols-12 bg-white border border-slate-200 rounded-xl overflow-hidden min-h-[540px]"
        >
          {/* File Tree Sidebar */}
          <aside className="lg:col-span-4 xl:col-span-3 border-b lg:border-b-0 lg:border-r border-slate-200 bg-[#F8FAFC] flex flex-col">
            <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between text-xs font-semibold text-slate-700">
              <span className="inline-flex items-center gap-2">
                {sourceMode === 'godot' ? <FolderOpen className="w-4 h-4 text-[#EA580C]" /> : <FolderGit2 className="w-4 h-4 text-[#2563EB]" />}
                <span>{sourceMode === 'godot' ? activeProject?.name : 'android-studio-app'}</span>
              </span>
              <span className="font-mono text-slate-400 tabular-nums">{fileList.length}</span>
            </div>
            <div className="flex-1 overflow-y-auto max-h-[520px] p-2 space-y-0.5">
              {fileList.map((entry) => {
                const active = selectedPath === entry.path;
                return (
                  <button
                    key={entry.path}
                    type="button"
                    onClick={() => setSelectedPath(entry.path)}
                    className={`w-full text-left px-3 py-2 rounded-lg text-xs font-mono flex items-center justify-between gap-2 transition-colors cursor-pointer ${
                      active
                        ? 'bg-[#2563EB]/10 text-[#1D4ED8] font-semibold'
                        : 'text-slate-700 hover:bg-slate-200/60'
                    }`}
                  >
                    <span className="inline-flex items-center gap-2 min-w-0">
                      <FileCode2 className="w-3.5 h-3.5 shrink-0 opacity-75" />
                      <span className="truncate">{entry.path}</span>
                    </span>
                    <span className="text-[11px] text-slate-400 shrink-0 tabular-nums">
                      {formatBytes(entry.sizeBytes)}
                    </span>
                  </button>
                );
              })}
            </div>
          </aside>

          {/* Real File Content Viewer / Editor */}
          <section className="lg:col-span-8 xl:col-span-9 flex flex-col bg-white">
            <div className="px-4 py-3 border-b border-slate-200 flex flex-wrap items-center justify-between gap-3">
              <div className="flex items-center gap-2 text-xs font-mono text-slate-800 min-w-0">
                <Code2 className="w-4 h-4 text-slate-400 shrink-0" />
                <span className="truncate font-semibold">{selectedPath || 'Select a file'}</span>
                {isDirty && <span className="text-[#EA580C] font-sans font-semibold">· Unsaved</span>}
              </div>

              <div className="flex items-center gap-2">
                {saveNotice && <span className="text-xs text-emerald-700 font-sans">{saveNotice}</span>}
                {sourceMode === 'godot' && (
                  <button
                    type="button"
                    disabled={!isDirty || saving}
                    onClick={handleSave}
                    className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] disabled:opacity-40 text-white text-xs font-semibold cursor-pointer whitespace-nowrap"
                  >
                    {saving ? <Loader2 className="w-3.5 h-3.5 animate-spin" /> : <Save className="w-3.5 h-3.5" />}
                    <span>Save File</span>
                  </button>
                )}
                {sourceMode === 'android' && (
                  <a
                    href="/api/android-repo/download-zip"
                    className="inline-flex items-center gap-1.5 px-3.5 py-1.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-xs font-semibold whitespace-nowrap"
                  >
                    <Download className="w-3.5 h-3.5" />
                    <span>Download Full Android Repo (.zip)</span>
                  </a>
                )}
              </div>
            </div>

            {loadingFile ? (
              <div className="flex-1 flex items-center justify-center text-slate-400 text-xs gap-2 p-10">
                <Loader2 className="w-4 h-4 animate-spin" />
                <span>Reading file from disk...</span>
              </div>
            ) : (
              <textarea
                aria-label="File Source Code"
                value={fileContent}
                readOnly={sourceMode === 'android'}
                onChange={(e) => setFileContent(e.target.value)}
                spellCheck={false}
                className="flex-1 w-full min-h-[460px] p-5 font-mono text-xs leading-6 bg-[#0F172A] text-[#F1F5F9] focus:outline-none resize-none"
              />
            )}
          </section>
        </div>
      )}
    </div>
  );
};

/* ============================================================================
   SCREEN 9: BUILD CONSOLE (Real Validation, Error Detection, Auto-Repair)
   ============================================================================ */
interface BuildConsoleScreenProps {
  locale: Locale;
  activeProject: WorkspaceProject | null;
  buildResult: BuildPreflightResult | null;
  building: boolean;
  onRunBuild: () => Promise<void>;
  onGoToApkDownload: () => void;
  onGoToStudio: () => void;
}

export const BuildConsoleScreen: React.FC<BuildConsoleScreenProps> = ({
  locale,
  activeProject,
  buildResult,
  building,
  onRunBuild,
  onGoToApkDownload,
  onGoToStudio,
}) => {
  if (!activeProject) {
    return (
      <div className="max-w-4xl mx-auto px-6 py-12">
        <div className="bg-white border border-slate-200 rounded-xl p-10 text-center">
          <Hammer className="w-10 h-10 text-slate-300 mx-auto mb-3" />
          <h1 className="font-display text-lg font-bold text-slate-900 mb-1">
            {t(locale, 'لا يوجد مشروع جاهز للبناء', 'No Project Ready to Build')}
          </h1>
          <p className="text-xs text-slate-500 mb-5">
            {t(locale, 'أنشئ لعبتك أولاً لتشغيل فحوصات البناء وتصدير APK.', 'Generate a game project first to run Android APK build checks.')}
          </p>
          <button
            type="button"
            onClick={onGoToStudio}
            className="px-5 py-2.5 rounded-lg bg-[#EA580C] text-white text-xs font-bold cursor-pointer"
          >
            {t(locale, 'الانتقال إلى استوديو الألعاب', 'Open Game Studio')}
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="max-w-5xl mx-auto px-6 py-8 space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="font-display text-2xl font-bold text-slate-900">
            {t(locale, 'وحدة البناء وتصدير APK', 'Build Console & APK Preflight')}
          </h1>
          <p className="text-xs text-slate-500 mt-1">
            {t(
              locale,
              'يتحقق من سلامة المشروع، وإعدادات Android، وملفات المحرك، ويصلح الأخطاء القابلة للإصلاح تلقائياً قبل تجهيز التصدير.',
              'Validates project structure, Android export presets, and Godot scripts, auto-repairs fixable config issues, and packages real export artifacts.'
            )}
          </p>
        </div>

        <button
          type="button"
          disabled={building}
          onClick={onRunBuild}
          className="inline-flex items-center gap-2.5 px-6 py-3 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] disabled:opacity-50 text-white font-display font-bold text-sm cursor-pointer whitespace-nowrap"
        >
          {building ? <Loader2 className="w-4 h-4 animate-spin" /> : <Hammer className="w-4 h-4" />}
          <span dir="ltr">BUILD AND DOWNLOAD APK</span>
        </button>
      </div>

      <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
        <div className="grid grid-cols-2 sm:grid-cols-4 gap-4 pb-5 border-b border-slate-100 text-xs">
          <div>
            <div className="text-slate-500">{t(locale, 'المشروع', 'Project')}</div>
            <div className="font-bold text-slate-900 mt-0.5">{activeProject.name}</div>
          </div>
          <div>
            <div className="text-slate-500">{t(locale, 'إصدار المحرك', 'Godot Version')}</div>
            <div className="font-mono font-bold text-slate-900 mt-0.5" dir="ltr">
              {activeProject.engineVersion}
            </div>
          </div>
          <div>
            <div className="text-slate-500">{t(locale, 'بنية المعالج', 'Target ABIs')}</div>
            <div className="font-mono font-bold text-slate-900 mt-0.5" dir="ltr">
              arm64-v8a, armeabi-v7a
            </div>
          </div>
          <div>
            <div className="text-slate-500">{t(locale, 'عدد الملفات', 'Workspace Files')}</div>
            <div className="font-mono font-bold text-slate-900 mt-0.5 tabular-nums" dir="ltr">
              {activeProject.files.length}
            </div>
          </div>
        </div>

        {/* Live Build Log Console */}
        <div
          dir="ltr"
          className="rounded-lg bg-slate-900 text-slate-100 p-4 font-mono text-xs leading-relaxed min-h-[220px] max-h-[340px] overflow-y-auto"
        >
          <div className="flex items-center gap-2 text-slate-400 pb-2 mb-3 border-b border-slate-800">
            <Terminal className="w-3.5 h-3.5" />
            <span>GAMEFORGE Android Build Console</span>
          </div>
          {!buildResult ? (
            <div className="text-slate-400">
              Press "BUILD AND DOWNLOAD APK" to execute preflight validation, GDScript integrity checks, and Android export packaging.
            </div>
          ) : (
            <ul className="space-y-2">
              {buildResult.logs.map((line, i) => (
                <li
                  key={i}
                  className={
                    line.includes('Local APK compilation check')
                      ? 'text-amber-300'
                      : 'text-emerald-300'
                  }
                >
                  {line}
                </li>
              ))}
            </ul>
          )}
        </div>

        {buildResult && (
          <div className="flex flex-wrap items-center justify-between gap-4 pt-2">
            <div className="text-xs text-slate-600">
              {buildResult.validation.passed
                ? t(locale, 'نجحت جميع فحوصات المشروع وتم تجهيز حزم التصدير.', 'All project integrity checks passed and export bundles are ready.')
                : t(locale, 'توجد أخطاء تحتاج مراجعة قبل التصدير النهائي.', 'Validation reported issues that require attention.')}
            </div>
            <button
              type="button"
              onClick={onGoToApkDownload}
              className="inline-flex items-center gap-2 px-5 py-2.5 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-xs font-bold cursor-pointer whitespace-nowrap"
            >
              <Download className="w-4 h-4" />
              <span>{t(locale, 'فتح شاشة تنزيل APK وحزم البناء', 'Open APK & Export Download')}</span>
            </button>
          </div>
        )}
      </div>
    </div>
  );
};

/* ============================================================================
   SCREEN 10: APK DOWNLOAD (Honest Real Artifact Export + GitHub Actions CI)
   ============================================================================ */
interface ApkDownloadScreenProps {
  locale: Locale;
  activeProject: WorkspaceProject | null;
  buildResult: BuildPreflightResult | null;
  onBackToBuild: () => void;
}

export const ApkDownloadScreen: React.FC<ApkDownloadScreenProps> = ({
  locale,
  activeProject,
  buildResult,
  onBackToBuild,
}) => {
  return (
    <div className="max-w-4xl mx-auto px-6 py-8 space-y-6">
      <div>
        <h1 className="font-display text-2xl font-bold text-slate-900">
          {t(locale, 'تنزيل حزمة اللعبة وبناء APK', 'APK Build & Export Artifacts')}
        </h1>
        <p className="text-xs text-slate-500 mt-1">
          {t(
            locale,
            'بيانات البناء الحقيقية مع تنزيل مباشر لحزمة مشروع Godot 4 ومستودع Android Kotlin/Compose الجاهز لـ GitHub Actions.',
            'Real build metadata with direct downloads for both the verified Godot 4 Android export bundle and the complete Android Kotlin/Compose GitHub Actions repository.'
          )}
        </p>
      </div>

      {!buildResult && activeProject ? (
        <div className="bg-white border border-slate-200 rounded-xl p-8 text-center">
          <p className="text-sm text-slate-600 mb-4">
            {t(locale, 'شغّل عملية البناء من وحدة البناء أولاً للتحقق من المشروع وتجهيز الحزم.', 'Run pre-flight build validation from Build Console first to prepare verified packages.')}
          </p>
          <button
            type="button"
            onClick={onBackToBuild}
            className="px-5 py-2.5 rounded-lg bg-[#EA580C] text-white text-xs font-bold cursor-pointer"
          >
            {t(locale, 'الذهاب إلى وحدة البناء', 'Go to Build Console')}
          </button>
        </div>
      ) : buildResult ? (
        <div className="space-y-5">
          {/* Honest Sandbox Boundary Explanation */}
          {!buildResult.localApkCompilerAvailable && (
            <section className="bg-amber-50 border border-amber-200 rounded-xl p-5 flex items-start gap-3">
              <AlertCircle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
              <div className="text-xs text-amber-900 leading-relaxed">
                <div className="font-bold text-sm mb-1">
                  {t(locale, 'تنبيه شفاف حول تجميع ملف APK الثنائي', 'Transparent Platform Note on Binary APK Compilation')}
                </div>
                <p>{buildResult.localApkCompilerReason}</p>
              </div>
            </section>
          )}

          {/* Build Artifact Spec Card */}
          <section className="bg-white border border-slate-200 rounded-xl p-6">
            <h2 className="font-display text-lg font-bold text-slate-900 mb-4">{buildResult.gameName}</h2>
            <dl className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-5 pb-6 border-b border-slate-100 text-xs">
              <div>
                <dt className="text-slate-500">{t(locale, 'إصدار اللعبة', 'Game Version')}</dt>
                <dd className="font-mono font-bold text-slate-900 mt-1 tabular-nums" dir="ltr">
                  {buildResult.version}
                </dd>
              </div>
              <div>
                <dt className="text-slate-500">{t(locale, 'حجم حزمة Godot Android', 'Godot Export Bundle Size')}</dt>
                <dd className="font-mono font-bold text-slate-900 mt-1 tabular-nums" dir="ltr">
                  {formatBytes(buildResult.godotBundleSizeBytes)}
                </dd>
              </div>
              <div>
                <dt className="text-slate-500">{t(locale, 'تاريخ البناء', 'Build Timestamp')}</dt>
                <dd className="font-mono font-semibold text-slate-900 mt-1 tabular-nums" dir="ltr">
                  {new Date(buildResult.builtAt).toLocaleString()}
                </dd>
              </div>
              <div>
                <dt className="text-slate-500">{t(locale, 'بنية المعالج المستهدفة', 'Target Processor ABIs')}</dt>
                <dd className="font-mono font-bold text-slate-900 mt-1" dir="ltr">
                  {buildResult.targetAbis.join(', ')}
                </dd>
              </div>
              <div>
                <dt className="text-slate-500">{t(locale, 'محرك التصدير', 'Export Engine')}</dt>
                <dd className="font-mono font-semibold text-slate-900 mt-1" dir="ltr">
                  Godot {buildResult.godotVersion}
                </dd>
              </div>
              <div>
                <dt className="text-slate-500">{t(locale, 'ملف GitHub Actions APK', 'GitHub Actions Workflow')}</dt>
                <dd className="font-mono font-semibold text-[#2563EB] mt-1" dir="ltr">
                  .github/workflows/build-godot-apk.yml
                </dd>
              </div>
            </dl>

            <div className="pt-6 flex flex-wrap items-center gap-3">
              <a
                href={buildResult.godotBundleUrl}
                className="inline-flex items-center gap-2 px-5 py-3 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-sm font-bold whitespace-nowrap"
              >
                <Download className="w-4 h-4" />
                <span>{t(locale, 'تنزيل مشروع اللعبة + Workflow بناء APK (.zip)', 'Download Game Project + APK CI Workflow (.zip)')}</span>
              </a>

              <a
                href={buildResult.androidRepoZipUrl}
                className="inline-flex items-center gap-2 px-5 py-3 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-sm font-bold whitespace-nowrap"
              >
                <FolderGit2 className="w-4 h-4" />
                <span>{t(locale, 'تنزيل تطبيق GAMEFORGE Android Kotlin (.zip)', 'Download GAMEFORGE Android Kotlin Repo (.zip)')}</span>
              </a>
            </div>
          </section>
        </div>
      ) : (
        <div className="bg-white border border-slate-200 rounded-xl p-6 text-sm text-slate-500">
          {t(locale, 'يمكنك أيضاً تنزيل المستودع الكامل لتطبيق GAMEFORGE AI STUDIO لنظام Android (Kotlin + Jetpack Compose + GitHub Actions) مباشرة:', 'You can also directly download the full GAMEFORGE AI STUDIO Android Kotlin + Jetpack Compose + GitHub Actions repository:')}
          <div className="mt-4">
            <a
              href="/api/android-repo/download-zip"
              className="inline-flex items-center gap-2 px-5 py-2.5 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-xs font-bold"
            >
              <Download className="w-4 h-4" />
              <span>Download Android Kotlin + GitHub Actions Repo (.zip)</span>
            </a>
          </div>
        </div>
      )}
    </div>
  );
};

/* ============================================================================
   SCREEN 11: PROJECT HISTORY (Real Version Snapshots & Rollback)
   ============================================================================ */
interface ProjectHistoryScreenProps {
  locale: Locale;
  activeProject: WorkspaceProject | null;
  restoringId: string | null;
  onRestoreVersion: (versionId: string) => Promise<void>;
  onGoToStudio: () => void;
}

export const ProjectHistoryScreen: React.FC<ProjectHistoryScreenProps> = ({
  locale,
  activeProject,
  restoringId,
  onRestoreVersion,
  onGoToStudio,
}) => {
  if (!activeProject) {
    return (
      <div className="max-w-4xl mx-auto px-6 py-12">
        <div className="bg-white border border-slate-200 rounded-xl p-10 text-center">
          <History className="w-10 h-10 text-slate-300 mx-auto mb-3" />
          <h1 className="font-display text-lg font-bold text-slate-900 mb-1">
            {t(locale, 'سجل الإصدارات فارغ', 'Version History Empty')}
          </h1>
          <p className="text-xs text-slate-500 mb-5">
            {t(locale, 'أنشئ لعبة وعدّلها بالبرومبت لبدء حفظ نقاط الاستعادة المحلية.', 'Generate and modify a game to build persistent version snapshots.')}
          </p>
          <button
            type="button"
            onClick={onGoToStudio}
            className="px-5 py-2.5 rounded-lg bg-[#EA580C] text-white text-xs font-bold cursor-pointer"
          >
            {t(locale, 'الانتقال إلى استوديو الألعاب', 'Open Game Studio')}
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="max-w-4xl mx-auto px-6 py-8 space-y-6">
      <div>
        <h1 className="font-display text-2xl font-bold text-slate-900">
          {t(locale, 'سجل الإصدارات (Version History)', 'Project Version History')}
        </h1>
        <p className="text-xs text-slate-500 mt-1">
          {t(
            locale,
            'كل عملية إنشاء أو تعديل بالبرومبت تُحفظ كنسخة كاملة على القرص تتيح الرجوع الفوري لأي إصدار سابق.',
            'Every generation and prompt modification is stored as a full snapshot on disk for instant rollback.'
          )}
        </p>
      </div>

      <div className="bg-white border border-slate-200 rounded-xl divide-y divide-slate-200">
        {activeProject.history.map((snap, idx) => (
          <div key={snap.versionId} className="p-5 flex flex-wrap items-start justify-between gap-4">
            <div className="space-y-1.5 min-w-0 flex-1">
              <div className="flex flex-wrap items-center gap-2 text-xs font-mono" dir="ltr">
                <span className="font-bold text-slate-900">{snap.versionId}</span>
                <span aria-hidden="true" className="text-slate-300">·</span>
                <span className="text-[#7C3AED] font-semibold uppercase">{snap.kind}</span>
                <span aria-hidden="true" className="text-slate-300">·</span>
                <span className="text-slate-500 tabular-nums">{new Date(snap.createdAt).toLocaleString()}</span>
                {idx === 0 && (
                  <>
                    <span aria-hidden="true" className="text-slate-300">·</span>
                    <span className="text-emerald-700 font-semibold">CURRENT</span>
                  </>
                )}
              </div>

              <p className="text-sm text-slate-800">{snap.prompt}</p>

              <div className="text-xs font-mono text-slate-500 truncate" dir="ltr">
                Changed ({snap.changedFiles.length}): {snap.changedFiles.slice(0, 5).join(', ')}
                {snap.changedFiles.length > 5 ? ` +${snap.changedFiles.length - 5} more` : ''}
              </div>
            </div>

            {idx > 0 && (
              <button
                type="button"
                disabled={restoringId === snap.versionId}
                onClick={() => onRestoreVersion(snap.versionId)}
                className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-lg border border-slate-200 hover:bg-slate-50 text-xs font-semibold text-slate-800 cursor-pointer whitespace-nowrap"
              >
                {restoringId === snap.versionId ? (
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                ) : (
                  <RotateCcw className="w-3.5 h-3.5" />
                )}
                <span>{t(locale, 'استعادة هذا الإصدار', 'Restore Snapshot')}</span>
              </button>
            )}
          </div>
        ))}
      </div>
    </div>
  );
};

/* ============================================================================
   SCREEN 12: SETTINGS
   ============================================================================ */
interface SettingsScreenProps {
  locale: Locale;
  onChangeLocale: (loc: Locale) => void;
  envInfo: {
    modelVerified: boolean;
    godotVersion: string;
    storageBytes: number;
    totalRamMb: number;
    freeRamMb: number;
    projectCount: number;
  };
  onResetEnvironment: () => Promise<void>;
}

export const SettingsScreen: React.FC<SettingsScreenProps> = ({
  locale,
  onChangeLocale,
  envInfo,
  onResetEnvironment,
}) => {
  const [resetting, setResetting] = useState(false);

  return (
    <div className="max-w-4xl mx-auto px-6 py-8 space-y-6">
      <div>
        <h1 className="font-display text-2xl font-bold text-slate-900">
          {t(locale, 'إعدادات الاستوديو والبيئة', 'Studio & Environment Settings')}
        </h1>
        <p className="text-xs text-slate-500 mt-1">
          {t(locale, 'إدارة اللغة، حالة النموذج المحلي، إصدار محرك Godot، ومستودع GitHub لنظام Android.', 'Manage interface language, AI runtime status, active Godot version, and Android repository exports.')}
        </p>
      </div>

      <section className="bg-white border border-slate-200 rounded-xl divide-y divide-slate-100">
        <div className="p-5 flex flex-wrap items-center justify-between gap-4">
          <div>
            <div className="text-sm font-bold text-slate-900">{t(locale, 'لغة الواجهة', 'Interface Language')}</div>
            <div className="text-xs text-slate-500 mt-0.5">
              {t(locale, 'تبديل فوري بين العربية (RTL) والإنجليزية (LTR)', 'Switch immediately between Arabic (RTL) and English (LTR)')}
            </div>
          </div>
          <div className="inline-flex p-1 bg-slate-100 rounded-lg gap-1">
            <button
              type="button"
              onClick={() => onChangeLocale('ar')}
              className={`px-3.5 py-1.5 rounded-md text-xs font-semibold cursor-pointer ${
                locale === 'ar' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
              }`}
            >
              العربية
            </button>
            <button
              type="button"
              onClick={() => onChangeLocale('en')}
              className={`px-3.5 py-1.5 rounded-md text-xs font-semibold cursor-pointer ${
                locale === 'en' ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
              }`}
            >
              English
            </button>
          </div>
        </div>

        <div className="p-5 grid grid-cols-1 sm:grid-cols-3 gap-5 text-xs">
          <div className="flex items-start gap-2.5">
            <Cpu className="w-4 h-4 text-[#2563EB] shrink-0 mt-0.5" />
            <div>
              <div className="text-slate-500">{t(locale, 'ذاكرة النظام', 'Host System RAM')}</div>
              <div className="font-mono font-bold text-slate-900 mt-0.5 tabular-nums" dir="ltr">
                {envInfo.freeRamMb} MB free / {envInfo.totalRamMb} MB
              </div>
            </div>
          </div>
          <div className="flex items-start gap-2.5">
            <Layers className="w-4 h-4 text-[#7C3AED] shrink-0 mt-0.5" />
            <div>
              <div className="text-slate-500">{t(locale, 'المشاريع والتخزين المحلي', 'Local Storage & Projects')}</div>
              <div className="font-mono font-bold text-slate-900 mt-0.5 tabular-nums" dir="ltr">
                {envInfo.projectCount} project(s) · {formatBytes(envInfo.storageBytes)}
              </div>
            </div>
          </div>
          <div className="flex items-start gap-2.5">
            <CheckCircle2 className="w-4 h-4 text-emerald-600 shrink-0 mt-0.5" />
            <div>
              <div className="text-slate-500">{t(locale, 'حالة المحرك والنموذج', 'Runtime Status')}</div>
              <div className="font-mono font-bold text-slate-900 mt-0.5" dir="ltr">
                {envInfo.modelVerified ? 'AI Verified' : 'AI Pending'} · Godot {envInfo.godotVersion || 'Unset'}
              </div>
            </div>
          </div>
        </div>

        <div className="p-5 flex flex-wrap items-center justify-between gap-4">
          <div>
            <div className="text-sm font-bold text-slate-900">
              {t(locale, 'تصدير مستودع Android Kotlin الكامل لـ GitHub', 'Export Complete Android Kotlin GitHub Repository')}
            </div>
            <div className="text-xs text-slate-500 mt-0.5">
              {t(
                locale,
                'يحتوي على Gradle وKotlin وJetpack Compose وllama.cpp JNI وملف GitHub Actions لبناء APK دون أي مفاتيح سرية.',
                'Includes Gradle, Kotlin, Jetpack Compose, llama.cpp JNI, unit tests, and GitHub Actions APK workflow with zero committed secrets.'
              )}
            </div>
          </div>
          <a
            href="/api/android-repo/download-zip"
            className="inline-flex items-center gap-2 px-4 py-2 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-xs font-bold whitespace-nowrap"
          >
            <Download className="w-4 h-4" />
            <span>Download Android Repo (.zip)</span>
          </a>
        </div>

        <div className="p-5 flex flex-wrap items-center justify-between gap-4">
          <div>
            <div className="text-sm font-bold text-slate-900">
              {t(locale, 'إعادة تشغيل معالج تجهيز البيئة', 'Restart Environment Setup Wizard')}
            </div>
            <div className="text-xs text-slate-500 mt-0.5">
              {t(locale, 'يعيد عرض شاشة الترحيب وتنزيل النموذج واختيار المحرك دون حذف مشاريعك المحفوظة.', 'Re-runs Welcome, AI Model verification, and Engine setup without deleting saved projects.')}
            </div>
          </div>
          <button
            type="button"
            disabled={resetting}
            onClick={async () => {
              setResetting(true);
              await onResetEnvironment();
              setResetting(false);
            }}
            className="inline-flex items-center gap-2 px-4 py-2 rounded-lg border border-red-200 text-red-700 hover:bg-red-50 text-xs font-semibold cursor-pointer whitespace-nowrap"
          >
            <Trash2 className="w-3.5 h-3.5" />
            <span>{t(locale, 'إعادة التجهيز', 'Reset Setup State')}</span>
          </button>
        </div>
      </section>
    </div>
  );
};
