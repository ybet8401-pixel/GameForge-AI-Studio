import React, { useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import { RoomEnvironment } from 'three/addons/environments/RoomEnvironment.js';
import {
  Camera,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ChevronUp,
  FolderCode,
  Loader2,
  Pause,
  Play,
  RotateCcw,
  Send,
  Sparkles,
} from 'lucide-react';
import type { GameRuntimeSpec, Locale } from '../types/studio';
import {
  CameraMode,
  createInitialCharacterState,
  createInitialVehicleState,
  cycleCameraMode,
  stepCharacterPhysics,
  stepVehiclePhysics,
} from '../lib/vehiclePhysics';
import { EXAMPLE_MODIFY_PROMPT_AR, t } from '../lib/i18n';

interface GamePreview3DProps {
  locale: Locale;
  projectTitle: string;
  spec: GameRuntimeSpec;
  modifying: boolean;
  onModifyPrompt: (prompt: string) => Promise<void>;
  onOpenExplorer: () => void;
}

function detectSoftwareGl(): boolean {
  try {
    const gl = document.createElement('canvas').getContext('webgl2');
    if (!gl) return true;
    const ext = gl.getExtension('WEBGL_debug_renderer_info');
    const param = ext ? ext.UNMASKED_RENDERER_WEBGL : gl.RENDERER;
    const gpu = String(gl.getParameter(param));
    gl.getExtension('WEBGL_lose_context')?.loseContext();
    return /SwiftShader|llvmpipe|softpipe|Software|Basic Render/i.test(gpu);
  } catch {
    return true;
  }
}

function createRoadAsphaltTexture(anisotropy: number): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 256;
  const ctx = canvas.getContext('2d')!;
  ctx.fillStyle = '#334155';
  ctx.fillRect(0, 0, 256, 256);
  // Subtle aggregate grain
  for (let i = 0; i < 1600; i++) {
    const x = (i * 73) % 256;
    const y = (i * 137) % 256;
    ctx.fillStyle = i % 2 === 0 ? 'rgba(255,255,255,0.04)' : 'rgba(15,23,42,0.09)';
    ctx.fillRect(x, y, 2, 2);
  }
  // Lane divider dashes
  ctx.fillStyle = '#F8FAFC';
  ctx.fillRect(124, 16, 8, 86);
  ctx.fillRect(124, 146, 8, 86);
  // Curb accents
  ctx.fillStyle = '#EA580C';
  ctx.fillRect(6, 0, 6, 256);
  ctx.fillRect(244, 0, 6, 256);

  const tex = new THREE.CanvasTexture(canvas);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.wrapS = THREE.RepeatWrapping;
  tex.wrapT = THREE.RepeatWrapping;
  tex.anisotropy = anisotropy;
  return tex;
}

function createBuildingFacadeTexture(anisotropy: number): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 256;
  canvas.height = 256;
  const ctx = canvas.getContext('2d')!;
  ctx.fillStyle = '#E2E8F0';
  ctx.fillRect(0, 0, 256, 256);
  for (let row = 0; row < 8; row++) {
    for (let col = 0; col < 4; col++) {
      ctx.fillStyle = (row + col) % 3 === 0 ? '#3B82F6' : '#64748B';
      ctx.fillRect(18 + col * 58, 12 + row * 30, 38, 18);
      ctx.fillStyle = 'rgba(255,255,255,0.28)';
      ctx.fillRect(18 + col * 58, 12 + row * 30, 38, 5);
    }
  }
  const tex = new THREE.CanvasTexture(canvas);
  tex.colorSpace = THREE.SRGBColorSpace;
  tex.wrapS = THREE.RepeatWrapping;
  tex.wrapT = THREE.RepeatWrapping;
  tex.anisotropy = anisotropy;
  return tex;
}

function buildCompositeSportsCar(spec: GameRuntimeSpec['vehicle']): {
  root: THREE.Group;
  bodyRig: THREE.Group;
  wheelMeshes: THREE.Group[];
  frontWheelPivots: THREE.Group[];
} {
  const root = new THREE.Group();
  const bodyRig = new THREE.Group();
  root.add(bodyRig);

  const paintMat = new THREE.MeshPhysicalMaterial({
    color: new THREE.Color(spec.primaryColor || '#EA580C'),
    metalness: Math.min(0.95, Math.max(0.15, spec.metalness)),
    roughness: Math.min(0.85, Math.max(0.08, spec.roughness)),
    clearcoat: Math.min(1.0, Math.max(0.0, spec.clearcoat)),
    clearcoatRoughness: 0.08,
  });

  const trimMat = new THREE.MeshStandardMaterial({
    color: new THREE.Color(spec.accentColor || '#1E293B'),
    metalness: 0.35,
    roughness: 0.68,
  });

  const glassMat = new THREE.MeshPhysicalMaterial({
    color: 0x0f172a,
    metalness: 0.15,
    roughness: 0.1,
    clearcoat: 1.0,
    transparent: true,
    opacity: 0.78,
  });

  const headlightMat = new THREE.MeshStandardMaterial({
    color: 0xffffff,
    emissive: 0xfff7ed,
    emissiveIntensity: 1.8,
    roughness: 0.2,
  });

  const taillightMat = new THREE.MeshStandardMaterial({
    color: 0xdc2626,
    emissive: 0xef4444,
    emissiveIntensity: 1.6,
    roughness: 0.25,
  });

  // 1. Primary sculpted lower hull
  const lowerHull = new THREE.Mesh(new THREE.BoxGeometry(1.96, 0.56, 4.42), paintMat);
  lowerHull.position.set(0, 0.64, 0);
  lowerHull.castShadow = true;
  lowerHull.receiveShadow = true;
  bodyRig.add(lowerHull);

  // 2. Sculpted sloped hood nose
  const hoodMesh = new THREE.Mesh(new THREE.BoxGeometry(1.86, 0.24, 1.55), paintMat);
  hoodMesh.position.set(0, 0.94, -1.25);
  hoodMesh.rotation.x = 0.09;
  hoodMesh.castShadow = true;
  bodyRig.add(hoodMesh);

  // 3. Aerodynamic cabin canopy
  const cabinMesh = new THREE.Mesh(new THREE.BoxGeometry(1.56, 0.54, 1.98), glassMat);
  cabinMesh.position.set(0, 1.18, 0.18);
  cabinMesh.castShadow = true;
  bodyRig.add(cabinMesh);

  // 4. Roof panel
  const roofMesh = new THREE.Mesh(new THREE.BoxGeometry(1.48, 0.09, 1.48), paintMat);
  roofMesh.position.set(0, 1.46, 0.22);
  bodyRig.add(roofMesh);

  // 5. Front aerodynamic splitter
  const splitter = new THREE.Mesh(new THREE.BoxGeometry(2.02, 0.1, 0.42), trimMat);
  splitter.position.set(0, 0.36, -2.14);
  bodyRig.add(splitter);

  // 6. Rear diffuser + wing spoiler
  const spoilerBaseL = new THREE.Mesh(new THREE.BoxGeometry(0.1, 0.32, 0.16), trimMat);
  spoilerBaseL.position.set(-0.68, 1.08, 1.96);
  const spoilerBaseR = spoilerBaseL.clone();
  spoilerBaseR.position.x = 0.68;
  const spoilerWing = new THREE.Mesh(new THREE.BoxGeometry(1.88, 0.08, 0.34), trimMat);
  spoilerWing.position.set(0, 1.24, 2.02);
  spoilerWing.rotation.x = -0.14;
  bodyRig.add(spoilerBaseL, spoilerBaseR, spoilerWing);

  // 7. Twin Headlights & Taillights
  const hlL = new THREE.Mesh(new THREE.BoxGeometry(0.42, 0.14, 0.08), headlightMat);
  hlL.position.set(-0.62, 0.72, -2.21);
  const hlR = hlL.clone();
  hlR.position.x = 0.62;
  const tlBar = new THREE.Mesh(new THREE.BoxGeometry(1.72, 0.12, 0.08), taillightMat);
  tlBar.position.set(0, 0.78, 2.21);
  bodyRig.add(hlL, hlR, tlBar);

  // 8. Soft radial contact shadow grounded beneath chassis
  const shadowMat = new THREE.MeshBasicMaterial({
    color: 0x0f172a,
    transparent: true,
    opacity: 0.38,
    depthWrite: false,
  });
  const shadowDisc = new THREE.Mesh(new THREE.CircleGeometry(2.45, 24), shadowMat);
  shadowDisc.rotation.x = -Math.PI / 2;
  shadowDisc.scale.set(0.56, 1.05, 1);
  shadowDisc.position.y = 0.025;
  root.add(shadowDisc);

  // 9. Four multi-part wheels (tire + metallic rim)
  const tireMat = new THREE.MeshStandardMaterial({ color: 0x111827, roughness: 0.88, metalness: 0.05 });
  const rimMat = new THREE.MeshStandardMaterial({ color: 0xe2e8f0, roughness: 0.25, metalness: 0.85 });
  const tireGeo = new THREE.CylinderGeometry(0.38, 0.38, 0.28, 20);
  tireGeo.rotateZ(Math.PI / 2);
  const rimGeo = new THREE.CylinderGeometry(0.24, 0.24, 0.3, 12);
  rimGeo.rotateZ(Math.PI / 2);

  const positions: Array<[number, number, number, boolean]> = [
    [-0.98, 0.38, -1.38, true],
    [0.98, 0.38, -1.38, true],
    [-0.98, 0.38, 1.38, false],
    [0.98, 0.38, 1.38, false],
  ];

  const wheelMeshes: THREE.Group[] = [];
  const frontWheelPivots: THREE.Group[] = [];

  for (const [wx, wy, wz, isFront] of positions) {
    const pivot = new THREE.Group();
    pivot.position.set(wx, wy, wz);
    const wheelGroup = new THREE.Group();
    const tire = new THREE.Mesh(tireGeo, tireMat);
    const rim = new THREE.Mesh(rimGeo, rimMat);
    wheelGroup.add(tire, rim);
    pivot.add(wheelGroup);
    root.add(pivot);
    wheelMeshes.push(wheelGroup);
    if (isFront) frontWheelPivots.push(pivot);
  }

  return { root, bodyRig, wheelMeshes, frontWheelPivots };
}

function buildCompositeCharacter(primaryColor: string): {
  root: THREE.Group;
  leftLeg: THREE.Mesh;
  rightLeg: THREE.Mesh;
  leftArm: THREE.Mesh;
  rightArm: THREE.Mesh;
} {
  const root = new THREE.Group();
  const suitMat = new THREE.MeshStandardMaterial({ color: primaryColor || '#2563EB', roughness: 0.45, metalness: 0.25 });
  const visorMat = new THREE.MeshPhysicalMaterial({ color: 0x0f172a, roughness: 0.12, metalness: 0.6, clearcoat: 1.0 });
  const jointMat = new THREE.MeshStandardMaterial({ color: 0x334155, roughness: 0.72, metalness: 0.2 });

  const torso = new THREE.Mesh(new THREE.BoxGeometry(0.74, 0.92, 0.42), suitMat);
  torso.position.y = 1.32;
  const head = new THREE.Mesh(new THREE.BoxGeometry(0.48, 0.48, 0.48), suitMat);
  head.position.y = 2.04;
  const visor = new THREE.Mesh(new THREE.BoxGeometry(0.42, 0.18, 0.08), visorMat);
  visor.position.set(0, 2.06, -0.24);

  const legGeo = new THREE.BoxGeometry(0.24, 0.78, 0.26);
  const leftLeg = new THREE.Mesh(legGeo, jointMat);
  leftLeg.position.set(-0.2, 0.42, 0);
  const rightLeg = new THREE.Mesh(legGeo, jointMat);
  rightLeg.position.set(0.2, 0.42, 0);

  const armGeo = new THREE.BoxGeometry(0.2, 0.72, 0.22);
  const leftArm = new THREE.Mesh(armGeo, suitMat);
  leftArm.position.set(-0.52, 1.34, 0);
  const rightArm = new THREE.Mesh(armGeo, suitMat);
  rightArm.position.set(0.52, 1.34, 0);

  const shadowDisc = new THREE.Mesh(
    new THREE.CircleGeometry(0.65, 18),
    new THREE.MeshBasicMaterial({ color: 0x0f172a, transparent: true, opacity: 0.35, depthWrite: false })
  );
  shadowDisc.rotation.x = -Math.PI / 2;
  shadowDisc.position.y = 0.025;

  root.add(torso, head, visor, leftLeg, rightLeg, leftArm, rightArm, shadowDisc);
  return { root, leftLeg, rightLeg, leftArm, rightArm };
}

export const GamePreview3D: React.FC<GamePreview3DProps> = ({
  locale,
  projectTitle,
  spec,
  modifying,
  onModifyPrompt,
  onOpenExplorer,
}) => {
  const mountRef = useRef<HTMLDivElement | null>(null);
  const specRef = useRef(spec);
  specRef.current = spec;

  const [paused, setPaused] = useState(false);
  const pausedRef = useRef(false);
  pausedRef.current = paused;

  const [cameraMode, setCameraMode] = useState<CameraMode>('chase');
  const cameraModeRef = useRef<CameraMode>('chase');
  cameraModeRef.current = cameraMode;

  const [hud, setHud] = useState({ speedKmh: 0, gear: 1, rpm: 950, distanceM: 0, suspensionMm: 0 });
  const [modPrompt, setModPrompt] = useState('');
  const [modFeedback, setModFeedback] = useState<string | null>(null);

  const touchInputRef = useRef({ throttle: 0, brake: 0, steer: 0, handbrake: false, boost: false, jump: false });
  const resetFlagRef = useRef(false);

  // Mount Three.js WebGL scene cleanly once per spec structural revision
  const sceneKey = JSON.stringify({
    genre: spec.genre,
    worldTheme: spec.worldTheme,
    primaryColor: spec.vehicle.primaryColor,
    clearcoat: spec.vehicle.clearcoat,
    metalness: spec.vehicle.metalness,
    roughness: spec.vehicle.roughness,
    exposure: spec.lighting.exposure,
    reflectionIntensity: spec.lighting.reflectionIntensity,
    skyHorizonColor: spec.lighting.skyHorizonColor,
    cityBlockCount: spec.world.cityBlockCount,
    treeCount: spec.world.treeCount,
  });

  useEffect(() => {
    const container = mountRef.current;
    if (!container) return;

    const isSoftwareGl = detectSoftwareGl();
    const width = Math.max(container.clientWidth, 320);
    const height = Math.max(container.clientHeight, 320);

    const renderer = new THREE.WebGLRenderer({
      antialias: !isSoftwareGl,
      powerPreference: 'high-performance',
    });
    renderer.setSize(width, height);
    renderer.setPixelRatio(isSoftwareGl ? 1 : Math.min(window.devicePixelRatio, 2));
    renderer.outputColorSpace = THREE.SRGBColorSpace;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = Math.max(0.75, Math.min(1.6, specRef.current.lighting.exposure || 1.12));
    renderer.shadowMap.enabled = !isSoftwareGl;
    renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    container.innerHTML = '';
    container.appendChild(renderer.domElement);

    const scene = new THREE.Scene();
    const skyColor = new THREE.Color(specRef.current.lighting.skyHorizonColor || '#DBEAFE');
    scene.background = skyColor;
    scene.fog = new THREE.FogExp2(skyColor.getHex(), Math.min(0.012, Math.max(0.002, specRef.current.lighting.fogDensity || 0.0042)));

    // Mandatory studio environment map for crisp metallic/clearcoat reflections
    const pmrem = new THREE.PMREMGenerator(renderer);
    const envTex = pmrem.fromScene(new RoomEnvironment(), 0.04).texture;
    scene.environment = envTex;
    scene.environmentIntensity = Math.max(0.5, Math.min(2.0, specRef.current.lighting.reflectionIntensity || 1.0));
    pmrem.dispose();

    const camera = new THREE.PerspectiveCamera(62, width / height, 0.2, 420);

    // Warm/cool 3-point outdoor lighting
    const hemi = new THREE.HemisphereLight(0xdbeafe, 0x475569, 0.85);
    scene.add(hemi);

    const sun = new THREE.DirectionalLight(0xfff7ed, 2.2);
    const elevRad = THREE.MathUtils.degToRad(Math.max(15, Math.min(75, specRef.current.lighting.sunElevation || 42)));
    sun.position.set(55, Math.sin(elevRad) * 90, 45);
    if (!isSoftwareGl) {
      sun.castShadow = true;
      sun.shadow.mapSize.set(1024, 1024);
      sun.shadow.camera.left = -70;
      sun.shadow.camera.right = 70;
      sun.shadow.camera.top = 70;
      sun.shadow.camera.bottom = -70;
      sun.shadow.bias = -0.0005;
    }
    scene.add(sun);

    const maxAniso = renderer.capabilities.getMaxAnisotropy();

    // Ground terrain extending far beyond playable perimeter (natural horizon fade)
    const terrainGeo = new THREE.PlaneGeometry(520, 520);
    const terrainMat = new THREE.MeshStandardMaterial({
      color: specRef.current.worldTheme === 'night_metropolis' ? 0x1e293b : 0x94a3b8,
      roughness: 0.92,
      metalness: 0.05,
    });
    const terrain = new THREE.Mesh(terrainGeo, terrainMat);
    terrain.rotation.x = -Math.PI / 2;
    terrain.receiveShadow = true;
    scene.add(terrain);

    // Open-world Asphalt Road Grid (offset Y >= 0.02 to prevent Z-fighting)
    const roadTex = createRoadAsphaltTexture(maxAniso);
    roadTex.repeat.set(1, 22);
    const roadMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      map: roadTex,
      roughness: 0.78,
      metalness: 0.05,
    });

    const roadWidth = Math.max(9, Math.min(18, specRef.current.world.roadWidth || 12));
    const roadOffsets = [-90, -45, 0, 45, 90];
    for (const rx of roadOffsets) {
      const nsRoad = new THREE.Mesh(new THREE.PlaneGeometry(roadWidth, 290), roadMat);
      nsRoad.rotation.x = -Math.PI / 2;
      nsRoad.position.set(rx, 0.025, 0);
      nsRoad.receiveShadow = true;
      scene.add(nsRoad);
    }

    const ewTex = createRoadAsphaltTexture(maxAniso);
    ewTex.repeat.set(1, 22);
    const ewMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      map: ewTex,
      roughness: 0.78,
      metalness: 0.05,
    });
    for (const rz of roadOffsets) {
      const ewRoad = new THREE.Mesh(new THREE.PlaneGeometry(roadWidth, 290), ewMat);
      ewRoad.rotation.x = -Math.PI / 2;
      ewRoad.rotation.z = Math.PI / 2;
      ewRoad.position.set(0, 0.032, rz);
      ewRoad.receiveShadow = true;
      scene.add(ewRoad);
    }

    // Clean asphalt intersection pads so curb stripes never cut across intersections
    const intersectionMat = new THREE.MeshStandardMaterial({
      color: 0x334155,
      roughness: 0.8,
      metalness: 0.05,
    });
    const intersectionGeo = new THREE.PlaneGeometry(roadWidth + 0.15, roadWidth + 0.15);
    for (const rx of roadOffsets) {
      for (const rz of roadOffsets) {
        const pad = new THREE.Mesh(intersectionGeo, intersectionMat);
        pad.rotation.x = -Math.PI / 2;
        pad.position.set(rx, 0.04, rz);
        pad.receiveShadow = true;
        scene.add(pad);
      }
    }

    // Instanced Open-World City Buildings (placed cleanly in city blocks, leaving roads clear!)
    const facadeTex = createBuildingFacadeTexture(maxAniso);
    facadeTex.repeat.set(2, 3);
    const buildingGeo = new THREE.BoxGeometry(1, 1, 1);
    const buildingMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      map: facadeTex,
      roughness: 0.55,
      metalness: 0.18,
    });

    const blockCenters: Array<[number, number]> = [];
    const blockCoords = [-67.5, -22.5, 22.5, 67.5];
    for (const bx of blockCoords) {
      for (const bz of blockCoords) {
        blockCenters.push([bx, bz]);
      }
    }

    const buildingList: Array<{ x: number; z: number; w: number; h: number; d: number; tint: number }> = [];
    const palette = [0xf8fafc, 0xe2e8f0, 0xdbeafe, 0xfef3c7, 0xede9fe];
    blockCenters.forEach(([cx, cz], idx) => {
      const subOffsets: Array<[number, number]> = [
        [-8, -8],
        [8, -8],
        [-8, 8],
        [8, 8],
      ];
      subOffsets.forEach(([ox, oz], subIdx) => {
        const seed = (idx * 7 + subIdx * 13) % 19;
        const h = 10 + seed * 1.9 + (idx % 3 === 0 ? 12 : 0);
        const w = 10 + (seed % 4) * 1.2;
        const d = 10 + ((seed + 2) % 4) * 1.2;
        buildingList.push({
          x: cx + ox,
          z: cz + oz,
          w,
          h,
          d,
          tint: palette[(idx + subIdx) % palette.length],
        });
      });
    });

    const buildingMesh = new THREE.InstancedMesh(buildingGeo, buildingMat, buildingList.length);
    const dummy = new THREE.Object3D();
    const tmpColor = new THREE.Color();
    buildingList.forEach((b, i) => {
      dummy.position.set(b.x, b.h / 2, b.z);
      dummy.scale.set(b.w, b.h, b.d);
      dummy.rotation.set(0, 0, 0);
      dummy.updateMatrix();
      buildingMesh.setMatrixAt(i, dummy.matrix);
      tmpColor.setHex(b.tint);
      buildingMesh.setColorAt(i, tmpColor);
    });
    buildingMesh.instanceMatrix.needsUpdate = true;
    if (buildingMesh.instanceColor) buildingMesh.instanceColor.needsUpdate = true;
    buildingMesh.computeBoundingSphere();
    scene.add(buildingMesh);

    // Tall landmark tower framed directly in the spawn camera vista (-Z axis)
    const landmarkGroup = new THREE.Group();
    const towerCore = new THREE.Mesh(
      new THREE.CylinderGeometry(3.2, 4.4, 52, 8),
      new THREE.MeshStandardMaterial({ color: 0x2563eb, metalness: 0.45, roughness: 0.3 })
    );
    towerCore.position.y = 26;
    const towerCrown = new THREE.Mesh(
      new THREE.ConeGeometry(4.5, 10, 8),
      new THREE.MeshStandardMaterial({ color: 0xea580c, metalness: 0.5, roughness: 0.25 })
    );
    towerCrown.position.y = 57;
    landmarkGroup.add(towerCore, towerCrown);
    landmarkGroup.position.set(22, 0, -112);
    scene.add(landmarkGroup);

    // Instanced Roadside Trees (trunk + foliage canopy)
    const treeCount = Math.min(64, Math.max(16, specRef.current.world.treeCount || 40));
    const trunkMesh = new THREE.InstancedMesh(
      new THREE.CylinderGeometry(0.24, 0.34, 2.2, 8),
      new THREE.MeshStandardMaterial({ color: 0x78350f, roughness: 0.9 }),
      treeCount
    );
    const canopyMesh = new THREE.InstancedMesh(
      new THREE.DodecahedronGeometry(1.65, 0),
      new THREE.MeshStandardMaterial({ color: 0x16a34a, roughness: 0.8 }),
      treeCount
    );
    for (let i = 0; i < treeCount; i++) {
      const side = i % 2 === 0 ? -1 : 1;
      const zPos = -115 + ((i * 11) % 230);
      const xPos = side * (roadWidth / 2 + 2.6 + (i % 3 === 0 ? 45 : 0));
      const sc = 0.88 + ((i * 17) % 10) * 0.03;
      dummy.position.set(xPos, 1.1 * sc, zPos);
      dummy.scale.set(sc, sc, sc);
      dummy.updateMatrix();
      trunkMesh.setMatrixAt(i, dummy.matrix);

      dummy.position.set(xPos, 3.1 * sc, zPos);
      dummy.scale.set(sc, sc * 1.15, sc);
      dummy.updateMatrix();
      canopyMesh.setMatrixAt(i, dummy.matrix);
      tmpColor.setHex(i % 3 === 0 ? 0x15803d : i % 3 === 1 ? 0x16a34a : 0x22c55e);
      canopyMesh.setColorAt(i, tmpColor);
    }
    trunkMesh.instanceMatrix.needsUpdate = true;
    canopyMesh.instanceMatrix.needsUpdate = true;
    if (canopyMesh.instanceColor) canopyMesh.instanceColor.needsUpdate = true;
    scene.add(trunkMesh, canopyMesh);

    // Player Actor (Composite 3D Car OR Composite 3D Character)
    const isDriving = specRef.current.genre === 'driving';
    const carRig = isDriving ? buildCompositeSportsCar(specRef.current.vehicle) : null;
    const charRig = !isDriving ? buildCompositeCharacter(specRef.current.vehicle.primaryColor) : null;

    if (carRig) scene.add(carRig.root);
    if (charRig) scene.add(charRig.root);

    let vehicleState = createInitialVehicleState();
    let charState = createInitialCharacterState();
    let orbitAngle = 0;

    // Input handling on window (WASD + Arrows + C camera + P/Esc pause)
    const keys = new Set<string>();
    const onKeyDown = (e: KeyboardEvent) => {
      const activeTag = document.activeElement?.tagName;
      if (activeTag === 'INPUT' || activeTag === 'TEXTAREA') return;
      const code = e.code;
      keys.add(code);
      if (code === 'KeyC') {
        setCameraMode((prev) => cycleCameraMode(prev, specRef.current.cameras));
      } else if (code === 'KeyP' || code === 'Escape') {
        setPaused((p) => !p);
      } else if (code === 'KeyR') {
        resetFlagRef.current = true;
      }
    };
    const onKeyUp = (e: KeyboardEvent) => {
      keys.delete(e.code);
    };
    const onBlur = () => {
      keys.clear();
    };
    window.addEventListener('keydown', onKeyDown);
    window.addEventListener('keyup', onKeyUp);
    window.addEventListener('blur', onBlur);

    // ResizeObserver for crisp responsive viewport
    const resizeObs = new ResizeObserver((entries) => {
      const entry = entries[0];
      if (!entry) return;
      const w = Math.max(entry.contentRect.width, 320);
      const h = Math.max(entry.contentRect.height, 260);
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    resizeObs.observe(container);

    // Scratch vectors outside animation loop (Zero GC)
    const desiredCamPos = new THREE.Vector3();
    const lookTarget = new THREE.Vector3();
    let lastTime = performance.now();
    let hudTimer = 0;
    let frameId = 0;
    let disposed = false;

    function afterDraw(cb: () => void) {
      const gl = renderer.getContext() as WebGL2RenderingContext;
      const sync = gl.fenceSync(gl.SYNC_GPU_COMMANDS_COMPLETE, 0);
      gl.flush();
      const poll = () => {
        if (disposed) {
          if (sync) gl.deleteSync(sync);
          return;
        }
        const state = sync && gl.getSyncParameter(sync, gl.SYNC_STATUS);
        if (state === gl.UNSIGNALED) {
          frameId = window.setTimeout(poll, 5);
        } else {
          if (sync) gl.deleteSync(sync);
          frameId = window.setTimeout(cb, 80);
        }
      };
      frameId = window.setTimeout(poll, 5);
    }

    // Initial camera placement facing open avenue and landmark tower
    camera.position.set(0, 3.6, 16.5);
    camera.lookAt(0, 1.4, -10);

    function tick() {
      if (disposed) return;
      const now = performance.now();
      const dt = Math.min(0.05, Math.max(0.001, (now - lastTime) / 1000));
      lastTime = now;

      if (resetFlagRef.current) {
        vehicleState = createInitialVehicleState();
        charState = createInitialCharacterState();
        resetFlagRef.current = false;
      }

      if (!pausedRef.current) {
        const tIn = touchInputRef.current;
        const throttle = keys.has('KeyW') || keys.has('ArrowUp') ? 1 : tIn.throttle;
        const brake = keys.has('KeyS') || keys.has('ArrowDown') ? 1 : tIn.brake;
        const steerLeft = keys.has('KeyA') || keys.has('ArrowLeft') ? -1 : 0;
        const steerRight = keys.has('KeyD') || keys.has('ArrowRight') ? 1 : 0;
        const steer = steerLeft + steerRight !== 0 ? steerLeft + steerRight : tIn.steer;
        const handbrake = keys.has('Space') || tIn.handbrake;
        const boost = keys.has('ShiftLeft') || keys.has('ShiftRight') || tIn.boost;

        if (isDriving && carRig) {
          vehicleState = stepVehiclePhysics(
            vehicleState,
            { throttle, brake, steer, handbrake, boost },
            specRef.current.vehicle,
            dt
          );

          carRig.root.position.set(vehicleState.x, 0, vehicleState.z);
          carRig.root.rotation.y = vehicleState.heading;
          carRig.bodyRig.position.y = vehicleState.suspensionOffset;
          carRig.bodyRig.rotation.x = vehicleState.pitch;
          carRig.bodyRig.rotation.z = vehicleState.roll;

          for (const pivot of carRig.frontWheelPivots) {
            pivot.rotation.y = -vehicleState.steerAngle;
          }
          for (const wheel of carRig.wheelMeshes) {
            wheel.rotation.x = -vehicleState.wheelSpin;
          }

          // Camera Modes
          const mode = cameraModeRef.current;
          const sinH = Math.sin(vehicleState.heading);
          const cosH = Math.cos(vehicleState.heading);

          if (mode === 'chase') {
            desiredCamPos.set(
              vehicleState.x + sinH * 8.6,
              3.25 + vehicleState.suspensionOffset * 0.5,
              vehicleState.z + cosH * 8.6
            );
            lookTarget.set(vehicleState.x - sinH * 6, 1.35, vehicleState.z - cosH * 6);
          } else if (mode === 'hood') {
            desiredCamPos.set(
              vehicleState.x - sinH * 0.35,
              1.68 + vehicleState.suspensionOffset,
              vehicleState.z - cosH * 0.35
            );
            lookTarget.set(vehicleState.x - sinH * 18, 1.3, vehicleState.z - cosH * 18);
          } else if (mode === 'orbit') {
            orbitAngle += dt * 0.65;
            desiredCamPos.set(
              vehicleState.x + Math.sin(orbitAngle) * 10.5,
              4.2,
              vehicleState.z + Math.cos(orbitAngle) * 10.5
            );
            lookTarget.set(vehicleState.x, 1.2, vehicleState.z);
          } else {
            // Cinematic low sweeping side-chase
            desiredCamPos.set(
              vehicleState.x + sinH * 5.2 + cosH * 6.4,
              2.2,
              vehicleState.z + cosH * 5.2 - sinH * 6.4
            );
            lookTarget.set(vehicleState.x - sinH * 3, 1.1, vehicleState.z - cosH * 3);
          }

          const camDamp = 1 - Math.exp(-7.5 * dt);
          camera.position.lerp(desiredCamPos, mode === 'hood' ? 0.6 : camDamp);
          camera.lookAt(lookTarget);

          hudTimer += dt;
          if (hudTimer >= 0.12) {
            hudTimer = 0;
            setHud({
              speedKmh: Math.round(Math.abs(vehicleState.speed) * 3.6),
              gear: vehicleState.gear,
              rpm: vehicleState.rpm,
              distanceM: Math.round(vehicleState.distanceMeters),
              suspensionMm: Math.round(vehicleState.suspensionOffset * 1000),
            });
          }
        } else if (charRig) {
          const moveX = steer;
          const moveZ = brake - throttle;
          charState = stepCharacterPhysics(charState, moveX, moveZ, handbrake || tIn.jump, dt);
          charRig.root.position.set(charState.x, charState.y, charState.z);
          charRig.root.rotation.y = charState.heading;
          const swing = Math.sin(charState.gaitPhase) * Math.min(0.65, charState.speed * 0.07);
          charRig.leftLeg.rotation.x = swing;
          charRig.rightLeg.rotation.x = -swing;
          charRig.leftArm.rotation.x = -swing * 0.8;
          charRig.rightArm.rotation.x = swing * 0.8;

          desiredCamPos.set(charState.x, charState.y + 4.4, charState.z + 9.2);
          camera.position.lerp(desiredCamPos, 1 - Math.exp(-6.5 * dt));
          camera.lookAt(charState.x, charState.y + 1.5, charState.z);

          hudTimer += dt;
          if (hudTimer >= 0.15) {
            hudTimer = 0;
            setHud({
              speedKmh: Math.round(charState.speed * 3.6),
              gear: 1,
              rpm: 0,
              distanceM: Math.round(Math.hypot(charState.x, charState.z)),
              suspensionMm: Math.round(charState.y * 100),
            });
          }
        }
      }

      renderer.render(scene, camera);
      if (isSoftwareGl) afterDraw(tick);
      else frameId = requestAnimationFrame(tick);
    }

    if (!isSoftwareGl) {
      renderer.compile(scene, camera);
    }
    tick();

    return () => {
      disposed = true;
      cancelAnimationFrame(frameId);
      clearTimeout(frameId);
      resizeObs.disconnect();
      window.removeEventListener('keydown', onKeyDown);
      window.removeEventListener('keyup', onKeyUp);
      window.removeEventListener('blur', onBlur);
      envTex.dispose();
      roadTex.dispose();
      ewTex.dispose();
      facadeTex.dispose();
      renderer.dispose();
    };
  }, [sceneKey]);

  const handlePromptSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!modPrompt.trim() || modifying) return;
    setModFeedback(null);
    await onModifyPrompt(modPrompt.trim());
    setModFeedback(
      t(locale, 'تم تطبيق التعديل على ملفات Godot وتحديث المعاينة الحية.', 'Applied modification to Godot files and synced live 3D preview.')
    );
    setModPrompt('');
  };

  return (
    <div className="h-full flex flex-col gap-4">
      {/* Live Playable 3D Viewport */}
      <div className="relative flex-1 min-h-[440px] rounded-xl overflow-hidden border border-slate-200 bg-slate-900">
        {/* Isolated WebGL canvas mount */}
        <div ref={mountRef} data-testid="game-preview-canvas" className="w-full h-full min-h-[440px]" />

        {/* Top-left compact live telemetry HUD (solid rgba, zero backdrop-blur!) */}
        <div
          dir="ltr"
          className="pointer-events-none absolute top-4 left-4 flex items-center gap-4 px-4 py-2.5 rounded-lg bg-[#0F172A]/88 text-white border border-white/10"
        >
          <div>
            <div className="text-[10px] uppercase tracking-wider text-slate-400">
              {spec.genre === 'driving' ? 'SPEED' : 'VELOCITY'}
            </div>
            <div className="font-mono text-2xl font-bold tabular-nums leading-none mt-0.5">
              {hud.speedKmh} <span className="text-xs font-normal text-slate-300">KM/H</span>
            </div>
          </div>
          {spec.genre === 'driving' && (
            <>
              <div className="h-7 w-px bg-white/15" />
              <div>
                <div className="text-[10px] uppercase tracking-wider text-slate-400">GEAR</div>
                <div className="font-mono text-xl font-bold text-[#FB923C] tabular-nums leading-none mt-0.5">
                  {hud.gear === 0 ? 'R' : `G${hud.gear}`}
                </div>
              </div>
              <div className="h-7 w-px bg-white/15" />
              <div>
                <div className="text-[10px] uppercase tracking-wider text-slate-400">SUSP</div>
                <div className="font-mono text-sm font-semibold text-sky-300 tabular-nums leading-none mt-1">
                  {hud.suspensionMm >= 0 ? `+${hud.suspensionMm}` : hud.suspensionMm}mm
                </div>
              </div>
            </>
          )}
        </div>

        {/* Top-right compact game controls */}
        <div className="absolute top-4 right-4 flex items-center gap-2">
          <button
            type="button"
            onClick={(e) => {
              e.currentTarget.blur();
              setCameraMode((prev) => cycleCameraMode(prev, spec.cameras));
            }}
            aria-label="Switch Camera"
            className="inline-flex items-center gap-1.5 px-3 py-2 rounded-lg bg-[#0F172A]/88 hover:bg-[#1E293B] text-white text-xs font-semibold border border-white/10 cursor-pointer whitespace-nowrap"
          >
            <Camera className="w-3.5 h-3.5 text-[#38BDF8]" />
            <span className="uppercase font-mono">{cameraMode}</span>
          </button>

          <button
            type="button"
            onClick={(e) => {
              e.currentTarget.blur();
              resetFlagRef.current = true;
            }}
            aria-label="Reset Vehicle Position"
            className="p-2 rounded-lg bg-[#0F172A]/88 hover:bg-[#1E293B] text-white border border-white/10 cursor-pointer"
          >
            <RotateCcw className="w-4 h-4" />
          </button>

          <button
            type="button"
            onClick={(e) => {
              e.currentTarget.blur();
              setPaused((p) => !p);
            }}
            aria-label={paused ? 'Resume Game' : 'Pause Game'}
            className="p-2 rounded-lg bg-[#0F172A]/88 hover:bg-[#1E293B] text-white border border-white/10 cursor-pointer"
          >
            {paused ? <Play className="w-4 h-4" /> : <Pause className="w-4 h-4" />}
          </button>
        </div>

        {/* Android Touch Controls + Keyboard Hint Dock (Bottom, always LTR so steering is left & throttle is right) */}
        <div dir="ltr" className="pointer-events-none absolute inset-x-4 bottom-4 flex items-end justify-between gap-4">
          {/* Left Touch Steering */}
          <div className="pointer-events-auto flex items-center gap-2" dir="ltr">
            <button
              type="button"
              aria-label="Steer Left"
              onPointerDown={() => (touchInputRef.current.steer = -1)}
              onPointerUp={() => (touchInputRef.current.steer = 0)}
              onPointerLeave={() => (touchInputRef.current.steer = 0)}
              className="w-11 h-11 rounded-lg bg-[#0F172A]/85 active:bg-[#2563EB] text-white flex items-center justify-center border border-white/15 cursor-pointer"
            >
              <ChevronLeft className="w-5 h-5" />
            </button>
            <button
              type="button"
              aria-label="Steer Right"
              onPointerDown={() => (touchInputRef.current.steer = 1)}
              onPointerUp={() => (touchInputRef.current.steer = 0)}
              onPointerLeave={() => (touchInputRef.current.steer = 0)}
              className="w-11 h-11 rounded-lg bg-[#0F172A]/85 active:bg-[#2563EB] text-white flex items-center justify-center border border-white/15 cursor-pointer"
            >
              <ChevronRight className="w-5 h-5" />
            </button>
          </div>

          <div className="hidden md:block text-[11px] font-mono text-white/90 bg-[#0F172A]/75 px-3 py-1.5 rounded-md">
            WASD / Arrows Drive · Shift Boost · Space {spec.genre === 'driving' ? 'Brake' : 'Jump'} · C Camera · P Pause
          </div>

          {/* Right Touch Throttle / Brake */}
          <div className="pointer-events-auto flex items-center gap-2" dir="ltr">
            <button
              type="button"
              aria-label="Brake or Reverse"
              onPointerDown={() => (touchInputRef.current.brake = 1)}
              onPointerUp={() => (touchInputRef.current.brake = 0)}
              onPointerLeave={() => (touchInputRef.current.brake = 0)}
              className="w-11 h-11 rounded-lg bg-[#0F172A]/85 active:bg-red-600 text-white flex items-center justify-center border border-white/15 cursor-pointer"
            >
              <ChevronDown className="w-5 h-5" />
            </button>
            <button
              type="button"
              aria-label="Accelerate Forward"
              onPointerDown={() => (touchInputRef.current.throttle = 1)}
              onPointerUp={() => (touchInputRef.current.throttle = 0)}
              onPointerLeave={() => (touchInputRef.current.throttle = 0)}
              className="w-11 h-11 rounded-lg bg-[#EA580C]/95 active:bg-[#C2410C] text-white flex items-center justify-center border border-white/15 cursor-pointer"
            >
              <ChevronUp className="w-5 h-5" />
            </button>
          </div>
        </div>

        {/* Pause Menu Modal */}
        {paused && (
          <div className="absolute inset-0 bg-[#0F172A]/75 flex items-center justify-center p-4">
            <div className="bg-white rounded-xl p-6 max-w-sm w-full text-center shadow-lg border border-slate-200">
              <h3 className="font-display text-lg font-bold text-slate-900 mb-1">{projectTitle}</h3>
              <p className="text-xs text-slate-500 mb-5">
                {t(locale, 'تم إيقاف المعاينة مؤقتاً', 'Live Preview Paused')}
              </p>
              <div className="flex flex-col gap-2.5">
                <button
                  type="button"
                  onClick={() => setPaused(false)}
                  className="w-full py-2.5 rounded-lg bg-[#EA580C] hover:bg-[#C2410C] text-white text-sm font-semibold cursor-pointer"
                >
                  {t(locale, 'استئناف اللعب', 'Resume Game')}
                </button>
                <button
                  type="button"
                  onClick={() => {
                    resetFlagRef.current = true;
                    setPaused(false);
                  }}
                  className="w-full py-2.5 rounded-lg bg-slate-100 hover:bg-slate-200 text-slate-800 text-sm font-semibold cursor-pointer"
                >
                  {t(locale, 'إعادة التموضع', 'Restart Position')}
                </button>
                <button
                  type="button"
                  onClick={onOpenExplorer}
                  className="w-full py-2.5 rounded-lg border border-slate-200 hover:bg-slate-50 text-slate-700 text-sm font-semibold cursor-pointer inline-flex items-center justify-center gap-2"
                >
                  <FolderCode className="w-4 h-4" />
                  <span>{t(locale, 'العودة إلى محرر المشروع', 'Return to Project Explorer')}</span>
                </button>
              </div>
            </div>
          </div>
        )}
      </div>

      {/* Honest Runtime Note + Live Modification Prompt Bar */}
      <section className="bg-white border border-slate-200 rounded-xl p-4">
        <div className="flex flex-wrap items-center justify-between gap-2 mb-3">
          <div className="text-xs text-slate-600">
            <span className="font-semibold text-slate-900">
              {t(locale, 'معاينة WebGL متزامنة مع مشروع Godot 4:', 'Live WebGL Runtime synced with Godot 4 project:')}
            </span>{' '}
            {t(
              locale,
              'في تطبيق Android الأصلي تُشغَّل اللعبة عبر Godot Android Runtime، وهنا تُحاكي الفيزياء والإضاءة والتعليق مباشرة من runtime_spec.json وملفات المشروع.',
              'On Android devices, games launch natively via Godot Android Runtime; here in the browser studio, WebGL runs the synced physics, suspension, shaders, and lighting live.'
            )}
          </div>
          <button
            type="button"
            onClick={() => setModPrompt(EXAMPLE_MODIFY_PROMPT_AR)}
            className="text-xs font-medium text-[#7C3AED] hover:underline cursor-pointer whitespace-nowrap"
          >
            {t(locale, 'استخدام مثال تعديل السيارات', 'Use Car Upgrade Prompt')}
          </button>
        </div>

        <form onSubmit={handlePromptSubmit} className="flex flex-col sm:flex-row gap-2.5">
          <input
            type="text"
            value={modPrompt}
            onChange={(e) => setModPrompt(e.target.value)}
            placeholder={t(
              locale,
              'اطلب تعديلاً على اللعبة (مثال: اجعل السيارات أكثر واقعية وحسّن التعليق والانعكاسات والإضاءة)...',
              'Request incremental game improvements (e.g. realistic suspension, clearcoat reflections, lighting)...'
            )}
            className="flex-1 px-4 py-2.5 rounded-lg border border-slate-200 text-sm text-slate-900 placeholder:text-slate-400 focus:outline-none focus:border-[#2563EB]"
          />
          <button
            type="submit"
            disabled={modifying || modPrompt.trim().length < 4}
            className="inline-flex items-center justify-center gap-2 px-5 py-2.5 rounded-lg bg-[#7C3AED] hover:bg-[#6D28D9] disabled:opacity-50 text-white text-sm font-semibold cursor-pointer whitespace-nowrap"
          >
            {modifying ? <Loader2 className="w-4 h-4 animate-spin" /> : <Sparkles className="w-4 h-4" />}
            <span>{modifying ? t(locale, 'جاري التعديل...', 'Applying...') : t(locale, 'تعديل اللعبة بالذكاء الاصطناعي', 'Modify Game')}</span>
            {!modifying && <Send className="w-3.5 h-3.5" />}
          </button>
        </form>

        {modFeedback && <p className="mt-2.5 text-xs font-medium text-emerald-700">{modFeedback}</p>}
      </section>
    </div>
  );
};
