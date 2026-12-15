import test from 'node:test';
import assert from 'node:assert/strict';
import {
  createDefaultOpenWorldCarSpec,
  createInitialCharacterState,
  createInitialVehicleState,
  cycleCameraMode,
  stepCharacterPhysics,
  stepVehiclePhysics,
} from './vehiclePhysics';

test('stepVehiclePhysics accelerates, shifts gears, and moves forward', () => {
  const spec = createDefaultOpenWorldCarSpec().vehicle;
  let state = createInitialVehicleState();
  for (let i = 0; i < 60; i++) {
    state = stepVehiclePhysics(
      state,
      { throttle: 1, brake: 0, steer: 0, handbrake: false, boost: false },
      spec,
      1 / 30
    );
  }
  assert.ok(state.speed > 18, `expected speed > 18 m/s, got ${state.speed}`);
  assert.ok(state.z < 0, `expected forward motion along -Z, got z=${state.z}`);
  assert.ok(state.gear >= 2, `expected gear >= 2 at highway speed, got ${state.gear}`);
  assert.ok(state.distanceMeters > 20);
});

test('stepVehiclePhysics responds to steering and applies suspension roll', () => {
  const spec = createDefaultOpenWorldCarSpec().vehicle;
  let state = createInitialVehicleState();
  for (let i = 0; i < 40; i++) {
    state = stepVehiclePhysics(
      state,
      { throttle: 1, brake: 0, steer: 0.8, handbrake: false, boost: false },
      spec,
      1 / 30
    );
  }
  assert.notEqual(state.heading, 0);
  assert.ok(Math.abs(state.roll) > 0.005, 'expected non-zero suspension body roll during cornering');
});

test('stepCharacterPhysics jumps with coyote time and returns to ground', () => {
  let state = createInitialCharacterState();
  state = stepCharacterPhysics(state, 0, -1, true, 0.02);
  assert.equal(state.grounded, false);
  assert.ok(state.y > 0);
  for (let i = 0; i < 60; i++) {
    state = stepCharacterPhysics(state, 0, 0, false, 0.02);
  }
  assert.equal(state.grounded, true);
  assert.equal(state.y, 0);
});

test('cycleCameraMode rotates cleanly through available camera presets', () => {
  assert.equal(cycleCameraMode('chase'), 'hood');
  assert.equal(cycleCameraMode('hood'), 'orbit');
  assert.equal(cycleCameraMode('orbit'), 'cinematic');
  assert.equal(cycleCameraMode('cinematic'), 'chase');
});
