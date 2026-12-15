import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import type {
  GameRuntimeSpec,
  ProjectFileEntry,
  VersionSnapshot,
  WorkspaceProject,
  EngineId,
} from '../src/types/studio';
import { validateGodotProjectFiles } from '../src/lib/projectValidator';
import { createDefaultOpenWorldCarSpec } from '../src/lib/vehiclePhysics';

const WORKSPACES_ROOT = path.resolve(process.cwd(), 'workspaces');
const ENV_STATE_FILE = path.join(WORKSPACES_ROOT, '.studio-env.json');

export interface PersistedEnvState {
  modelVerified: boolean;
  modelVerifiedAt?: string;
  selectedEngine: EngineId;
  godotVersion: string;
  godotReady: boolean;
  setupCompleted: boolean;
}

function ensureWorkspacesRoot() {
  if (!fs.existsSync(WORKSPACES_ROOT)) {
    fs.mkdirSync(WORKSPACES_ROOT, { recursive: true });
  }
}

export function sanitizeRelPath(relPath: string): string {
  const normalized = path.posix
    .normalize(relPath.replace(/\\/g, '/').replace(/^\/+/, ''))
    .replace(/^(\.\.\/)+/, '');
  if (!normalized || normalized.startsWith('..') || normalized.includes('\0')) {
    throw new Error(`Invalid relative path: ${relPath}`);
  }
  return normalized;
}

export function getProjectDir(projectId: string): string {
  const safeId = projectId.replace(/[^a-zA-Z0-9_-]/g, '');
  if (!safeId) throw new Error('Invalid project ID');
  return path.join(WORKSPACES_ROOT, safeId);
}

export function readEnvState(): PersistedEnvState {
  ensureWorkspacesRoot();
  if (!fs.existsSync(ENV_STATE_FILE)) {
    return {
      modelVerified: false,
      selectedEngine: 'godot',
      godotVersion: '',
      godotReady: false,
      setupCompleted: false,
    };
  }
  try {
    return JSON.parse(fs.readFileSync(ENV_STATE_FILE, 'utf-8')) as PersistedEnvState;
  } catch {
    return {
      modelVerified: false,
      selectedEngine: 'godot',
      godotVersion: '',
      godotReady: false,
      setupCompleted: false,
    };
  }
}

export function writeEnvState(patch: Partial<PersistedEnvState>): PersistedEnvState {
  ensureWorkspacesRoot();
  const next = { ...readEnvState(), ...patch };
  fs.writeFileSync(ENV_STATE_FILE, JSON.stringify(next, null, 2), 'utf-8');
  return next;
}

export function readAllProjectFiles(projectId: string): Record<string, string> {
  const root = getProjectDir(projectId);
  if (!fs.existsSync(root)) return {};
  const result: Record<string, string> = {};

  function walk(dir: string) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      if (entry.name === '.history' || entry.name === '.project-meta.json') continue;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
      } else if (entry.isFile()) {
        const rel = path.relative(root, full).split(path.sep).join('/');
        result[rel] = fs.readFileSync(full, 'utf-8');
      }
    }
  }
  walk(root);
  return result;
}

export function listProjectFileEntries(projectId: string): ProjectFileEntry[] {
  const root = getProjectDir(projectId);
  if (!fs.existsSync(root)) return [];
  const entries: ProjectFileEntry[] = [];

  function walk(dir: string) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      if (entry.name === '.history' || entry.name === '.project-meta.json') continue;
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) {
        walk(full);
      } else if (entry.isFile()) {
        const stat = fs.statSync(full);
        const rel = path.relative(root, full).split(path.sep).join('/');
        entries.push({
          path: rel,
          sizeBytes: stat.size,
          status: 'done',
          updatedAt: stat.mtime.toISOString(),
        });
      }
    }
  }
  walk(root);
  return entries.sort((a, b) => a.path.localeCompare(b.path));
}

export function writeProjectFiles(
  projectId: string,
  files: Record<string, string>
): ProjectFileEntry[] {
  const root = getProjectDir(projectId);
  fs.mkdirSync(root, { recursive: true });
  const written: ProjectFileEntry[] = [];

  for (const [rawPath, content] of Object.entries(files)) {
    const safeRel = sanitizeRelPath(rawPath);
    const full = path.join(root, safeRel);
    fs.mkdirSync(path.dirname(full), { recursive: true });
    fs.writeFileSync(full, content, 'utf-8');
    const stat = fs.statSync(full);
    written.push({
      path: safeRel,
      sizeBytes: stat.size,
      status: 'done',
      updatedAt: stat.mtime.toISOString(),
    });
  }
  return written;
}

interface StoredProjectMeta {
  id: string;
  name: string;
  engineId: EngineId;
  engineVersion: string;
  createdAt: string;
  updatedAt: string;
  lastPrompt: string;
  runtimeSpec: GameRuntimeSpec;
  history: VersionSnapshot[];
}

export function saveProjectSnapshot(params: {
  projectId: string;
  name: string;
  engineId: EngineId;
  engineVersion: string;
  prompt: string;
  kind: 'initial' | 'modification' | 'restore';
  changedFiles: string[];
  runtimeSpec: GameRuntimeSpec;
}): WorkspaceProject {
  const root = getProjectDir(params.projectId);
  fs.mkdirSync(root, { recursive: true });
  const metaPath = path.join(root, '.project-meta.json');
  const now = new Date().toISOString();

  let existingMeta: StoredProjectMeta | null = null;
  if (fs.existsSync(metaPath)) {
    try {
      existingMeta = JSON.parse(fs.readFileSync(metaPath, 'utf-8')) as StoredProjectMeta;
    } catch {
      existingMeta = null;
    }
  }

  const versionId = `v${(existingMeta?.history.length ?? 0) + 1}_${crypto.randomBytes(3).toString('hex')}`;
  const snapshotDir = path.join(root, '.history', versionId);
  fs.mkdirSync(snapshotDir, { recursive: true });

  const allFiles = readAllProjectFiles(params.projectId);
  for (const [rel, content] of Object.entries(allFiles)) {
    const dst = path.join(snapshotDir, rel);
    fs.mkdirSync(path.dirname(dst), { recursive: true });
    fs.writeFileSync(dst, content, 'utf-8');
  }
  fs.writeFileSync(
    path.join(snapshotDir, '.runtime-spec.json'),
    JSON.stringify(params.runtimeSpec, null, 2),
    'utf-8'
  );

  const snapshot: VersionSnapshot = {
    versionId,
    createdAt: now,
    prompt: params.prompt,
    kind: params.kind,
    changedFiles: params.changedFiles,
    fileCount: Object.keys(allFiles).length,
  };

  const nextMeta: StoredProjectMeta = {
    id: params.projectId,
    name: params.name,
    engineId: params.engineId,
    engineVersion: params.engineVersion,
    createdAt: existingMeta?.createdAt ?? now,
    updatedAt: now,
    lastPrompt: params.prompt,
    runtimeSpec: params.runtimeSpec,
    history: [snapshot, ...(existingMeta?.history ?? [])],
  };

  fs.writeFileSync(metaPath, JSON.stringify(nextMeta, null, 2), 'utf-8');
  return loadWorkspaceProject(params.projectId)!;
}

export function loadWorkspaceProject(projectId: string): WorkspaceProject | null {
  const root = getProjectDir(projectId);
  const metaPath = path.join(root, '.project-meta.json');
  if (!fs.existsSync(metaPath)) return null;
  try {
    const meta = JSON.parse(fs.readFileSync(metaPath, 'utf-8')) as StoredProjectMeta;
    const allFiles = readAllProjectFiles(projectId);
    const validation = validateGodotProjectFiles(allFiles);
    return {
      ...meta,
      files: listProjectFileEntries(projectId),
      validation,
    };
  } catch {
    return null;
  }
}

export function listWorkspaceProjects(): WorkspaceProject[] {
  ensureWorkspacesRoot();
  const projects: WorkspaceProject[] = [];
  for (const entry of fs.readdirSync(WORKSPACES_ROOT, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith('.')) continue;
    const proj = loadWorkspaceProject(entry.name);
    if (proj) projects.push(proj);
  }
  return projects.sort((a, b) => b.updatedAt.localeCompare(a.updatedAt));
}

export function restoreProjectVersion(projectId: string, versionId: string): WorkspaceProject {
  const root = getProjectDir(projectId);
  const snapshotDir = path.join(root, '.history', versionId.replace(/[^a-zA-Z0-9_-]/g, ''));
  if (!fs.existsSync(snapshotDir)) {
    throw new Error(`Version snapshot '${versionId}' not found.`);
  }
  const existing = loadWorkspaceProject(projectId);
  if (!existing) throw new Error(`Project '${projectId}' not found.`);

  // Remove current project files except .history and .project-meta.json
  for (const entry of fs.readdirSync(root)) {
    if (entry === '.history' || entry === '.project-meta.json') continue;
    fs.rmSync(path.join(root, entry), { recursive: true, force: true });
  }

  let restoredSpec: GameRuntimeSpec = existing.runtimeSpec;
  const specFile = path.join(snapshotDir, '.runtime-spec.json');
  if (fs.existsSync(specFile)) {
    try {
      restoredSpec = JSON.parse(fs.readFileSync(specFile, 'utf-8')) as GameRuntimeSpec;
    } catch {
      restoredSpec = createDefaultOpenWorldCarSpec();
    }
  }

  const restoredFiles: string[] = [];
  function copyWalk(dir: string) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      if (entry.name === '.runtime-spec.json') continue;
      const src = path.join(dir, entry.name);
      const rel = path.relative(snapshotDir, src);
      const dst = path.join(root, rel);
      if (entry.isDirectory()) {
        fs.mkdirSync(dst, { recursive: true });
        copyWalk(src);
      } else if (entry.isFile()) {
        fs.mkdirSync(path.dirname(dst), { recursive: true });
        fs.copyFileSync(src, dst);
        restoredFiles.push(rel.split(path.sep).join('/'));
      }
    }
  }
  copyWalk(snapshotDir);

  return saveProjectSnapshot({
    projectId,
    name: existing.name,
    engineId: existing.engineId,
    engineVersion: existing.engineVersion,
    prompt: `Restored version ${versionId}`,
    kind: 'restore',
    changedFiles: restoredFiles,
    runtimeSpec: restoredSpec,
  });
}

export function getWorkspaceStorageBytes(): number {
  ensureWorkspacesRoot();
  let total = 0;
  function walk(dir: string) {
    for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
      const full = path.join(dir, entry.name);
      if (entry.isDirectory()) walk(full);
      else if (entry.isFile()) total += fs.statSync(full).size;
    }
  }
  walk(WORKSPACES_ROOT);
  return total;
}
