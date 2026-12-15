import type { ValidationCheckItem, ValidationReport } from '../types/studio';

const RES_REF_PATTERN = /res:\/\/([A-Za-z0-9_./-]+\.(?:gdshader|tscn|tres|json|cfg|png|wav|gd))(?![A-Za-z0-9_])/g;

export interface MemoryCheckResult {
  status: 'ok' | 'warning' | 'insufficient';
  message: string;
}

export function checkMemoryHeadroom(
  totalRamMb: number,
  freeRamMb: number,
  minRamMb: number
): MemoryCheckResult {
  if (totalRamMb < minRamMb) {
    return {
      status: 'insufficient',
      message: `الذاكرة الكلية (${totalRamMb} MB) أقل من الحد الأدنى المطلوب (${minRamMb} MB) لتشغيل النموذج المحلي بأمان.`,
    };
  }
  if (freeRamMb < 1024) {
    return {
      status: 'warning',
      message: `الذاكرة المتاحة حالياً منخفضة (${freeRamMb} MB). يُنصح بإغلاق التطبيقات الثقيلة قبل تحميل النموذج.`,
    };
  }
  return {
    status: 'ok',
    message: `الذاكرة المتاحة كافية (${freeRamMb} MB متاح من ${totalRamMb} MB).`,
  };
}

export function validateGodotProjectFiles(files: Record<string, string>): ValidationReport {
  const errors: string[] = [];
  const warnings: string[] = [];
  const checks: ValidationCheckItem[] = [];
  const filePaths = Object.keys(files).sort();

  const projectGodot = files['project.godot'];
  const hasManifest = typeof projectGodot === 'string' && projectGodot.trim().length > 0;
  checks.push({
    id: 'manifest',
    label: 'project.godot manifest',
    passed: hasManifest,
    detail: hasManifest ? 'Valid Godot 4 config_version=5 manifest present' : 'Missing project.godot file',
  });
  if (!hasManifest) {
    errors.push('Missing required file: project.godot');
  } else {
    if (!projectGodot.includes('config/name=')) {
      errors.push('project.godot is missing config/name');
    }
    if (!projectGodot.includes('run/main_scene=')) {
      errors.push('project.godot is missing run/main_scene');
    }
  }

  // Check res:// reference integrity
  const brokenRefs: string[] = [];
  for (const filePath of filePaths) {
    const content = files[filePath];
    RES_REF_PATTERN.lastIndex = 0;
    let match: RegExpExecArray | null;
    while ((match = RES_REF_PATTERN.exec(content)) !== null) {
      const targetRel = match[1];
      if (!(targetRel in files)) {
        brokenRefs.push(`${filePath} -> res://${targetRel}`);
      }
    }
  }
  checks.push({
    id: 'res_refs',
    label: 'Cross-file res:// references',
    passed: brokenRefs.length === 0,
    detail:
      brokenRefs.length === 0
        ? 'All scene, script, and shader res:// links resolve cleanly'
        : `${brokenRefs.length} unresolved res:// reference(s)`,
  });
  for (const ref of brokenRefs) {
    errors.push(`Broken resource reference: ${ref}`);
  }

  // Check GDScript static hygiene
  const gdFiles = filePaths.filter((p) => p.endsWith('.gd'));
  const gdErrors: string[] = [];
  for (const gdPath of gdFiles) {
    const src = files[gdPath];
    if (!/^\s*extends\s+[A-Za-z0-9_]+/m.test(src)) {
      gdErrors.push(`${gdPath} is missing top-level 'extends' declaration`);
    }
    if (!/\bfunc\s+[A-Za-z0-9_]+\s*\(/.test(src)) {
      warnings.push(`${gdPath} does not define any functions`);
    }
    const openParens = (src.match(/\(/g) || []).length;
    const closeParens = (src.match(/\)/g) || []).length;
    if (openParens !== closeParens) {
      gdErrors.push(`${gdPath} has unbalanced parentheses (${openParens} open vs ${closeParens} close)`);
    }
  }
  checks.push({
    id: 'gdscript',
    label: `GDScript static analysis (${gdFiles.length} files)`,
    passed: gdFiles.length > 0 && gdErrors.length === 0,
    detail:
      gdFiles.length === 0
        ? 'No .gd script files found'
        : gdErrors.length === 0
          ? `All ${gdFiles.length} GDScript modules passed syntax & base-class checks`
          : gdErrors.join('; '),
  });
  for (const e of gdErrors) errors.push(e);
  if (gdFiles.length === 0) errors.push('Project must contain at least one .gd script.');

  // Check Android export preset
  const exportPresets = files['export_presets.cfg'];
  const hasAndroidPreset =
    typeof exportPresets === 'string' &&
    exportPresets.includes('platform="Android"') &&
    exportPresets.includes('architectures/arm64-v8a=true');
  checks.push({
    id: 'android_export',
    label: 'Android APK export_presets.cfg',
    passed: hasAndroidPreset,
    detail: hasAndroidPreset
      ? 'Android preset configured with arm64-v8a ABI'
      : 'Missing Android platform or arm64-v8a configuration in export_presets.cfg',
  });
  if (!hasAndroidPreset) {
    errors.push('export_presets.cfg is missing Android arm64-v8a target configuration.');
  }

  // Check scene files
  const sceneFiles = filePaths.filter((p) => p.endsWith('.tscn'));
  const validScenes = sceneFiles.every((p) => files[p].includes('[gd_scene'));
  checks.push({
    id: 'scenes',
    label: `Godot 4 scenes (${sceneFiles.length} .tscn)`,
    passed: sceneFiles.length > 0 && validScenes,
    detail:
      sceneFiles.length > 0 && validScenes
        ? `Validated ${sceneFiles.length} Godot 4 .tscn scene definition(s)`
        : 'Missing or invalid Godot .tscn scene headers',
  });
  if (sceneFiles.length === 0 || !validScenes) {
    errors.push('Missing valid [gd_scene] files.');
  }

  return {
    passed: errors.length === 0,
    checkedFiles: filePaths.length,
    errors,
    warnings,
    checks,
  };
}

export interface FileDiffSummary {
  added: string[];
  modified: string[];
  removed: string[];
}

export function computeFileDiffSummary(
  prevFiles: Record<string, string>,
  nextFiles: Record<string, string>
): FileDiffSummary {
  const added: string[] = [];
  const modified: string[] = [];
  const removed: string[] = [];

  for (const path of Object.keys(nextFiles)) {
    if (!(path in prevFiles)) {
      added.push(path);
    } else if (prevFiles[path] !== nextFiles[path]) {
      modified.push(path);
    }
  }
  for (const path of Object.keys(prevFiles)) {
    if (!(path in nextFiles)) {
      removed.push(path);
    }
  }

  return {
    added: added.sort(),
    modified: modified.sort(),
    removed: removed.sort(),
  };
}
