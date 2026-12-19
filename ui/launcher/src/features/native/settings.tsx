import { useEffect, useState } from 'react';
import { Badge, Button, SettingRow, Switch } from '../../components/ui';
import { Select } from '../../components/form-controls';
import { MemoryAllocationSetting } from './memory-allocation';
import { useNativeFileBrowser } from './files';
import { useGameActions } from '../game-actions';
import { nativeRequest } from '../../native/bridge';
import type { NativePreferences } from '../../native/models';
import { useTranslation } from '../../i18n';
import { PerformanceProfilePicker, resolvePerformanceProfile } from '../performance-profile';

const HEAVY_MOD_IDS = new Set([
  'calamitymod',
  'calamitymodmusic',
  'thoriummod',
  'fargowiltassouls',
  'starsabove',
  'noxusboss',
  'catalystmod',
  'spiritmod',
  'redemption',
  'sots',
  'infernummode',
]);

function formatMiB(mib: number): string {
  return mib >= 1024 ? `${(mib / 1024).toFixed(1)} GB` : `${mib} MB`;
}

function recommendRamSettings(
  totalRamMiB: number,
  autoHeapMiB: number,
  safeMaxHeapMiB: number,
  is64Bit: boolean,
  enabledMods: number,
  heavyModCount: number,
): { memoryMode: 'default' | 'balanced' | 'aggressive'; heapLimitMiB: number } {
  let memoryMode: 'default' | 'balanced' | 'aggressive';
  if (!is64Bit || (totalRamMiB > 0 && totalRamMiB <= 4608)) {
    memoryMode = heavyModCount > 0 || enabledMods >= 8 ? 'aggressive' : 'balanced';
  } else if (totalRamMiB > 4608 && totalRamMiB <= 6656) {
    if (heavyModCount >= 2 || enabledMods >= 15) memoryMode = 'aggressive';
    else if (heavyModCount >= 1 || enabledMods >= 8) memoryMode = 'balanced';
    else memoryMode = 'default';
  } else {
    memoryMode = heavyModCount >= 3 || enabledMods >= 25 ? 'balanced' : 'default';
  }
  let heapLimitMiB = 0;
  if (is64Bit && totalRamMiB > 6656 && (heavyModCount >= 3 || enabledMods >= 25)) {
    const target = Math.max(
      512,
      Math.min(safeMaxHeapMiB, Math.floor(((totalRamMiB * 65) / 100) / 1024) * 1024),
    );
    heapLimitMiB = target > autoHeapMiB ? target : 0;
  }
  return { memoryMode, heapLimitMiB };
}

export function NativeRuntimeSettings() {
  const { t } = useTranslation();
  const { nativeState, showInfo, notify } = useGameActions();
  const [childLimit, setChildLimit] = useState('unknown');
  useEffect(() => {
    let mounted = true;
    const refresh = () => void nativeRequest<string>('system.childProcessLimit')
      .then((status) => { if (mounted) setChildLimit(status); })
      .catch(() => { if (mounted) setChildLimit('unknown'); });
    refresh();
    window.addEventListener('launcher:files-resume', refresh);
    return () => {
      mounted = false;
      window.removeEventListener('launcher:files-resume', refresh);
    };
  }, []);
  const preferences = nativeState?.preferences;
  const deviceInfo = nativeState?.deviceInfo;
  const is64Bit = deviceInfo?.is64Bit ?? true;
  const totalRamMiB = deviceInfo?.totalRamMiB ?? nativeState?.deviceTotalRamMiB ?? 0;
  const availRamMiB = deviceInfo?.availableRamMiB ?? 0;
  const autoHeapMiB = deviceInfo?.autoHeapLimitMiB ?? 0;
  const safeMaxHeapMiB = Math.max(512, deviceInfo?.safeMaxHeapLimitMiB ?? 12288);
  const enabledMods = (nativeState?.mods ?? []).filter((mod) => mod.enabled && !mod.builtin);
  const detectedHeavyMods = enabledMods.filter((mod) => HEAVY_MOD_IDS.has(mod.id.toLowerCase()));
  const heavyNames = detectedHeavyMods.slice(0, 3).map((mod) => mod.title || mod.id);
  const currentMemoryMode = preferences?.managedMemoryMode ?? 'default';
  const savedHeapMiB = preferences?.managedHeapLimitMiB
    ? Math.max(512, Math.min(safeMaxHeapMiB, preferences.managedHeapLimitMiB))
    : 0;
  const ramRec = recommendRamSettings(
    totalRamMiB,
    autoHeapMiB,
    safeMaxHeapMiB,
    is64Bit,
    enabledMods.length,
    detectedHeavyMods.length,
  );
  const ramMatchesRec =
    currentMemoryMode === ramRec.memoryMode && (!is64Bit || savedHeapMiB === ramRec.heapLimitMiB);
  const memoryModeLabels: Record<'default' | 'balanced' | 'aggressive', string> = {
    default: t('跟随性能模式'),
    balanced: t('均衡'),
    aggressive: t('更省内存'),
  };
  const deviceLine = deviceInfo
    ? `${deviceInfo.model}${deviceInfo.androidVersion ? ` · Android ${deviceInfo.androidVersion}` : ''} (${is64Bit ? '64-bit' : '32-bit'})${deviceInfo.soc ? ` · ${deviceInfo.soc}` : ''} (${deviceInfo.cpuCores}C)`
    : '';
  const ramLine =
    totalRamMiB > 0
      ? t('内存 {total}（可用 {avail}）')
          .replace('{total}', formatMiB(totalRamMiB))
          .replace('{avail}', formatMiB(availRamMiB))
      : '';
  const modsLine =
    detectedHeavyMods.length > 0
      ? t('已启用 {count} 个模组（含 {heavy} 个大型模组：{names}）')
          .replace('{count}', String(enabledMods.length))
          .replace('{heavy}', String(detectedHeavyMods.length))
          .replace('{names}', heavyNames.join('、'))
      : t('已启用 {count} 个模组').replace('{count}', String(enabledMods.length));
  const recDetail = t('建议：回收={gc} · 堆上限={heap}')
    .replace('{gc}', memoryModeLabels[ramRec.memoryMode])
    .replace('{heap}', ramRec.heapLimitMiB > 0 ? formatMiB(ramRec.heapLimitMiB) : t('自动（推荐）'));
  const cpuIds = deviceInfo?.cpuIds ?? [];
  const gameCores = preferences?.gameCores ?? 'profile';
  const custom = gameCores !== 'profile' && gameCores !== 'system';
  const selected = custom ? gameCores.split(',').map(Number) : [];
  const profile = resolvePerformanceProfile(
    preferences?.performanceProfile,
    preferences?.cpuScheduling,
  );
  const save = (patch: Partial<NativePreferences>) =>
    void nativeRequest('settings.save', { preferences: patch }).catch((error: Error) => notify(t(error.message)));
  return (
    <>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('性能模式')}</h2>
          <PerformanceProfilePicker
            value={profile}
            onChange={(performanceProfile) => save({ performanceProfile })}
          />
          <SettingRow title={t('游戏主线程核心')}>
            <Select label={t('游戏主线程核心')} value={custom ? 'custom' : gameCores}
              options={cpuIds.length ? [['profile', t('跟随性能模式')], ['system', t('系统调度')], ['custom', t('自定义核心')]]
                : [['profile', t('跟随性能模式')], ['system', t('系统调度')]]}
              onChange={(mode) => save({ gameCores: mode === 'custom' ? cpuIds.join(',') : mode })} />
          </SettingRow>
          {custom && cpuIds.map(id => (
            <label key={id}><input type="checkbox" checked={selected.includes(id)}
              disabled={selected.length === 1 && selected[0] === id}
              onChange={({ target }) => save({ gameCores: (target.checked ? [...selected, id] :
                selected.filter(cpu => cpu !== id)).sort((a, b) => a - b).join(',') })} /> CPU {id} </label>
          ))}
          {(preferences?.gameFrameRateCap ?? 60) > 0 && <SettingRow title={t('限帧稳定时节省 CPU 功耗')}>
            <Switch label={t('限帧稳定时节省 CPU 功耗')} checked={!!preferences?.steadyCores} onChange={(steadyCores) => save({ steadyCores })} />
          </SettingRow>}
          {deviceInfo?.kgslAvailable && <SettingRow title={t('Adreno GPU 高频（实验）')}>
            <Switch label={t('Adreno GPU 高频（实验）')} checked={!!preferences?.gpuHighClock} onChange={(gpuHighClock) => save({ gpuHighClock })} />
          </SettingRow>}
        </div>
      </section>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('游戏与运行')}</h2>
          {deviceInfo && (
            <>
              <SettingRow
                title={t('设备与内存信息')}
                description={[deviceLine, ramLine, modsLine].filter(Boolean).join(' · ')}
              >
                <Button
                  variant="ghost"
                  onClick={() => {
                    const report = [
                      `Device: ${deviceLine}`,
                      totalRamMiB > 0 ? `RAM: ${formatMiB(totalRamMiB)} total (${formatMiB(availRamMiB)} free)` : '',
                      `Mods: ${enabledMods.length} enabled${heavyNames.length > 0 ? ` (heavy: ${heavyNames.join(', ')})` : ''}`,
                      `GC mode: ${currentMemoryMode} | Heap limit: ${savedHeapMiB > 0 ? `${savedHeapMiB} MiB` : `auto (${autoHeapMiB} MiB)`}`,
                    ]
                      .filter(Boolean)
                      .join('\n');
                    void navigator.clipboard?.writeText(report).then(() => notify(t('已复制设备信息')));
                  }}
                >
                  {t('复制配置')}
                </Button>
              </SettingRow>
              <SettingRow title={t('内存建议配置')} description={recDetail}>
                {ramMatchesRec ? (
                  <Badge tone="green">{t('已是建议配置')}</Badge>
                ) : (
                  <Button
                    variant="primary"
                    onClick={() => {
                      save(
                        is64Bit
                          ? { managedMemoryMode: ramRec.memoryMode, managedHeapLimitMiB: ramRec.heapLimitMiB }
                          : { managedMemoryMode: ramRec.memoryMode },
                      );
                      notify(t('已应用建议内存配置'));
                    }}
                  >
                    {t('一键应用')}
                  </Button>
                )}
              </SettingRow>
            </>
          )}
          <SettingRow
            title={t('.NET 内存回收')}
            description={t('提高内存回收频率，减少游戏和模组的内存占用。回收更频繁时可能出现短暂停顿。')}
          >
            <Select
              label={t('.NET 内存回收')}
              value={currentMemoryMode}
              options={[
                ['default', t('跟随性能模式')],
                ['balanced', t('均衡')],
                ['aggressive', t('更省内存')],
              ]}
              onChange={(value) =>
                save({ managedMemoryMode: value as NativePreferences['managedMemoryMode'] })
              }
            />
          </SettingRow>
          <MemoryAllocationSetting />
          <SettingRow
            title={t('启动前校验')}
            description={t('检查实际资源、模组依赖和补丁目标版本。')}
          >
            <Badge tone="green">{t('始终启用')}</Badge>
          </SettingRow>
          {nativeState?.dotnetRuntimes && (
            <SettingRow title={t('.NET 运行时')} description={t('按实例保存，重启游戏后生效。')}>
              {preferences?.dotnetRuntime === '11' && nativeState.net11DownloadSupported && !nativeState.net11Installed && (
                <Button variant="ghost" disabled={nativeState.busy}
                  onClick={() => void nativeRequest('runtime.download11').catch((error: Error) => notify(t(error.message)))}>
                  {t(nativeState.busy && nativeState.operation === 'runtime.download11' ? '下载中' : '下载运行时')}
                </Button>
              )}
              {nativeState.dotnetRuntimes.length === 1 ? (
                <Badge tone="green">.NET {nativeState.dotnetRuntimes[0]}</Badge>
              ) : (
                <Select
                  label={t('.NET 运行时')}
                  value={preferences?.dotnetRuntime ?? '10'}
                  options={nativeState.dotnetRuntimes.map((version) => [version, '.NET ' + version])}
                  onChange={(dotnetRuntime) =>
                    save({ dotnetRuntime: dotnetRuntime as NativePreferences['dotnetRuntime'] })
                  }
                />
              )}
            </SettingRow>
          )}
          <SettingRow title={t('模组开发环境')} description={t('约 6.9 MiB，所有实例共用。在游戏内的「创意工坊 → 开发模组」创建或编译项目。用手机编辑器修改当前实例 ModSources 下的源码。')}>
            {nativeState?.modDevelopmentInstalled ? <Badge tone="green">{t('已安装')}</Badge> :
              <Button variant="ghost" disabled={!nativeState || nativeState.busy}
                onClick={() => void nativeRequest('modDevelopment.download').catch((error: Error) => notify(t(error.message)))}>
                {nativeState?.busy && nativeState.operation === 'modDevelopment.download'
                  ? `${t('正在下载')} ${Math.max(0, nativeState.progress)}%` : t('下载开发环境')}
              </Button>}
          </SettingRow>
          {childLimit !== 'unsupported' && (
            <SettingRow
              title={t('停止限制子进程')}
              description={[
                t('在系统开发者选项中打开「停止限制子进程」，并保持开发者选项开启，以减少子进程被系统结束的情况。'),
                t(
                  childLimit === 'unrestricted'
                    ? '已停止限制。'
                    : childLimit === 'restricted'
                      ? '系统仍在限制子进程。'
                      : '请在系统设置中确认开关状态。',
                ),
              ].join(' ')}
            >
              <Button
                variant="ghost"
                onClick={() =>
                  void nativeRequest<boolean>('system.developerOptions')
                    .then((direct) => {
                      if (!direct) notify(t('请在系统设置中搜索开发者选项。'));
                    })
                    .catch((error: Error) => notify(t(error.message)))
                }
              >
                {t('打开开发者选项')}
              </Button>
            </SettingRow>
          )}
          {nativeState?.discordPresenceAvailable && (
            <SettingRow
              title={t('Discord 游戏状态')}
              description={t('游玩时通过本机 Discord 应用显示正在游玩的模组状态。下次启动游戏时生效。')}
            >
              <Switch
                label={t('Discord 游戏状态')}
                checked={preferences?.discordPresence !== false}
                onChange={(discordPresence) => save({ discordPresence })}
              />
            </SettingRow>
          )}
          <SettingRow title={t('启动参数')} description={t('每行一个参数，在下一次启动生效。')}>
            <Button variant="ghost" onClick={() => showInfo('launch-args')}>
              {t('编辑参数')}
            </Button>
          </SettingRow>
        </div>
      </section>
    </>
  );
}

const defaultResolutionWidth = 1600;
const defaultResolutionHeight = 720;

export function NativeRenderingSettings() {
  const { browse } = useNativeFileBrowser();
  const { t } = useTranslation();
  const { nativeState, notify } = useGameActions();
  const rendererOptions = nativeState?.renderers?.length
    ? nativeState.renderers
    : [
        {
          identity: 'native',
          packageName: '',
          packageVersion: '',
          rendererId: 'native',
          displayName: '系统原生 OpenGL ES 3',
          description: '',
          backend: 'native',
        },
        {
          identity: 'vulkan',
          packageName: '',
          packageVersion: '',
          rendererId: 'vulkan',
          displayName: 'SDL GPU · Vulkan',
          description: 'SDL2-compat + SDL3 GPU',
          backend: 'vulkan',
        },
      ];
  const selectedRenderer = nativeState?.preferences.rendererPlugin ?? 'native';
  const rendererSelection = rendererOptions.some(
    (renderer) => renderer.identity === selectedRenderer,
  )
    ? selectedRenderer
    : 'native';
  const preferences = nativeState?.preferences;
  const savedCustomWidth =
    preferences?.customResolutionWidth &&
    preferences.customResolutionWidth >= 640 &&
    preferences.customResolutionWidth <= 3840
      ? preferences.customResolutionWidth
      : defaultResolutionWidth;
  const savedCustomHeight =
    preferences?.customResolutionHeight &&
    preferences.customResolutionHeight >= 480 &&
    preferences.customResolutionHeight <= 2160
      ? preferences.customResolutionHeight
      : defaultResolutionHeight;
  const [editingCustomResolution, setEditingCustomResolution] = useState(false);
  const [customWidthInput, setCustomWidthInput] = useState(String(savedCustomWidth));
  const [customHeightInput, setCustomHeightInput] = useState(String(savedCustomHeight));
  useEffect(() => {
    setCustomWidthInput(String(savedCustomWidth));
    setCustomHeightInput(String(savedCustomHeight));
  }, [savedCustomWidth, savedCustomHeight]);
  const parsedCustomWidth = Number.parseInt(customWidthInput.trim(), 10);
  const parsedCustomHeight = Number.parseInt(customHeightInput.trim(), 10);
  const customResolutionValid =
    Number.isInteger(parsedCustomWidth) &&
    Number.isInteger(parsedCustomHeight) &&
    parsedCustomWidth >= 640 &&
    parsedCustomWidth <= 3840 &&
    parsedCustomHeight >= 480 &&
    parsedCustomHeight <= 2160 &&
    parsedCustomWidth >= parsedCustomHeight;
  const customResolutionPresets: readonly [number, number][] = [
    [640, 480],
    [854, 480],
    [960, 540],
    [1280, 720],
    [1600, 900],
    [1920, 1080],
  ];
  const usesDefaultResolution =
    preferences?.customResolutionWidth === defaultResolutionWidth &&
    preferences.customResolutionHeight === defaultResolutionHeight;
  const resolutionValue = editingCustomResolution
    ? 'custom'
    : preferences?.customResolutionEnabled
      ? usesDefaultResolution ? '1600x720' : 'custom'
      : preferences?.fixed1080p
        ? 'fixed'
        : String(preferences?.renderResolutionPercent ?? 100);
  const save = (patch: Partial<NativePreferences>) =>
    void nativeRequest('settings.save', { preferences: patch }).catch((error: Error) => notify(t(error.message)));
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('游戏渲染')}</h2>
        <SettingRow title={t('渲染模式')}>
          <Select
            label={t('渲染器')}
            value={rendererSelection}
            options={rendererOptions.map((renderer) => [
              renderer.identity,
              !renderer.packageName
                ? t(renderer.displayName)
                : `${renderer.displayName} · ${renderer.packageName}${renderer.packageVersion ? ` ${renderer.packageVersion}` : ''}`,
            ])}
            onChange={(rendererPlugin) =>
              void nativeRequest('settings.save', { preferences: { rendererPlugin } }).catch(
                (error: Error) => notify(t(error.message)),
              )
            }
          />
        </SettingRow>
        {rendererSelection === 'native' && (
          <SettingRow title={t('GLES 离屏渲染优化（实验）')} description={t('允许 GPU 跳过读取即将重绘的临时画面。下次启动游戏时生效。')}>
            <Switch label={t('GLES 离屏渲染优化（实验）')} checked={nativeState?.preferences.glesDiscardTargets === true}
              onChange={(glesDiscardTargets) => void nativeRequest('settings.save', { preferences: { glesDiscardTargets } })
                .catch((error: Error) => notify(t(error.message)))} />
          </SettingRow>
        )}
        {(rendererSelection === 'native' || rendererSelection === 'vulkan') && (
          <SettingRow title={t('节省纹理内存（实验）')} description={t('支持 ASTC 的设备可压缩游戏和模组纹理。首次启动可能较慢，贴图细节可能略有变化。重启游戏后生效。')}>
            <Switch label={t('节省纹理内存（实验）')} checked={nativeState?.preferences.textureMemorySaving === true}
              onChange={(textureMemorySaving) => void nativeRequest('settings.save', { preferences: { textureMemorySaving } })
                .catch((error: Error) => notify(t(error.message)))} />
          </SettingRow>
        )}
        {(rendererSelection === 'vulkan' || rendererOptions.some(r => r.identity === rendererSelection && r.backend === 'dxvk')) && nativeState?.customVulkanSupported && (
          <SettingRow title={t('Vulkan 驱动')} description={t('选择 ZIP 根目录含 meta.json 的 AdrenoTools 驱动包。导入后在上方选择驱动，下次启动游戏时生效。')}>
            <Select label={t('Vulkan 驱动')} value={preferences?.vulkanDriver ?? 'system'}
              options={[[ 'system', t('系统驱动（默认）') ], [ 'turnip', t('Turnip（实验性，仅兼容 Adreno）') ],
                ...(nativeState.customVulkanDrivers ?? []).map(d => [d.id, d.name] as const)]}
              onChange={(vulkanDriver) => save({ vulkanDriver })} />
            <Button onClick={() => browse({ kind: 'vulkan-driver', choose: files => nativeRequest('import', { kind: 'vulkan-driver', files }),
              complete: () => notify(t('文件已导入并校验。')) })}>{t('导入驱动 ZIP')}</Button>
          </SettingRow>
        )}
        {preferences?.vulkanDriver === 'turnip' && (rendererSelection === 'vulkan' ||
          rendererOptions.some(r => r.identity === rendererSelection && r.backend === 'dxvk')) && (
          <SettingRow title={t('Turnip 系统内存渲染（实验）')}>
            <Switch label={t('Turnip 系统内存渲染（实验）')} checked={!!preferences.turnipSysmem}
              onChange={(turnipSysmem) => void nativeRequest('settings.save', { preferences: { turnipSysmem } })
                .catch((error: Error) => notify(t(error.message)))} />
          </SettingRow>
        )}
        <SettingRow title={t('仅诊断下次游戏启动')}>
          <Switch label={t('仅诊断下次游戏启动')} checked={nativeState?.renderDiagnosticsArmed === true}
            onChange={(enabled) => void nativeRequest('renderDiagnostics.arm', { enabled }).catch((error: Error) => notify(t(error.message)))} />
        </SettingRow>
        {nativeState?.hasRenderReport && (
          <SettingRow title={t('最近一次渲染诊断')}>
            <Button onClick={() => void nativeRequest('renderDiagnostics.share').catch((error: Error) => notify(t(error.message)))}>{t('导出报告')}</Button>
          </SettingRow>
        )}
        {rendererSelection === 'vulkan' && (
          <SettingRow title={t('Vulkan 性能日志')} description={t('每 120 帧记录上传量、跳过的空提交和等待耗时。下次启动游戏时生效。')}>
            <Switch label={t('Vulkan 性能日志')} checked={nativeState?.preferences.vulkanDiagnostics === true}
              onChange={(vulkanDiagnostics) => void nativeRequest('settings.save', { preferences: { vulkanDiagnostics } })
                .catch((error: Error) => notify(t(error.message)))} />
          </SettingRow>
        )}
        <SettingRow
          title={t('内部渲染分辨率')}
          description={t('降低分辨率可减轻绘制负担，画面会变软，视野也可能缩小。下次启动生效。')}
        >
          <Select
            label={t('内部渲染分辨率')}
            value={resolutionValue}
            options={[
              ['100', t('原始分辨率（关闭）')],
              ['fixed', '2400 × 1080'],
              ['1600x720', `${defaultResolutionWidth} × ${defaultResolutionHeight}`],
              ['75', '75%'],
              ['60', t('60%（受游戏最低分辨率限制）')],
              ['custom', t('自定义分辨率')],
            ]}
            onChange={(value) => {
              if (value === 'custom') {
                setCustomWidthInput(String(savedCustomWidth));
                setCustomHeightInput(String(savedCustomHeight));
                setEditingCustomResolution(true);
                return;
              }
              setEditingCustomResolution(false);
              if (value === '1600x720') {
                save({
                  customResolutionEnabled: true,
                  customResolutionWidth: defaultResolutionWidth,
                  customResolutionHeight: defaultResolutionHeight,
                });
                return;
              }
              save(
                value === 'fixed'
                  ? { fixed1080p: true, customResolutionEnabled: false }
                  : { fixed1080p: false, customResolutionEnabled: false, renderResolutionPercent: Number(value) },
              );
            }}
          />
        </SettingRow>
        {resolutionValue === 'custom' && (
          <SettingRow
            title={t('自定义分辨率')}
            description={t('宽度 640–3840，高度 480–2160（横屏，宽度 ≥ 高度）。下次启动生效。')}
          >
            <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                <input
                  type="number"
                  aria-label={t('宽度')}
                  min={640}
                  max={3840}
                  value={customWidthInput}
                  onChange={(event) => setCustomWidthInput(event.target.value)}
                  style={{ width: '88px' }}
                />
                <span>×</span>
                <input
                  type="number"
                  aria-label={t('高度')}
                  min={480}
                  max={2160}
                  value={customHeightInput}
                  onChange={(event) => setCustomHeightInput(event.target.value)}
                  style={{ width: '88px' }}
                />
                <Button
                  variant="primary"
                  disabled={!customResolutionValid}
                  onClick={() => {
                    if (!customResolutionValid) return;
                    setEditingCustomResolution(false);
                    save({
                      customResolutionEnabled: true,
                      customResolutionWidth: parsedCustomWidth,
                      customResolutionHeight: parsedCustomHeight,
                      fixed1080p: false,
                    });
                  }}
                >
                  {t('保存')}
                </Button>
              </div>
              <div style={{ display: 'flex', gap: '6px', flexWrap: 'wrap' }}>
                {customResolutionPresets.map(([pw, ph]) => (
                  <Button
                    key={`${pw}x${ph}`}
                    onClick={() => {
                      setCustomWidthInput(String(pw));
                      setCustomHeightInput(String(ph));
                    }}
                  >
                    {`${pw}×${ph}`}
                  </Button>
                ))}
              </div>
            </div>
          </SettingRow>
        )}
        <SettingRow title={t('游戏帧率上限')} description={t('按实例保存，重启游戏后生效。')}>
          <Select
            label={t('游戏帧率上限')}
            value={String(preferences?.gameFrameRateCap ?? 60)}
            options={[['60', '60 FPS'], ['120', '120 FPS'], ['0', t('无限制')]]}
            onChange={(value) => save({ gameFrameRateCap: Number(value) as NativePreferences['gameFrameRateCap'] })}
          />
        </SettingRow>
        <SettingRow title={t('解锁高刷新率')} description={t('请求屏幕支持的最高刷新率')}>
          <Switch
            label={t('解锁高刷新率')}
            checked={nativeState?.preferences.highRefreshRate !== false}
            onChange={(highRefreshRate) => void nativeRequest('settings.save', { preferences: { highRefreshRate } })
              .catch((error: Error) => notify(t(error.message)))}
          />
        </SettingRow>
      </div>
      {(rendererSelection === 'native' || rendererSelection === 'vulkan') && (
        <div className="panel settings-glass-group">
          <h2>{t('纹理缓存')}</h2>
          <SettingRow title={t('纹理备份存到磁盘（实验）')} description={t('将原版及模组纹理的无损备份写入临时缓存，减少常驻内存。读取原像素时会产生额外磁盘访问。')}>
            <Switch label={t('纹理备份存到磁盘（实验）')} checked={preferences?.textureOriginalsOnDisk !== false}
              onChange={(textureOriginalsOnDisk) => save({ textureOriginalsOnDisk })} />
          </SettingRow>
          <p className="settings-note">{t('按实例保存，重启游戏后生效。')}</p>
        </div>
      )}
    </section>
  );
}

type ControlsConfig = {
  SingleTapLeftClick?: boolean;
  AutoHideControlsForKeyboardMouse?: boolean;
  ShowModHotkeyWheel?: boolean;
  ShowMouseCursor?: boolean;
};

export function NativeControlToggles() {
  const { t } = useTranslation();
  const [config, setConfig] = useState<ControlsConfig>();
  const [savingKey, setSavingKey] = useState<string | null>(null);
  const [error, setError] = useState('');
  useEffect(() => {
    let active = true;
    void nativeRequest<ControlsConfig>('controls.read').then(
      (settings) => { if (active) setConfig(settings); },
      (failure: Error) => { if (active) setError(failure.message); },
    );
    return () => { active = false; };
  }, []);

  async function updateToggle(key: keyof ControlsConfig, value: boolean) {
    setSavingKey(key);
    setError('');
    try {
      const settings = await nativeRequest<ControlsConfig>('controls.save', {
        category: 'controls',
        settings: { [key]: value },
      });
      setConfig(settings);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Android 操作失败');
    } finally {
      setSavingKey(null);
    }
  }

  const ready = config !== undefined;
  return (
    <>
      <SettingRow
        title={t('单指点按映射为鼠标左键')}
        description={error ? t(error) : t('直接触控时，单指轻点会在触点位置单击左键。下次启动游戏时生效。')}
      >
        <Switch
          label={t('单指点按映射为鼠标左键')}
          checked={config?.SingleTapLeftClick === true}
          disabled={!ready || savingKey !== null}
          onChange={(value) => void updateToggle('SingleTapLeftClick', value)}
        />
      </SettingRow>
      <SettingRow
        title={t('键鼠自动隐藏触控')}
        description={t('使用实体键盘或鼠标时自动隐藏触控按键并切换为桌面快捷栏，轻触屏幕恢复触控。')}
      >
        <Switch
          label={t('键鼠自动隐藏触控')}
          checked={config?.AutoHideControlsForKeyboardMouse !== false}
          disabled={!ready || savingKey !== null}
          onChange={(value) => void updateToggle('AutoHideControlsForKeyboardMouse', value)}
        />
      </SettingRow>
      <SettingRow
        title={t('模组快捷键轮盘')}
        description={t('在游戏内提供 4 向模组快捷轮盘，自动填充怒气、肾上腺素、冲刺与和谐法杖等常用模组键位。')}
      >
        <Switch
          label={t('模组快捷键轮盘')}
          checked={config?.ShowModHotkeyWheel !== false}
          disabled={!ready || savingKey !== null}
          onChange={(value) => void updateToggle('ShowModHotkeyWheel', value)}
        />
      </SettingRow>
      <SettingRow
        title={t('虚拟鼠标')}
        description={t('将触控屏用作触控板：滑动按相对位移移动虚拟光标，轻点单击左键，双击并按住拖动，双指轻点单击右键，双指捏合缩放。下次启动游戏时生效。')}
      >
        <Switch
          label={t('虚拟鼠标')}
          checked={config?.ShowMouseCursor === true}
          disabled={!ready || savingKey !== null}
          onChange={(value) => void updateToggle('ShowMouseCursor', value)}
        />
      </SettingRow>
    </>
  );
}

export function NativeControlsSettings() {
  const { t } = useTranslation();
  const { nativeState } = useGameActions();
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('触控与输入')}</h2>
        <SettingRow
          title="MobileJoystick"
          description={t('随启动器加载的游戏补丁，提供双摇杆、触屏背包、菜单与地图。')}
        >
          <Badge tone="green">{t('内置触控系统')}</Badge>
        </SettingRow>
        <NativeControlToggles key={nativeState?.activeInstance} />
        <SettingRow title={t('文本输入')} description={t('游戏内使用 Android 系统键盘。')}>
          <Badge>{t('系统键盘')}</Badge>
        </SettingRow>
      </div>
    </section>
  );
}

export function NativeStorageSettings() {
  const { t } = useTranslation();
  const { nativeState, notify, showInfo, tasks } = useGameActions();
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('存储与下载')}</h2>
        <SettingRow title={t('游戏与用户数据')} description={t('资源、存档与模组分开保存。')}>
          <Button variant="ghost" onClick={() => showInfo('storage-paths')}>
            {t('查看目录')}
          </Button>
        </SettingRow>
        <SettingRow title={t('存档备份')} description={t('备份或恢复当前实例中的角色和世界。')}>
          <Button variant="ghost" onClick={() => showInfo('save-backups')}>
            {t('管理备份')}
          </Button>
        </SettingRow>
        <SettingRow title={t('仅在 Wi-Fi 下下载')} description={t('启用后阻止使用计费网络下载。')}>
          <Switch
            label={t('仅在 Wi-Fi 下下载')}
            checked={nativeState?.preferences.wifiOnly === true}
            onChange={(wifiOnly) =>
              void nativeRequest('settings.save', { preferences: { wifiOnly } }).catch(
                (error: Error) => notify(t(error.message)),
              )
            }
          />
        </SettingRow>
        <SettingRow title={t('下载任务')} description={t('查看进度，暂停或继续下载 tML 版本。')}>
          <Button variant="ghost" onClick={tasks}>
            {t('查看任务')}
          </Button>
        </SettingRow>
        <SettingRow title={t('缓存管理')} description={t('仅清理启动器下载临时文件。')}>
          <Button variant="ghost" onClick={() => showInfo('cache')}>
            {t('管理缓存')}
          </Button>
        </SettingRow>
      </div>
    </section>
  );
}
