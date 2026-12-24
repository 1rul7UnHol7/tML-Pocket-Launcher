import type { Preferences } from '../domain/types';

export interface NativeModDependency {
  name: string;
  title: string;
  requiredVersion: string;
  installedVersion: string;
  optional: boolean;
  status: 'missing' | 'outdated' | 'disabled' | 'enabled';
}

export interface NativeMod {
  id: string;
  title: string;
  version: string;
  loaderVersion: string;
  author: string;
  description: string;
  deps: string[];
  dependencies?: NativeModDependency[];
  side: number;
  size: number;
  enabled: boolean;
  error?: string;
  builtin?: boolean;
  changed?: number;
}
export interface NativePack {
  name: string;
  mods: string[];
}
export interface NativePatch {
  workshopPreview?: string;
  settings?: Array<{ key: string; label: string; type: 'boolean' | 'integer' | 'choice'; default: boolean | number | string; min?: number; max?: number; choices?: string[] }>;
  values?: Record<string, boolean | number | string>;
  defaultArguments?: string[];
  codePatch?: boolean;
  revision?: string;
  author?: string;
  lastRun?: { state: string; message: string };
  scope?: 'game' | 'mod';
  targetMod?: string;
  targetModVersion?: string;
  configFile?: string;
  builtin?: boolean;
  required?: boolean;
  version?: string;
  id: string;
  name: string;
  description: string;
  targetVersion?: string;
  launchArguments: string[];
  enabled: boolean;
}
export type PerformanceProfile = 'power-saving' | 'balanced' | 'high' | 'max';

export interface NativePreferences extends Partial<Preferences> {
  controlTextureSource?: 'drawn' | 'pe' | 'calamity';
  autoBackup?: boolean;
  wifiOnly?: boolean;
  launchArguments?: string[];
  rendererPlugin?: string;
  dotnetRuntime?: '10' | '11';
  cpuScheduling?: 'system' | 'performance';
  performanceProfile?: PerformanceProfile;
  gameCores?: string;
  steadyCores?: boolean;
  gpuHighClock?: boolean;
  turnipSysmem?: boolean;
  vulkanDriver?: string;
  renderResolutionPercent?: number;
  fixed1080p?: boolean;
  customResolutionEnabled?: boolean;
  customResolutionWidth?: number;
  customResolutionHeight?: number;
  highRefreshRate?: boolean;
  gameFrameRateCap?: 0 | 60 | 120;
  vulkanDiagnostics?: boolean;
  glesDiscardTargets?: boolean;
  textureMemorySaving?: boolean;
  textureOriginalsOnDisk?: boolean;
  managedMemoryMode?: 'default' | 'balanced' | 'aggressive';
  managedHeapLimitMiB?: number;
  discordPresence?: boolean;
}
export interface NativeRenderer {
  identity: string;
  packageName: string;
  packageVersion: string;
  rendererId: string;
  displayName: string;
  description: string;
  backend: string;
}
export interface NativeInstalledVersion {
  id: string;
  version: string;
  active: boolean;
  available: boolean;
}
export type TerrariaSource = 'steam' | 'gog' | 'android';
export interface NativeInstalledTerraria {
  source: TerrariaSource;
  version: string;
  active: boolean;
  hasPeTextures: boolean;
}
export interface NativeInstance {
  id: string;
  name: string;
  active: boolean;
  archived?: boolean;
  deleting?: boolean;
  versionId?: string;
}
export interface NativeSnapshot {
  protocol: 1;
  systemLocale?: string;
  releaseSource?: 'GitHub' | 'Gitee';
  busy: boolean;
  launchBlocked?: boolean;
  launchMessage?: string;
  message: string;
  progress: number;
  error: string | null;
  retry: boolean;
  operation: string;
  downloadCanPause?: boolean;
  launchStage?: 'resources' | 'ownership' | 'controls' | 'handoff' | null;
  ready: boolean;
  peContentMismatch?: boolean;
  storageGranted?: boolean;
  runtime: boolean;
  effectiveRuntime?: '10' | '11';
  dotnetRuntimes?: ('10' | '11')[];
  net11DownloadSupported?: boolean;
  net11Installed?: boolean;
  modDevelopmentInstalled?: boolean;
  terraria: string | null;
  androidPackage?: string;
  packageRevision?: number;
  terrariaSource?: TerrariaSource | null;
  installedTerraria?: NativeInstalledTerraria[];
  tml: string | null;
  installedVersions?: NativeInstalledVersion[];
  instances?: NativeInstance[];
  activeInstance?: string;
  mods: NativeMod[];
  packs: NativePack[];
  patches: NativePatch[];
  renderers?: NativeRenderer[];
  customVulkanSupported?: boolean;
  customVulkanDrivers?: { id: string; name: string }[];
  engineEffects?: { tier?: string };
  deviceInfo?: {
    model: string;
    soc: string;
    cpuCores: number;
    cpuIds?: number[];
    kgslAvailable?: boolean;
    androidVersion: string;
    sdkInt: number;
    is64Bit: boolean;
    totalRamMiB: number;
    availableRamMiB: number;
    autoHeapLimitMiB: number;
    safeMaxHeapLimitMiB: number;
  };
  systemMemory?: NativeSystemMemory;
  renderDiagnosticsArmed?: boolean;
  hasRenderReport?: boolean;
  deviceTotalRamMiB?: number;
  preferences: NativePreferences;
  appVersion: string;
  discordPresenceAvailable?: boolean;
}
export interface NativeSystemMemory {
  totalMiB: number;
  availableMiB: number;
  usedMiB: number;
  defaultLimitMiB: number;
  maxLimitMiB: number;
}
export interface NativeRelease {
  id: string;
  tag: string;
  name: string;
  preview: boolean;
  size: number;
}
export interface ReleasePage {
  source: 'gitee' | 'github';
  pinnedOnly: boolean;
  releases: NativeRelease[];
  hasMore: boolean;
}
