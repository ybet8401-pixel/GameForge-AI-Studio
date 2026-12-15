export type Locale = 'ar' | 'en';

export type ScreenId =
  | 'welcome'
  | 'download_model'
  | 'engine_selection'
  | 'environment_setup'
  | 'game_studio'
  | 'project_explorer'
  | 'live_progress'
  | 'game_preview'
  | 'build_console'
  | 'apk_download'
  | 'project_history'
  | 'settings';

export interface AiModelMetadata {
  id: string;
  displayName: string;
  filename: string;
  quantization: string;
  license: string;
  downloadUrl: string;
  sizeBytes: number;
  sha256: string;
  minRamMb: number;
  recommendedRamMb: number;
  androidRuntime: string;
  webStudioRuntime: string;
  sourceVerified: boolean;
  verifiedAt: string;
  capabilities: string[];
  systemRam: {
    totalMb: number;
    freeMb: number;
    status: 'ok' | 'warning' | 'insufficient';
    message: string;
  };
}

export interface ModelVerificationState {
  downloadedBytes: number;
  totalBytes: number;
  percent: number;
  phase: 'idle' | 'warning' | 'fetching_headers' | 'verifying_integrity' | 'testing_inference' | 'complete' | 'error';
  sha256Verified: boolean;
  inferenceVerified: boolean;
  inferenceLatencyMs: number;
  inferenceOutput: string;
  error?: string;
}

export type EngineId = 'godot' | 'unity' | 'unreal';

export interface GameEngineRelease {
  id: EngineId;
  name: string;
  stableVersion: string;
  releaseDate: string;
  sourceUrl: string;
  downloadSizeBytes: number;
  exportTemplatesSizeBytes: number;
  androidEditorSupported: boolean;
  androidApkExportSupported: boolean;
  requirements: string;
  androidCompatibility: string;
  exportToolsRequired: string;
  installStatus: 'not_installed' | 'ready_to_install' | 'installed' | 'unsupported_on_android';
  primaryDownloadUrl?: string;
  exportTemplatesUrl?: string;
  limitationNotice?: string;
  liveDiscovered: boolean;
}

export type AgentStageId =
  | 'prompt_analysis'
  | 'project_planning'
  | 'asset_planning'
  | 'code_generation'
  | 'project_integration'
  | 'testing'
  | 'final_build';

export interface ProjectFileEntry {
  path: string;
  sizeBytes: number;
  status: 'creating' | 'done' | 'modified' | 'error';
  updatedAt: string;
}

export interface GameRuntimeSpec {
  title: string;
  genre: 'driving' | 'character_action';
  summary: string;
  worldTheme: 'daylight_city' | 'sunset_coastal' | 'alpine_highway' | 'night_metropolis';
  lighting: {
    sunElevation: number;
    exposure: number;
    reflectionIntensity: number;
    fogDensity: number;
    skyTopColor: string;
    skyHorizonColor: string;
  };
  vehicle: {
    primaryColor: string;
    accentColor: string;
    clearcoat: number;
    metalness: number;
    roughness: number;
    maxSpeedKmh: number;
    acceleration: number;
    brakeForce: number;
    steeringResponse: number;
    suspensionStiffness: number;
    suspensionDamping: number;
    suspensionTravel: number;
    grip: number;
  };
  world: {
    cityBlockCount: number;
    roadWidth: number;
    buildingDensity: number;
    treeCount: number;
    rampCount: number;
  };
  cameras: Array<'chase' | 'hood' | 'orbit' | 'cinematic'>;
}

export interface ValidationCheckItem {
  id: string;
  label: string;
  passed: boolean;
  detail: string;
}

export interface ValidationReport {
  passed: boolean;
  checkedFiles: number;
  errors: string[];
  warnings: string[];
  checks: ValidationCheckItem[];
}

export interface VersionSnapshot {
  versionId: string;
  createdAt: string;
  prompt: string;
  kind: 'initial' | 'modification' | 'restore';
  changedFiles: string[];
  fileCount: number;
}

export interface WorkspaceProject {
  id: string;
  name: string;
  engineId: EngineId;
  engineVersion: string;
  createdAt: string;
  updatedAt: string;
  lastPrompt: string;
  runtimeSpec: GameRuntimeSpec;
  files: ProjectFileEntry[];
  history: VersionSnapshot[];
  validation: ValidationReport;
}

export interface BuildPreflightResult {
  projectId: string;
  gameName: string;
  version: string;
  builtAt: string;
  targetAbis: string[];
  godotVersion: string;
  validation: ValidationReport;
  logs: string[];
  localApkCompilerAvailable: boolean;
  localApkCompilerReason: string;
  godotBundleUrl: string;
  godotBundleSizeBytes: number;
  androidRepoZipUrl: string;
  githubWorkflowPath: string;
  autoFixedIssues: string[];
}
