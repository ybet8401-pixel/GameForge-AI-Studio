import type { GameRuntimeSpec } from '../types/studio';

export type CameraMode = 'chase' | 'hood' | 'orbit' | 'cinematic';

export interface VehicleInput {
  throttle: number; // 0..1
  brake: number; // 0..1
  steer: number; // -1 (left) .. 1 (right)
  handbrake: boolean;
  boost: boolean;
}

export interface VehiclePhysicsState {
  x: number;
  y: number;
  z: number;
  heading: number; // radians, 0 faces -Z
  speed: number; // m/s (forward positive)
  steerAngle: number; // current visual wheel angle
  wheelSpin: number; // cumulative radians
  pitch: number; // body pitch from accel/brake suspension load
  roll: number; // body roll from lateral cornering G-force
  suspensionOffset: number; // vertical spring travel
  suspensionVelocity: number;
  gear: number;
  rpm: number;
  distanceMeters: number;
  grounded: boolean;
}

export interface CharacterPhysicsState {
  x: number;
  y: number;
  z: number;
  vy: number;
  heading: number;
  speed: number;
  gaitPhase: number;
  grounded: boolean;
  coyoteTimer: number;
  orbsCollected: number;
}

export function createInitialVehicleState(): VehiclePhysicsState {
  return {
    x: 0,
    y: 0,
    z: 8,
    heading: 0,
    speed: 0,
    steerAngle: 0,
    wheelSpin: 0,
    pitch: 0,
    roll: 0,
    suspensionOffset: 0,
    suspensionVelocity: 0,
    gear: 1,
    rpm: 950,
    distanceMeters: 0,
    grounded: true,
  };
}

export function createInitialCharacterState(): CharacterPhysicsState {
  return {
    x: 0,
    y: 0,
    z: 8,
    vy: 0,
    heading: 0,
    speed: 0,
    gaitPhase: 0,
    grounded: true,
    coyoteTimer: 0.12,
    orbsCollected: 0,
  };
}

export function cycleCameraMode(
  current: CameraMode,
  available: CameraMode[] = ['chase', 'hood', 'orbit', 'cinematic']
): CameraMode {
  const list = available.length > 0 ? available : (['chase', 'hood', 'orbit', 'cinematic'] as CameraMode[]);
  const idx = list.indexOf(current);
  return list[(idx + 1) % list.length];
}

export function stepVehiclePhysics(
  prev: VehiclePhysicsState,
  input: VehicleInput,
  spec: GameRuntimeSpec['vehicle'],
  rawDt: number,
  worldHalfExtent = 135
): VehiclePhysicsState {
  const dt = Math.min(Math.max(rawDt, 0.001), 0.05);
  const maxSpeedMs = (spec.maxSpeedKmh / 3.6) * (input.boost ? 1.18 : 1.0);
  const maxReverseMs = -14;

  let speed = prev.speed;
  const accelForce = spec.acceleration * (input.boost ? 1.35 : 1.0);

  if (input.throttle > 0.01) {
    speed += accelForce * input.throttle * dt;
  }
  if (input.brake > 0.01) {
    if (speed > 0.8) {
      speed -= spec.brakeForce * input.brake * dt;
    } else {
      speed -= spec.acceleration * 0.55 * input.brake * dt;
    }
  }

  // Rolling drag & handbrake friction
  const dragCoeff = input.handbrake ? 2.8 : 0.35;
  speed -= speed * dragCoeff * dt;
  if (Math.abs(speed) < 0.08 && input.throttle < 0.01 && input.brake < 0.01) {
    speed = 0;
  }
  speed = Math.max(maxReverseMs, Math.min(maxSpeedMs, speed));

  // Steering decays gracefully at high speed for realistic stability
  const speedRatio = Math.min(Math.abs(speed) / Math.max(maxSpeedMs, 1), 1);
  const targetSteer = input.steer * (0.62 - speedRatio * 0.28);
  const steerLerp = 1 - Math.exp(-spec.steeringResponse * 6.5 * dt);
  const steerAngle = prev.steerAngle + (targetSteer - prev.steerAngle) * steerLerp;

  // Ackermann turn rate
  const turnSign = speed >= 0 ? 1 : -1;
  const speedTurnFactor = Math.min(Math.abs(speed) / 6.5, 1);
  const gripMod = input.handbrake ? 1.28 : Math.max(0.7, Math.min(1.3, spec.grip));
  const yawRate = -steerAngle * 2.25 * speedTurnFactor * turnSign * gripMod;
  const heading = prev.heading + yawRate * dt;

  // Integrate XZ motion (forward is -sin(heading), -cos(heading))
  const vx = -Math.sin(heading) * speed;
  const vz = -Math.cos(heading) * speed;
  let x = prev.x + vx * dt;
  let z = prev.z + vz * dt;

  // Soft city perimeter boundary clamp
  if (Math.abs(x) > worldHalfExtent) {
    x = Math.sign(x) * worldHalfExtent;
    speed *= 0.6;
  }
  if (Math.abs(z) > worldHalfExtent) {
    z = Math.sign(z) * worldHalfExtent;
    speed *= 0.6;
  }

  // Spring-damper suspension & dynamic body pitch / roll
  const longAccel = (speed - prev.speed) / dt;
  const lateralG = speed * yawRate;
  const travelScale = Math.max(0.05, Math.min(0.45, spec.suspensionTravel));
  const roadMicroBump =
    Math.abs(speed) > 1.5
      ? Math.sin(prev.distanceMeters * 0.65) * 0.018 * Math.min(Math.abs(speed) / 25, 1)
      : 0;

  const springForce = -spec.suspensionStiffness * (prev.suspensionOffset - roadMicroBump);
  const damperForce = -spec.suspensionDamping * prev.suspensionVelocity;
  const suspensionVelocity = prev.suspensionVelocity + (springForce + damperForce) * dt;
  const suspensionOffset = Math.max(
    -travelScale,
    Math.min(travelScale, prev.suspensionOffset + suspensionVelocity * dt)
  );

  const pitchTarget = Math.max(-0.075, Math.min(0.075, -longAccel * 0.0028 * (travelScale / 0.2)));
  const rollTarget = Math.max(-0.11, Math.min(0.11, lateralG * 0.0042 * (travelScale / 0.2)));
  const attLerp = 1 - Math.exp(-8.5 * dt);
  const pitch = prev.pitch + (pitchTarget - prev.pitch) * attLerp;
  const roll = prev.roll + (rollTarget - prev.roll) * attLerp;

  // Wheel rotation & transmission
  const wheelRadius = 0.38;
  const wheelSpin = prev.wheelSpin + (speed * dt) / wheelRadius;
  const speedKmh = Math.abs(speed) * 3.6;
  const gear = speed < -0.5 ? 0 : Math.min(6, Math.max(1, Math.floor(speedKmh / 34) + 1));
  const gearMin = (gear - 1) * 34;
  const gearNorm = Math.min(1, Math.max(0, (speedKmh - gearMin) / 38));
  const rpm = Math.round(950 + gearNorm * 6100 + (input.throttle > 0 ? 450 : 0));

  return {
    x,
    y: 0,
    z,
    heading,
    speed,
    steerAngle,
    wheelSpin,
    pitch,
    roll,
    suspensionOffset,
    suspensionVelocity,
    gear,
    rpm,
    distanceMeters: prev.distanceMeters + Math.abs(speed) * dt,
    grounded: true,
  };
}

export function stepCharacterPhysics(
  prev: CharacterPhysicsState,
  moveX: number,
  moveZ: number,
  jumpPressed: boolean,
  rawDt: number,
  worldHalfExtent = 120
): CharacterPhysicsState {
  const dt = Math.min(Math.max(rawDt, 0.001), 0.05);
  const mag = Math.hypot(moveX, moveZ);
  const nx = mag > 0.01 ? moveX / Math.max(1, mag) : 0;
  const nz = mag > 0.01 ? moveZ / Math.max(1, mag) : 0;

  const walkSpeed = 10.5;
  const targetSpeed = Math.min(1, mag) * walkSpeed;
  const speed = prev.speed + (targetSpeed - prev.speed) * (1 - Math.exp(-10 * dt));

  let heading = prev.heading;
  if (mag > 0.05) {
    heading = Math.atan2(-nx, -nz);
  }

  let x = prev.x + nx * walkSpeed * dt;
  let z = prev.z + nz * walkSpeed * dt;
  x = Math.max(-worldHalfExtent, Math.min(worldHalfExtent, x));
  z = Math.max(-worldHalfExtent, Math.min(worldHalfExtent, z));

  let coyoteTimer = prev.grounded ? 0.12 : Math.max(0, prev.coyoteTimer - dt);
  let vy = prev.vy;
  let grounded = prev.grounded;
  if (jumpPressed && coyoteTimer > 0) {
    vy = 9.2;
    grounded = false;
    coyoteTimer = 0;
  }

  vy -= 24 * dt;
  let y = prev.y + vy * dt;
  if (y <= 0) {
    y = 0;
    vy = 0;
    grounded = true;
  }

  return {
    ...prev,
    x,
    y,
    z,
    vy,
    heading,
    speed,
    gaitPhase: prev.gaitPhase + speed * dt * 1.4,
    grounded,
    coyoteTimer,
  };
}

export function createDefaultOpenWorldCarSpec(): GameRuntimeSpec {
  return {
    title: 'Horizon Apex 3D',
    genre: 'driving',
    summary: 'Open-world 3D realistic driving sandbox with city roads, suspension physics, and multi-camera rig.',
    worldTheme: 'daylight_city',
    lighting: {
      sunElevation: 42,
      exposure: 1.12,
      reflectionIntensity: 1.0,
      fogDensity: 0.0042,
      skyTopColor: '#3B82F6',
      skyHorizonColor: '#DBEAFE',
    },
    vehicle: {
      primaryColor: '#EA580C',
      accentColor: '#1E293B',
      clearcoat: 0.85,
      metalness: 0.65,
      roughness: 0.24,
      maxSpeedKmh: 215,
      acceleration: 16.5,
      brakeForce: 26.0,
      steeringResponse: 1.35,
      suspensionStiffness: 42,
      suspensionDamping: 7.5,
      suspensionTravel: 0.22,
      grip: 1.0,
    },
    world: {
      cityBlockCount: 24,
      roadWidth: 12,
      buildingDensity: 0.85,
      treeCount: 48,
      rampCount: 4,
    },
    cameras: ['chase', 'hood', 'orbit', 'cinematic'],
  };
}
