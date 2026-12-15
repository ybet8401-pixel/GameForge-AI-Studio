import type { Locale, ScreenId } from '../types/studio';

export function formatBytes(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let idx = 0;
  let val = bytes;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx++;
  }
  return `${val.toFixed(idx >= 2 ? 2 : 1)} ${units[idx]}`;
}

export const SCREEN_LABELS: Record<ScreenId, { ar: string; en: string }> = {
  welcome: { ar: 'الترحيب', en: 'Welcome' },
  download_model: { ar: 'تنزيل نموذج الذكاء الاصطناعي', en: 'Download AI Model' },
  engine_selection: { ar: 'اختيار محرك الألعاب', en: 'Engine Selection' },
  environment_setup: { ar: 'تجهيز بيئة التطوير', en: 'Environment Setup' },
  game_studio: { ar: 'استوديو الألعاب', en: 'Game Studio' },
  project_explorer: { ar: 'مستكشف المشروع', en: 'Project Explorer' },
  live_progress: { ar: 'تقدم البرمجة المباشر', en: 'Live Coding Progress' },
  game_preview: { ar: 'معاينة اللعبة الحقيقية', en: 'Game Preview' },
  build_console: { ar: 'وحدة البناء', en: 'Build Console' },
  apk_download: { ar: 'تصدير وتنزيل APK', en: 'APK Download' },
  project_history: { ar: 'سجل الإصدارات', en: 'Project History' },
  settings: { ar: 'الإعدادات', en: 'Settings' },
};

export const EXAMPLE_CAR_PROMPT_AR =
  'أنشئ لعبة سيارات ثلاثية الأبعاد واقعية بعالم مفتوح، مع طرق ومدن ومبانٍ وفيزياء سيارات ونظام قيادة واقعي وكاميرات متعددة.';

export const EXAMPLE_MODIFY_PROMPT_AR =
  'اجعل السيارات أكثر واقعية، وحسّن نظام التعليق، وأضف انعكاسات واقعية، وحسّن الإضاءة.';

export function t(locale: Locale, ar: string, en: string): string {
  return locale === 'ar' ? ar : en;
}
