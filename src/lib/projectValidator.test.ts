import test from 'node:test';
import assert from 'node:assert/strict';
import {
  checkMemoryHeadroom,
  computeFileDiffSummary,
  validateGodotProjectFiles,
} from './projectValidator';

test('checkMemoryHeadroom detects insufficient, warning, and healthy RAM', () => {
  assert.equal(checkMemoryHeadroom(2048, 800, 3200).status, 'insufficient');
  assert.equal(checkMemoryHeadroom(6144, 700, 3200).status, 'warning');
  assert.equal(checkMemoryHeadroom(8192, 4096, 3200).status, 'ok');
});

test('validateGodotProjectFiles passes on a complete valid Godot 4 project including .gdshader', () => {
  const files: Record<string, string> = {
    'project.godot': 'config_version=5\n[application]\nconfig/name="Apex"\nrun/main_scene="res://scenes/Main.tscn"\n',
    'scenes/Main.tscn': '[gd_scene format=3]\n[ext_resource type="Script" path="res://scripts/main.gd" id="1"]\n[ext_resource type="Shader" path="res://shaders/car_paint.gdshader" id="2"]\n',
    'scripts/main.gd': 'extends Node3D\nfunc _ready():\n\tpass\n',
    'shaders/car_paint.gdshader': 'shader_type spatial;\nvoid fragment() { ALBEDO = vec3(1.0); }\n',
    'export_presets.cfg': '[preset.0]\nplatform="Android"\narchitectures/arm64-v8a=true\n',
  };
  const report = validateGodotProjectFiles(files);
  assert.equal(report.passed, true);
  assert.equal(report.errors.length, 0);
  assert.equal(report.checkedFiles, 5);
});

test('validateGodotProjectFiles catches broken res:// references and unbalanced GDScript', () => {
  const files: Record<string, string> = {
    'project.godot': 'config_version=5\n[application]\nconfig/name="Broken"\nrun/main_scene="res://scenes/Missing.tscn"\n',
    'scripts/car.gd': 'func broken(:\n\tpass\n',
  };
  const report = validateGodotProjectFiles(files);
  assert.equal(report.passed, false);
  assert.ok(report.errors.some((e) => e.includes('Missing.tscn')));
  assert.ok(report.errors.some((e) => e.includes('extends')));
  assert.ok(report.errors.some((e) => e.includes('export_presets.cfg')));
});

test('computeFileDiffSummary accurately classifies added, modified, and removed files', () => {
  const diff = computeFileDiffSummary(
    { 'a.gd': 'v1', 'b.gd': 'v1', 'old.gd': 'x' },
    { 'a.gd': 'v1', 'b.gd': 'v2', 'new.gd': 'y' }
  );
  assert.deepEqual(diff.added, ['new.gd']);
  assert.deepEqual(diff.modified, ['b.gd']);
  assert.deepEqual(diff.removed, ['old.gd']);
});
