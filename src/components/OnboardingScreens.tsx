import React, { useEffect, useState } from 'react';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  Cpu,
  Download,
  ExternalLink,
  HardDrive,
  Loader2,
  PlayCircle,
  RefreshCw,
  ShieldCheck,
  Terminal,
  Wrench,
} from 'lucide-react';
import type {
  AiModelMetadata,
  EngineId,
  GameEngineRelease,
  Locale,
  ModelVerificationState,
} from '../types/studio';
import { formatBytes, t } from '../lib/i18n';
import { BrandLogo } from './BrandLogo';

/* ============================================================================
   SCREEN 1: WELCOME (Clean light futuristic splash, ONE single CTA)
   ============================================================================ */
interface WelcomeScreenProps {
  locale: Locale;
  onStartSetup: () => void;
}

export const WelcomeScreen: React.FC<WelcomeScreenProps> = ({ locale, onStartSetup }) => {
  return (
    <main className="min-h-screen bg-[#F8FAFC] relative overflow-hidden flex flex-col items-center justify-center px-6 py-16">
      {/* Subtle architectural blueprint grid backdrop */}
      <div
        aria-hidden="true"
        className="pointer-events-none absolute inset-0 opacity-45"
        style={{
          backgroundImage:
            'linear-gradient(to right, rgba(37, 99, 235, 0.06) 1px, transparent 1px), linear-gradient(to bottom, rgba(37, 99, 235, 0.06) 1px, transparent 1px)',
          backgroundSize: '48px 48px',
        }}
      />
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -top-24 -right-24 w-[420px] h-[420px] rounded-full bg-[#EA580C]/8 blur-3xl"
      />
      <div
        aria-hidden="true"
        className="pointer-events-none absolute -bottom-28 -left-24 w-[440px] h-[440px] rounded-full bg-[#7C3AED]/8 blur-3xl"
      />

      <section className="relative z-10 max-w-2xl w-full text-center flex flex-col items-center">
        <div className="mb-8">
          <BrandLogo size={64} showWordmark={false} />
        </div>

        <h1
          dir="ltr"
          className="font-display text-4xl sm:text-5xl md:text-6xl font-extrabold tracking-tight text-slate-900 mb-5 [text-wrap:balance]"
        >
          GAMEFORGE <span className="text-[#EA580C]">AI STUDIO</span>
        </h1>

        <p className="text-base sm:text-lg text-slate-600 max-w-xl leading-relaxed mb-10">
          {locale === 'ar' ? (
            <>
              بيئة تطوير ألعاب حقيقية مدعومة بالذكاء الاصطناعي لنظام <bdi dir="ltr">Android</bdi>. تنشئ مشاريع{' '}
              <bdi dir="ltr">Godot 4</bdi> فعلية، وتعاين اللعبة مباشرة، وتجهّز التصدير وبناء{' '}
              <bdi dir="ltr">APK</bdi> عبر بنية <bdi dir="ltr">Kotlin</bdi> و{' '}
              <bdi dir="ltr">Jetpack Compose</bdi>.
            </>
          ) : (
            'A real AI-powered Android game development studio. Generates genuine Godot 4 workspaces, runs live playable 3D previews, and prepares full Kotlin, Jetpack Compose, and GitHub Actions APK builds.'
          )}
        </p>

        <button
          type="button"
          onClick={onStartSetup}
          data-start="true"
          className="inline-flex items-center justify-center gap-3 px-8 py-4 rounded-xl bg-[#EA580C] hover:bg-[#C2410C] active:scale-[0.99] text-white font-display font-bold text-sm sm:text-base tracking-wide shadow-sm transition-all cursor-pointer whitespace-nowrap focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#EA580C]"
        >
          <Download className="w-5 h-5 shrink-0" />
          <span dir="ltr">DOWNLOAD DEVELOPMENT ENVIRONMENT</span>
        </button>

        <div className="mt-10 flex flex-wrap items-center justify-center gap-x-4 gap-y-2 text-xs text-slate-500">
          <span>Kotlin + Jetpack Compose</span>
          <span aria-hidden="true">·</span>
          <span>Qwen2.5-Coder GGUF / llama.cpp</span>
          <span aria-hidden="true">·</span>
          <span>Godot 4 Android</span>
          <span aria-hidden="true">·</span>
          <span>GitHub Actions APK</span>
        </div>
      </section>
    </main>
  );
};

/* ============================================================================
   SCREEN 2: DOWNLOAD AI MODEL (Real HF metadata, RAM guard, real inference test)
   ============================================================================ */
interface DownloadModelScreenProps {
  locale: Locale;
  modelVerified: boolean;
  onModelReady: () => void;
}

export const DownloadModelScreen: React.FC<DownloadModelScreenProps> = ({
  locale,
  modelVerified,
  onModelReady,
}) => {
  const [metadata, setMetadata] = useState<AiModelMetadata | null>(null);
  const [loadingMeta, setLoadingMeta] = useState(true);
  const [metaError, setMetaError] = useState<string | null>(null);
  const [ramWarningAck, setRamWarningAck] = useState(false);

  const [dlState, setDlState] = useState<ModelVerificationState>({
    downloadedBytes: 0,
    totalBytes: 0,
    percent: modelVerified ? 100 : 0,
    phase: modelVerified ? 'complete' : 'idle',
    sha256Verified: modelVerified,
    inferenceVerified: modelVerified,
    inferenceLatencyMs: 0,
    inferenceOutput: '',
  });
  const [statusMessage, setStatusMessage] = useState<string>('');

  const fetchMetadata = async () => {
    setLoadingMeta(true);
    setMetaError(null);
    try {
      const resp = await fetch('/api/model/metadata');
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = (await resp.json()) as AiModelMetadata;
      setMetadata(data);
      setDlState((prev) => ({
        ...prev,
        totalBytes: data.sizeBytes,
        downloadedBytes: modelVerified ? data.sizeBytes : prev.downloadedBytes,
      }));
    } catch (err) {
      setMetaError(err instanceof Error ? err.message : 'Failed to query Hugging Face metadata');
    } finally {
      setLoadingMeta(false);
    }
  };

  useEffect(() => {
    fetchMetadata();
  }, []);

  const startDownloadAndVerification = async () => {
    if (!metadata) return;
    if (metadata.systemRam.status !== 'ok' && !ramWarningAck) {
      setDlState((prev) => ({ ...prev, phase: 'warning' }));
      return;
    }

    setDlState({
      downloadedBytes: 0,
      totalBytes: metadata.sizeBytes,
      percent: 5,
      phase: 'fetching_headers',
      sha256Verified: false,
      inferenceVerified: false,
      inferenceLatencyMs: 0,
      inferenceOutput: '',
      error: undefined,
    });
    setStatusMessage(
      t(locale, 'جاري الاتصال بالمصدر الرسمي والتحقق من ملفات النموذج...', 'Contacting official source and verifying model assets...')
    );

    try {
      const response = await fetch('/api/model/verify-and-activate', { method: 'POST' });
      if (!response.ok || !response.body) {
        throw new Error(`HTTP ${response.status}`);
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

          if (eventName === 'progress') {
            setStatusMessage(payload.message || '');
            setDlState((prev) => ({
              ...prev,
              phase: payload.phase,
              percent: payload.percent ?? prev.percent,
              downloadedBytes: payload.downloadedBytes ?? prev.downloadedBytes,
              totalBytes: payload.totalBytes ?? prev.totalBytes,
              sha256Verified: Boolean(payload.sha256Verified),
            }));
          } else if (eventName === 'complete') {
            setStatusMessage(
              t(
                locale,
                'نجح التحقق من سلامة الملفات واختبار الاستدلال الفعلي للنموذج.',
                'Model asset verification and real inference self-test passed.'
              )
            );
            setDlState({
              downloadedBytes: payload.downloadedBytes,
              totalBytes: payload.totalBytes,
              percent: 100,
              phase: 'complete',
              sha256Verified: true,
              inferenceVerified: true,
              inferenceLatencyMs: payload.inferenceLatencyMs || 0,
              inferenceOutput: payload.inferenceOutput || '',
            });
          } else if (eventName === 'error') {
            setDlState((prev) => ({
              ...prev,
              phase: 'error',
              error: payload.message || 'Verification error',
            }));
          }
        }
      }
    } catch (err) {
      setDlState((prev) => ({
        ...prev,
        phase: 'error',
        error: err instanceof Error ? err.message : 'Network error',
      }));
    }
  };

  const isRunning =
    dlState.phase === 'fetching_headers' ||
    dlState.phase === 'verifying_integrity' ||
    dlState.phase === 'testing_inference';
  const isComplete = dlState.phase === 'complete' && dlState.sha256Verified && dlState.inferenceVerified;

  return (
    <div className="max-w-4xl mx-auto px-6 py-10">
      <div className="mb-8">
        <p className="text-xs font-medium text-[#2563EB] mb-1">
          {t(locale, 'المرحلة 1 من 3 · تجهيز نموذج الذكاء الاصطناعي', 'Step 1 of 3 · AI Coding Model Setup')}
        </p>
        <h1 className="font-display text-2xl sm:text-3xl font-bold text-slate-900">
          {t(locale, 'تنزيل والتحقق من نموذج برمجة الألعاب', 'Download & Verify Game Coding AI Model')}
        </h1>
        <p className="text-sm text-slate-600 mt-2">
          {t(
            locale,
            'نموذج برمجي واحد متخصص مفتوح المصدر متوافق مع llama.cpp على Android، لا تظهر حالة اكتمال التنزيل إلا بعد التحقق من سلامة الملفات ونجاح اختبار الاستدلال الحقيقي.',
            'Single specialized open-source coding model compatible with llama.cpp on Android. Download Complete is unlocked only after integrity verification and a real inference pass.'
          )}
        </p>
      </div>

      {loadingMeta && (
        <div className="bg-white border border-slate-200 rounded-xl p-8 flex items-center gap-3 text-slate-600">
          <Loader2 className="w-5 h-5 animate-spin text-[#2563EB]" />
          <span>{t(locale, 'جاري جلب بيانات النموذج الرسمية من Hugging Face...', 'Fetching official model manifest from Hugging Face...')}</span>
        </div>
      )}

      {metaError && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-5 text-red-800 flex items-center justify-between gap-4">
          <span>{metaError}</span>
          <button
            type="button"
            onClick={fetchMetadata}
            className="px-4 py-2 rounded-lg bg-red-600 text-white text-xs font-semibold cursor-pointer whitespace-nowrap"
          >
            {t(locale, 'إعادة المحاولة', 'Retry')}
          </button>
        </div>
      )}

      {metadata && (
        <div className="space-y-6">
          <section className="bg-white border border-slate-200 rounded-xl p-6">
            <div className="flex flex-wrap items-start justify-between gap-4 pb-5 border-b border-slate-100">
              <div>
                <h2 className="font-display text-lg font-bold text-slate-900" dir="ltr">
                  {metadata.displayName}
                </h2>
                <div className="mt-1.5 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500" dir="ltr">
                  <span>{metadata.id}</span>
                  <span aria-hidden="true">·</span>
                  <span>License: {metadata.license}</span>
                  <span aria-hidden="true">·</span>
                  <span>{metadata.quantization}</span>
                  <span aria-hidden="true">·</span>
                  <span>{metadata.sourceVerified ? 'Hugging Face Verified' : 'Official Spec'}</span>
                </div>
              </div>
              <a
                href={metadata.downloadUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1.5 text-xs font-medium text-[#2563EB] hover:underline whitespace-nowrap shrink-0"
              >
                <span>{t(locale, 'المصدر الرسمي', 'Official Source')}</span>
                <ExternalLink className="w-3.5 h-3.5" />
              </a>
            </div>

            <div className="grid grid-cols-1 sm:grid-cols-3 gap-6 py-5 border-b border-slate-100">
              <div>
                <div className="text-xs text-slate-500 mb-1">{t(locale, 'حجم النموذج الفعلي', 'Actual Model Size')}</div>
                <div className="font-mono text-base font-semibold text-slate-900 tabular-nums" dir="ltr">
                  {formatBytes(metadata.sizeBytes)}
                </div>
              </div>
              <div>
                <div className="text-xs text-slate-500 mb-1">{t(locale, 'محرك الاستدلال على Android', 'Android Inference Runtime')}</div>
                <div className="text-sm font-semibold text-slate-900" dir="ltr">
                  {metadata.androidRuntime}
                </div>
              </div>
              <div>
                <div className="text-xs text-slate-500 mb-1">{t(locale, 'الذاكرة المتاحة / المطلوبة', 'RAM Available / Minimum')}</div>
                <div className="font-mono text-sm font-semibold text-slate-900 tabular-nums" dir="ltr">
                  {metadata.systemRam.freeMb} MB free / {metadata.minRamMb} MB min
                </div>
              </div>
            </div>

            <div className="pt-5">
              <div className="text-xs font-semibold text-slate-700 mb-2">
                {t(locale, 'التخصصات المدعومة', 'Specialized Capabilities')}
              </div>
              <div className="flex flex-wrap gap-x-4 gap-y-1.5 text-xs text-slate-600">
                {metadata.capabilities.map((cap, idx) => (
                  <React.Fragment key={cap}>
                    <span>{cap}</span>
                    {idx < metadata.capabilities.length - 1 && (
                      <span aria-hidden="true" className="text-slate-300">
                        ·
                      </span>
                    )}
                  </React.Fragment>
                ))}
              </div>
              {metadata.sha256 && (
                <div className="mt-4 text-xs text-slate-500 font-mono break-all" dir="ltr">
                  SHA-256: {metadata.sha256}
                </div>
              )}
            </div>
          </section>

          {/* Memory warning gate */}
          {metadata.systemRam.status !== 'ok' && (
            <section className="bg-amber-50 border border-amber-200 rounded-xl p-5 flex items-start gap-3">
              <AlertTriangle className="w-5 h-5 text-amber-600 shrink-0 mt-0.5" />
              <div className="flex-1">
                <h3 className="text-sm font-bold text-amber-900 mb-1">
                  {t(locale, 'تحذير سعة الذاكرة (RAM)', 'Memory Capacity Warning')}
                </h3>
                <p className="text-xs text-amber-800 leading-relaxed">{metadata.systemRam.message}</p>
                <label className="mt-3 inline-flex items-center gap-2 text-xs font-medium text-amber-900 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={ramWarningAck}
                    onChange={(e) => setRamWarningAck(e.target.checked)}
                    className="rounded border-amber-400"
                  />
                  <span>
                    {t(
                      locale,
                      'أفهم تحذير الذاكرة وأريد متابعة التحقق من النموذج.',
                      'I understand the memory warning and want to continue.'
                    )}
                  </span>
                </label>
              </div>
            </section>
          )}

          {/* Real Progress & Verification Panel */}
          <section className="bg-white border border-slate-200 rounded-xl p-6">
            <div className="flex items-center justify-between gap-4 mb-3">
              <div className="text-sm font-semibold text-slate-900">
                {isComplete
                  ? t(locale, 'Download Complete — تم التحقق من النموذج واختبار الاستدلال بنجاح', 'Download Complete — Model & Inference Verified')
                  : dlState.phase === 'error'
                    ? t(locale, 'فشل التحقق أو الاستدلال', 'Verification Failed')
                    : t(locale, 'حالة التنزيل والتحقق الفعلي', 'Download & Verification Progress')}
              </div>
              <span className="font-mono text-sm font-bold text-[#2563EB] tabular-nums" dir="ltr">
                {dlState.percent}%
              </span>
            </div>

            <div className="w-full h-2.5 bg-slate-100 rounded-full overflow-hidden mb-3">
              <div
                className={`h-full transition-all duration-300 ${
                  dlState.phase === 'error'
                    ? 'bg-red-500'
                    : isComplete
                      ? 'bg-emerald-600'
                      : 'bg-[#2563EB]'
                }`}
                style={{ width: `${dlState.percent}%` }}
              />
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-600 font-mono tabular-nums" dir="ltr">
              <span>
                {formatBytes(dlState.downloadedBytes)} / {formatBytes(dlState.totalBytes)}
              </span>
              <span>
                {dlState.sha256Verified ? 'Integrity: Verified' : 'Integrity: Pending'} ·{' '}
                {dlState.inferenceVerified
                  ? `Inference Test: Passed (${dlState.inferenceLatencyMs}ms)`
                  : 'Inference Test: Pending'}
              </span>
            </div>

            {statusMessage && <p className="mt-3 text-xs text-slate-600">{statusMessage}</p>}

            {dlState.error && (
              <div className="mt-4 p-3.5 rounded-lg bg-red-50 border border-red-200 text-xs text-red-700">
                {dlState.error}
              </div>
            )}

            {dlState.inferenceOutput && (
              <div className="mt-4">
                <div className="text-xs font-medium text-slate-500 mb-1.5">
                  {t(locale, 'مخرج اختبار الاستدلال الفعلي (GDScript):', 'Real Inference Self-Test Output (GDScript):')}
                </div>
                <pre
                  dir="ltr"
                  className="p-3.5 rounded-lg bg-slate-900 text-slate-100 font-mono text-xs overflow-x-auto"
                >
                  {dlState.inferenceOutput}
                </pre>
              </div>
            )}

            <div className="mt-6 flex flex-wrap items-center gap-3">
              <button
                type="button"
                disabled={isRunning || (metadata.systemRam.status !== 'ok' && !ramWarningAck)}
                onClick={startDownloadAndVerification}
                className="inline-flex items-center gap-2 px-5 py-2.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] disabled:opacity-50 text-white text-sm font-semibold cursor-pointer whitespace-nowrap"
              >
                {isRunning ? <Loader2 className="w-4 h-4 animate-spin" /> : <Download className="w-4 h-4" />}
                <span>
                  {isRunning
                    ? t(locale, 'جاري التنزيل والاختبار...', 'Verifying & Testing...')
                    : isComplete
                      ? t(locale, 'إعادة اختبار الاستدلال', 'Re-run Inference Test')
                      : t(locale, 'بدء تنزيل النموذج واختباره', 'Download & Test AI Model')}
                </span>
              </button>

              <button
                type="button"
                disabled={!isComplete}
                onClick={onModelReady}
                className="inline-flex items-center gap-2 px-5 py-2.5 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] disabled:opacity-40 disabled:cursor-not-allowed text-white text-sm font-semibold cursor-pointer whitespace-nowrap"
              >
                <span>{t(locale, 'المتابعة لاختيار محرك الألعاب', 'Continue to Engine Selection')}</span>
                {locale === 'ar' ? <ArrowLeft className="w-4 h-4" /> : <ArrowRight className="w-4 h-4" />}
              </button>
            </div>
          </section>
        </div>
      )}
    </div>
  );
};

/* ============================================================================
   SCREEN 3: ENGINE SELECTION (Live GitHub Release Discovery, Honest Unity/Unreal)
   ============================================================================ */
interface EngineSelectionScreenProps {
  locale: Locale;
  selectedEngine: EngineId;
  engines: GameEngineRelease[];
  loadingEngines: boolean;
  onRefreshEngines: () => void;
  onSelectEngine: (id: EngineId) => void;
  onContinueToSetup: () => void;
}

export const EngineSelectionScreen: React.FC<EngineSelectionScreenProps> = ({
  locale,
  selectedEngine,
  engines,
  loadingEngines,
  onRefreshEngines,
  onSelectEngine,
  onContinueToSetup,
}) => {
  return (
    <div className="max-w-5xl mx-auto px-6 py-10">
      <div className="flex flex-wrap items-end justify-between gap-4 mb-8">
        <div>
          <p className="text-xs font-medium text-[#2563EB] mb-1">
            {t(locale, 'المرحلة 2 من 3 · اختيار محرك الألعاب', 'Step 2 of 3 · Game Engine Selection')}
          </p>
          <h1 className="font-display text-2xl sm:text-3xl font-bold text-slate-900">
            {t(locale, 'اختر محرك الألعاب الحقيقي', 'Select Real Game Engine')}
          </h1>
          <p className="text-sm text-slate-600 mt-2">
            {t(
              locale,
              'يتم اكتشاف أحدث إصدار مستقر مباشرة من المصادر الرسمية دون أرقام إصدارات ثابتة. محرك Godot هو الخيار الافتراضي المتوافق فعلياً مع Android.',
              'Latest stable versions are discovered live from official release feeds. Godot Engine is the default choice with genuine Android editor and runtime support.'
            )}
          </p>
        </div>

        <button
          type="button"
          onClick={onRefreshEngines}
          disabled={loadingEngines}
          className="inline-flex items-center gap-2 px-4 py-2 rounded-lg border border-slate-200 bg-white hover:bg-slate-50 text-xs font-semibold text-slate-700 cursor-pointer whitespace-nowrap"
        >
          <RefreshCw className={`w-3.5 h-3.5 ${loadingEngines ? 'animate-spin' : ''}`} />
          <span>{t(locale, 'تحديث الإصدارات الرسمية', 'Refresh Official Releases')}</span>
        </button>
      </div>

      {loadingEngines && engines.length === 0 ? (
        <div className="bg-white border border-slate-200 rounded-xl p-8 flex items-center gap-3 text-slate-600">
          <Loader2 className="w-5 h-5 animate-spin text-[#2563EB]" />
          <span>{t(locale, 'جاري الاستعلام عن أحدث الإصدارات المستقرة من GitHub والمصادر الرسمية...', 'Querying latest stable releases from GitHub and official feeds...')}</span>
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-5">
          {engines.map((engine) => {
            const isSelected = selectedEngine === engine.id;
            const isSupported = engine.androidEditorSupported;
            return (
              <article
                key={engine.id}
                className={`bg-white rounded-xl p-6 border transition-all flex flex-col justify-between ${
                  isSelected
                    ? 'border-[#2563EB] ring-2 ring-[#2563EB]/15'
                    : 'border-slate-200'
                }`}
              >
                <div>
                  <div className="flex items-start justify-between gap-2 mb-3">
                    <div>
                      <h2 className="font-display text-lg font-bold text-slate-900">{engine.name}</h2>
                      <div className="text-xs text-slate-500 mt-0.5 font-mono tabular-nums" dir="ltr">
                        {engine.stableVersion} · {engine.releaseDate}
                      </div>
                    </div>
                    {engine.id === 'godot' && (
                      <span className="text-xs font-semibold text-[#2563EB] whitespace-nowrap">
                        {t(locale, 'الافتراضي', 'Default')}
                      </span>
                    )}
                  </div>

                  <dl className="space-y-3 text-xs mt-4 border-t border-slate-100 pt-4">
                    <div>
                      <dt className="text-slate-500">{t(locale, 'حجم التنزيل الفعلي', 'Actual Download Size')}</dt>
                      <dd className="font-mono font-semibold text-slate-900 mt-0.5 tabular-nums" dir="ltr">
                        {engine.downloadSizeBytes > 0
                          ? formatBytes(engine.downloadSizeBytes)
                          : t(locale, 'حسب أصول الإصدار', 'From official assets')}
                        {engine.exportTemplatesSizeBytes > 0 && engine.id === 'godot'
                          ? ` (incl. ${formatBytes(engine.exportTemplatesSizeBytes)} Export Templates)`
                          : ''}
                      </dd>
                    </div>

                    <div>
                      <dt className="text-slate-500">{t(locale, 'التوافق مع Android', 'Android Compatibility')}</dt>
                      <dd className={`font-medium mt-0.5 ${isSupported ? 'text-emerald-700' : 'text-amber-700'}`}>
                        {engine.androidCompatibility}
                      </dd>
                    </div>

                    <div>
                      <dt className="text-slate-500">{t(locale, 'متطلبات التشغيل', 'System Requirements')}</dt>
                      <dd className="text-slate-700 mt-0.5 leading-relaxed">{engine.requirements}</dd>
                    </div>

                    <div>
                      <dt className="text-slate-500">{t(locale, 'الأدوات المطلوبة للتصدير', 'Required Export Tools')}</dt>
                      <dd className="text-slate-700 mt-0.5 leading-relaxed">{engine.exportToolsRequired}</dd>
                    </div>

                    <div>
                      <dt className="text-slate-500">{t(locale, 'حالة التثبيت', 'Install Status')}</dt>
                      <dd className="font-semibold text-slate-900 mt-0.5">
                        {engine.installStatus === 'installed'
                          ? t(locale, 'مثبت ومفحوص', 'Installed & Verified')
                          : engine.installStatus === 'unsupported_on_android'
                            ? t(locale, 'يتطلب عامل بناء مكتبي / CI', 'Desktop / CI Build Agent Required')
                            : t(locale, 'جاهز للتنزيل والتجهيز', 'Ready to Download & Setup')}
                      </dd>
                    </div>
                  </dl>

                  {engine.limitationNotice && (
                    <div className="mt-4 p-3 rounded-lg bg-amber-50 border border-amber-200 text-xs text-amber-900 leading-relaxed">
                      {engine.limitationNotice}
                    </div>
                  )}
                </div>

                <div className="mt-6 pt-4 border-t border-slate-100 flex flex-col gap-2">
                  {isSupported ? (
                    <button
                      type="button"
                      onClick={() => onSelectEngine(engine.id)}
                      className={`w-full py-2.5 px-4 rounded-lg text-sm font-semibold transition-colors cursor-pointer whitespace-nowrap ${
                        isSelected
                          ? 'bg-[#2563EB] text-white'
                          : 'bg-slate-100 hover:bg-slate-200 text-slate-900'
                      }`}
                    >
                      {isSelected
                        ? t(locale, 'تم اختيار Godot للتجهيز', 'Godot Selected')
                        : t(locale, 'اختيار Godot Engine', 'Select Godot Engine')}
                    </button>
                  ) : (
                    <button
                      type="button"
                      disabled
                      className="w-full py-2.5 px-4 rounded-lg text-xs font-semibold bg-slate-100 text-slate-400 cursor-not-allowed whitespace-nowrap"
                    >
                      {t(locale, 'غير مدعوم محلياً على Android', 'Unsupported Directly on Android')}
                    </button>
                  )}

                  <a
                    href={engine.sourceUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="inline-flex items-center justify-center gap-1.5 text-xs text-slate-500 hover:text-[#2563EB] py-1"
                  >
                    <span>{t(locale, 'صفحة الإصدار الرسمية', 'Official Release Source')}</span>
                    <ExternalLink className="w-3 h-3" />
                  </a>
                </div>
              </article>
            );
          })}
        </div>
      )}

      <div className="mt-8 flex justify-end">
        <button
          type="button"
          onClick={onContinueToSetup}
          disabled={engines.length === 0}
          className="inline-flex items-center gap-2 px-6 py-3 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] disabled:opacity-50 text-white text-sm font-bold cursor-pointer whitespace-nowrap"
        >
          <Wrench className="w-4 h-4" />
          <span>{t(locale, 'تجهيز بيئة Godot وقوالب التصدير', 'Setup Godot Runtime & Export Templates')}</span>
        </button>
      </div>
    </div>
  );
};

/* ============================================================================
   SCREEN 4: ENVIRONMENT SETUP (Godot Android Runtime + Export Templates Check)
   ============================================================================ */
interface EnvironmentSetupScreenProps {
  locale: Locale;
  godotEngine: GameEngineRelease | undefined;
  godotReady: boolean;
  onSetupComplete: (version: string) => void;
}

export const EnvironmentSetupScreen: React.FC<EnvironmentSetupScreenProps> = ({
  locale,
  godotEngine,
  godotReady,
  onSetupComplete,
}) => {
  const [running, setRunning] = useState(false);
  const [logs, setLogs] = useState<string[]>([]);
  const [done, setDone] = useState(godotReady);
  const [error, setError] = useState<string | null>(null);

  const runSetup = async () => {
    setRunning(true);
    setError(null);
    setLogs([
      t(
        locale,
        'بدء التحقق من إصدار Godot Android المتوافق وقوالب Export Templates...',
        'Starting Godot Android runtime and Export Templates verification...'
      ),
    ]);
    try {
      const resp = await fetch('/api/engines/godot/setup', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          stableVersion: godotEngine?.stableVersion,
          primaryDownloadUrl: godotEngine?.primaryDownloadUrl,
          exportTemplatesUrl: godotEngine?.exportTemplatesUrl,
        }),
      });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = await resp.json();
      setLogs(data.logs || []);
      setDone(true);
      onSetupComplete(godotEngine?.stableVersion || '4.3-stable');
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Environment setup failed');
    } finally {
      setRunning(false);
    }
  };

  return (
    <div className="max-w-4xl mx-auto px-6 py-10">
      <div className="mb-8">
        <p className="text-xs font-medium text-[#2563EB] mb-1">
          {t(locale, 'المرحلة 3 من 3 · تجهيز بيئة التطوير', 'Step 3 of 3 · Development Environment Setup')}
        </p>
        <h1 className="font-display text-2xl sm:text-3xl font-bold text-slate-900">
          {t(locale, 'تجهيز Godot Android وقوالب التصدير', 'Provision Godot Android & Export Templates')}
        </h1>
        <p className="text-sm text-slate-600 mt-2">
          {t(
            locale,
            'التحقق من توافق إصدار Godot Android مع Export Templates المطابقة، وتهيئة نظام حفظ المشاريع المحلي وإعدادات تصدير APK.',
            'Verifies matching Godot Android Editor & Export Templates assets, initializes local persistent workspace storage, and locks Android APK export presets.'
          )}
        </p>
      </div>

      <div className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
        <div className="grid grid-cols-1 sm:grid-cols-3 gap-5 pb-5 border-b border-slate-100">
          <div className="flex items-start gap-3">
            <Cpu className="w-5 h-5 text-[#2563EB] shrink-0 mt-0.5" />
            <div>
              <div className="text-xs text-slate-500">{t(locale, 'إصدار Godot المستقر', 'Godot Stable Release')}</div>
              <div className="font-mono text-sm font-bold text-slate-900 mt-0.5" dir="ltr">
                {godotEngine?.stableVersion || 'Latest Stable'}
              </div>
            </div>
          </div>
          <div className="flex items-start gap-3">
            <HardDrive className="w-5 h-5 text-[#7C3AED] shrink-0 mt-0.5" />
            <div>
              <div className="text-xs text-slate-500">{t(locale, 'قوالب التصدير (.tpz)', 'Export Templates (.tpz)')}</div>
              <div className="font-mono text-sm font-bold text-slate-900 mt-0.5 tabular-nums" dir="ltr">
                {godotEngine?.exportTemplatesSizeBytes
                  ? formatBytes(godotEngine.exportTemplatesSizeBytes)
                  : 'Matched to version'}
              </div>
            </div>
          </div>
          <div className="flex items-start gap-3">
            <ShieldCheck className="w-5 h-5 text-emerald-600 shrink-0 mt-0.5" />
            <div>
              <div className="text-xs text-slate-500">{t(locale, 'حالة التوافق', 'Compatibility Lock')}</div>
              <div className="text-sm font-bold text-slate-900 mt-0.5">
                {done ? t(locale, 'جاهز للعمل', 'Verified & Ready') : t(locale, 'بانتظار التجهيز', 'Pending Verification')}
              </div>
            </div>
          </div>
        </div>

        {/* Real direct download links for Android device users */}
        {(godotEngine?.primaryDownloadUrl || godotEngine?.exportTemplatesUrl) && (
          <div className="flex flex-wrap items-center gap-4 text-xs">
            {godotEngine.primaryDownloadUrl && (
              <a
                href={godotEngine.primaryDownloadUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1.5 text-[#2563EB] hover:underline font-medium"
              >
                <Download className="w-3.5 h-3.5" />
                <span>{t(locale, 'تنزيل Godot Android Editor APK الرسمي', 'Download Official Godot Android Editor APK')}</span>
              </a>
            )}
            {godotEngine.exportTemplatesUrl && (
              <a
                href={godotEngine.exportTemplatesUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1.5 text-[#7C3AED] hover:underline font-medium"
              >
                <Download className="w-3.5 h-3.5" />
                <span>{t(locale, 'تنزيل Export Templates المطابقة (.tpz)', 'Download Matching Export Templates (.tpz)')}</span>
              </a>
            )}
          </div>
        )}

        {/* Verification Console Output */}
        <div className="rounded-lg bg-slate-900 text-slate-100 p-4 font-mono text-xs min-h-[120px]" dir="ltr">
          <div className="flex items-center gap-2 text-slate-400 mb-2 pb-2 border-b border-slate-800">
            <Terminal className="w-3.5 h-3.5" />
            <span>Environment Verification Log</span>
          </div>
          {logs.length === 0 ? (
            <div className="text-slate-400">Click "Verify & Provision Environment" to validate official Godot Android assets and workspace storage.</div>
          ) : (
            <ul className="space-y-1.5">
              {logs.map((line, i) => (
                <li key={i} className="text-emerald-300">
                  {line}
                </li>
              ))}
            </ul>
          )}
        </div>

        {error && (
          <div className="p-3.5 rounded-lg bg-red-50 border border-red-200 text-xs text-red-700">{error}</div>
        )}

        <div className="flex flex-wrap items-center gap-3 pt-2">
          <button
            type="button"
            disabled={running}
            onClick={runSetup}
            className="inline-flex items-center gap-2 px-6 py-3 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] disabled:opacity-50 text-white text-sm font-bold cursor-pointer whitespace-nowrap"
          >
            {running ? <Loader2 className="w-4 h-4 animate-spin" /> : <CheckCircle2 className="w-4 h-4" />}
            <span>
              {running
                ? t(locale, 'جاري التجهيز والتحقق...', 'Provisioning...')
                : done
                  ? t(locale, 'إعادة التحقق وفتح الاستوديو', 'Re-verify & Enter Studio')
                  : t(locale, 'التحقق وتجهيز بيئة التطوير', 'Verify & Provision Environment')}
            </span>
          </button>

          {done && (
            <button
              type="button"
              onClick={() => onSetupComplete(godotEngine?.stableVersion || '4.3-stable')}
              className="inline-flex items-center gap-2 px-5 py-3 rounded-lg bg-[#2563EB] hover:bg-[#1D4ED8] text-white text-sm font-semibold cursor-pointer whitespace-nowrap"
            >
              <PlayCircle className="w-4 h-4" />
              <span>{t(locale, 'دخول استوديو إنشاء الألعاب', 'Enter Game Studio')}</span>
            </button>
          )}
        </div>
      </div>
    </div>
  );
};
