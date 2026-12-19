import { TintPalette } from './tint-palette';
﻿import { useEffect, useRef, useState } from 'react';
import { LaunchEmblem } from './launch/emblem';
import type { ReactNode } from 'react';
import { LiquidSettings } from './liquid-settings';
import { ArtworkInputError, readAnimation, saveAnimation } from './launch/animation-store';
import {
  Badge,
  Button,
  ContextNote,
  Icon,
  SettingRow,
  Switch,
} from '../components/ui';
import { Select, Slider } from '../components/form-controls';
import { DemoControl } from '../components/demo-control';
import { useWorkspaceActions } from './home';
import type { Preferences, SettingsTab } from '../domain/types';
import type { PerformanceProfile } from '../native/models';
import { projectCommunity, projectUrl } from '../domain/project';
import { prepareBackground } from '../native/background';
import { nativeRequest } from '../native/bridge';
import { isLanguagePreference, useTranslation } from '../i18n';
import { tintGradient, tintInk } from '../domain/background-tint';
import { NativePatchesPage } from './native/pages';
import { LauncherNoticeContent } from './launcher-notice';
import { useLauncherUpdate } from './native/launcher-update';
import { PerformanceProfilePicker } from './performance-profile';
import {
  NativeRuntimeSettings,
  NativeRenderingSettings,
  NativeControlsSettings,
  NativeStorageSettings,
} from './native/settings';
import './settings-rework.css';

interface SettingsCategoryItem {
  value: SettingsTab;
  label: string;
  symbol: string;
  id: string;
  content: () => ReactNode;
}

const settingsCategories: SettingsCategoryItem[] = [
  {
    value: 'runtime',
    label: '性能与运行',
    symbol: 'chart',
    id: 'settings-tab-runtime',
    content: () => <Runtime />,
  },
  {
    value: 'rendering',
    label: '游戏渲染',
    symbol: 'wallpaper',
    id: 'settings-tab-rendering',
    content: () => <Rendering />,
  },
  {
    value: 'patches',
    label: '游戏补丁',
    symbol: 'patch',
    id: 'settings-tab-patches',
    content: () => <NativePatchesPage />,
  },
  {
    value: 'controls',
    label: '触控与输入',
    symbol: 'joystick',
    id: 'settings-tab-controls',
    content: () => <Controls />,
  },
  {
    value: 'appearance',
    label: '外观',
    symbol: 'sliders',
    id: 'settings-tab-appearance',
    content: () => <Appearance />,
  },
  {
    value: 'storage',
    label: '存储',
    symbol: 'folder',
    id: 'settings-tab-storage',
    content: () => <Storage />,
  },
  {
    value: 'about',
    label: '关于',
    symbol: 'info',
    id: 'settings-tab-about',
    content: () => <About />,
  },
];

interface SearchableSetting {
  tab: SettingsTab;
  title: string;
  description: string;
  keywords: string;
  nativeOnly?: boolean;
}

const searchableSettings: SearchableSetting[] = [
  { tab: 'runtime', title: '性能模式', description: '省电、均衡、高性能、极致性能（CPU 调度、ADPF 与温控）', keywords: 'performance profile cpu adpf thermal power saving balanced high max fps battery heat' },
  { tab: 'runtime', title: '设备与内存信息', description: '查看机型、内存与模组负载，并提供建议内存配置', keywords: 'device model specs ram memory mods recommended', nativeOnly: true },
  { tab: 'runtime', title: '.NET 内存回收', description: '调整 CoreCLR 垃圾回收频率，缓解低内存设备闪退', keywords: 'gc memory ram oom dotnet managed' },
  { tab: 'runtime', title: '.NET 堆内存上限', description: '自定义 CoreCLR 托管堆内存上限（仅 64 位）', keywords: 'heap limit ram allocator memory xmx dotnet coreclr', nativeOnly: true },
  { tab: 'runtime', title: '.NET 运行时', description: '按实例选择 .NET 10 / .NET 11 运行时', keywords: 'dotnet runtime 10 11', nativeOnly: true },
  { tab: 'runtime', title: '停止限制子进程', description: 'Android 开发者选项子进程限制检查', keywords: 'child process phantom developer options', nativeOnly: true },
  { tab: 'runtime', title: 'Discord 游戏状态', description: '游玩时在 Discord 显示当前生态、Boss 与联机状态', keywords: 'discord rpc rich presence', nativeOnly: true },
  { tab: 'runtime', title: '启动参数', description: '高级命令行启动参数', keywords: 'launch args arguments' },
  { tab: 'rendering', title: '渲染模式', description: 'OpenGL ES 3、SDL GPU Vulkan 或 MobileGlues 渲染插件', keywords: 'renderer vulkan opengl gles mobileglues plugin' },
  { tab: 'rendering', title: '节省纹理内存（实验）', description: 'ASTC 纹理压缩以减少显存和内存占用', keywords: 'astc texture compression memory', nativeOnly: true },
  { tab: 'rendering', title: '内部渲染分辨率', description: '独立调节渲染分辨率（原始、2400×1080、1600×720、75%、60%、自定义）', keywords: 'resolution 1600x720 720p 1080p scale custom' },
  { tab: 'rendering', title: '解锁高刷新率', description: '请求屏幕支持的最高刷新率', keywords: 'refresh rate 90hz 120hz 120fps', nativeOnly: true },
  { tab: 'rendering', title: '游戏帧率上限', description: '按实例保存，重启游戏后生效。', keywords: 'fps cap frame rate 60 120 unlimited', nativeOnly: true },
  { tab: 'rendering', title: '纹理备份存到磁盘（实验）', description: '将纹理备份写入磁盘缓存以节省常驻内存', keywords: 'texture originals disk cache', nativeOnly: true },
  { tab: 'patches', title: '游戏补丁', description: '内置适配随启动器更新。', keywords: 'patch perfconfig optimization suite', nativeOnly: true },
  { tab: 'controls', title: '单指点按映射为鼠标左键', description: '直接触控单指轻点映射为左键点击', keywords: 'tap click touch mouse', nativeOnly: true },
  { tab: 'controls', title: '键鼠自动隐藏触控', description: '使用实体键盘鼠标时自动隐藏触控并切换桌面快捷栏', keywords: 'kbm keyboard mouse auto hide hotbar', nativeOnly: true },
  { tab: 'controls', title: '模组快捷键轮盘', description: '4 向模组快捷轮盘（怒气、肾上腺素、冲刺等）', keywords: 'hotkey wheel calamity rage adrenaline dash', nativeOnly: true },
  { tab: 'controls', title: '虚拟鼠标', description: '滑动按相对位移移动虚拟光标（触控板模式）', keywords: 'virtual mouse cursor trackpad touchpad relative pointer', nativeOnly: true },
  { tab: 'appearance', title: '界面语言', description: '切换启动器显示语言', keywords: 'language locale i18n' },
  { tab: 'appearance', title: '主题模式与样式', description: '浅色/深色、泰拉风、玻璃风与液态玻璃效果', keywords: 'theme dark light tml liquid glass skin' },
  { tab: 'appearance', title: '启动器方向', description: '横屏或竖屏显示启动器', keywords: 'orientation landscape portrait' },
  { tab: 'appearance', title: '游戏加载背景', description: 'PNG / JPEG / GIF / WebP / MP4', keywords: 'loading background wallpaper' },
  { tab: 'appearance', title: '游戏加载动画', description: '自定义启动动画（GIF / WebP / MP4）', keywords: 'loading animation gif webp mp4' },
  { tab: 'appearance', title: '自定义背景', description: '纯色、自定义色调、图片或本地视频背景', keywords: 'wallpaper background tint video image' },
  { tab: 'storage', title: '游戏与用户数据', description: '查看目录、存档备份、仅 Wi-Fi 下载与缓存清理', keywords: 'storage folder backup wifi cache downloads' },
  { tab: 'about', title: '关于启动器', description: '版本检查更新、诊断日志、社区链接与开源许可', keywords: 'about version update logs license qq discord github' },
];

export function SettingsPage() {
  const { t } = useTranslation();
  const { state, update, nativeMode, nativeState } = useWorkspaceActions();
  const [query, setQuery] = useState('');
  const items = settingsCategories.filter((item) => nativeMode || item.value !== 'patches');
  const activeTab = items.some((item) => item.value === state.settingsTab)
    ? state.settingsTab
    : items[0].value;
  const activeItem = items.find((item) => item.value === activeTab) ?? items[0];
  const patchCount = nativeState?.patches?.length ?? 0;
  const normalizedQuery = query.trim().toLowerCase();
  const searchHits = normalizedQuery
    ? searchableSettings.filter((entry) => {
        if (entry.nativeOnly && !nativeMode) return false;
        const haystack = [
          entry.title,
          entry.description,
          t(entry.title),
          t(entry.description),
          entry.keywords,
        ]
          .join(' ')
          .toLowerCase();
        return haystack.includes(normalizedQuery);
      })
    : [];

  return (
    <div className="settings-workspace">
      <aside className="settings-rail" aria-label={t('设置分类')}>
        <label className="settings-search-box">
          <Icon name="search" />
          <input
            type="search"
            value={query}
            placeholder={t('搜索…')}
            aria-label={t('搜索设置…')}
            onChange={(event) => setQuery(event.currentTarget.value)}
          />
          {query && (
            <button
              type="button"
              className="settings-search-clear"
              aria-label={t('清空搜索')}
              onClick={() => setQuery('')}
            >
              <Icon name="close" />
            </button>
          )}
        </label>
        <nav className="settings-rail-list" aria-label={t('设置分类')}>
          {items.map((item) => {
            const active = !normalizedQuery && activeTab === item.value;
            return (
              <button
                key={item.value}
                type="button"
                id={item.id}
                className={`settings-rail-item${active ? ' active' : ''}`}
                aria-current={active ? 'page' : undefined}
                onClick={() => {
                  setQuery('');
                  update((current) => ({ ...current, settingsTab: item.value }));
                }}
              >
                <Icon name={item.symbol} />
                <span>{t(item.label)}</span>
                {item.value === 'patches' && patchCount > 0 && (
                  <span className="settings-rail-count">{patchCount}</span>
                )}
              </button>
            );
          })}
        </nav>
      </aside>
      <div className="settings-pane">
        {normalizedQuery ? (
          <section className="settings-section">
            <div className="panel settings-glass-group">
              <h2>{t('搜索结果')}</h2>
              {searchHits.length ? (
                searchHits.map((hit) => {
                  const category = items.find((item) => item.value === hit.tab);
                  return (
                    <button
                      key={`${hit.tab}-${hit.title}`}
                      type="button"
                      className="setting-row settings-search-hit"
                      onClick={() => {
                        setQuery('');
                        update((current) => ({ ...current, settingsTab: hit.tab }));
                      }}
                    >
                      <div>
                        <strong>{t(hit.title)}</strong>
                        <p>{t(hit.description)}</p>
                      </div>
                      {category && <Badge>{t(category.label)}</Badge>}
                    </button>
                  );
                })
              ) : (
                <p className="settings-note">{t('未找到匹配的设置项。')}</p>
              )}
            </div>
          </section>
        ) : (
          activeItem.content()
        )}
      </div>
    </div>
  );
}
function LoadingAnimationSetting({ motion, theme, background = false }: {
  motion: boolean; theme: Preferences['themeStyle']; background?: boolean;
}) {
  const slot = background ? 'background' : 'selected';
  const { t } = useTranslation();
  const { notify } = useWorkspaceActions();
  const picker = useRef<HTMLInputElement>(null);
  const [name, setName] = useState('');
  const [busy, setBusy] = useState(true);
  useEffect(() => {
    let active = true;
    void readAnimation(slot).then((data) => {
      if (active) setName(data?.name ?? '');
    }).catch(() => {}).finally(() => { if (active) setBusy(false); });
    return () => { active = false; };
  }, [slot]);
  const change = async (file?: File) => {
    setBusy(true);
    try {
      await saveAnimation(file, slot);
      setName(file?.name ?? '');
    } catch (error) {
      const fallback = file
        ? (background ? '加载背景保存失败' : '加载动画保存失败')
        : (background ? '无法恢复主题背景' : '无法恢复默认动画');
      notify(t(error instanceof ArtworkInputError ? error.message : fallback));
    } finally {
      setBusy(false);
    }
  };
  return <SettingRow title={t(background ? '游戏加载背景' : '游戏加载动画')} description={name || (background ? 'PNG / JPEG / GIF / WebP / MP4' : t('自定义启动动画（GIF / WebP / MP4）'))}>
    <div className="loading-animation-settings">
      <LaunchEmblem custom background={background} theme={theme} animate={motion} />
      <input ref={picker} type="file" hidden accept={background ? 'image/jpeg,image/png,image/gif,image/webp,video/mp4' : 'image/gif,image/webp,video/mp4'} onChange={(event) => {
        const file = event.currentTarget.files?.[0];
        event.currentTarget.value = '';
        if (file) void change(file);
      }} />
      <Button disabled={busy} onClick={() => picker.current?.click()}>{t(background ? '选择背景文件' : '选择动图')}</Button>
      {name && <Button disabled={busy} variant="ghost" onClick={() => void change()}>{t(background ? '恢复主题背景' : '恢复默认动画')}</Button>}
    </div>
  </SettingRow>;
}

function Appearance() {
  const { t } = useTranslation();
  const {
    state,
    setPreferences,
    customize,
    activity,
    notify,
    nativeMode,
    openDialog,
    closeDialog,
  } = useWorkspaceActions();
  const prefs = state.preferences;
  const file = useRef<HTMLInputElement>(null);
  const [videoBusy, setVideoBusy] = useState(false);
  const changeVideo = async (remove = false) => {
    setVideoBusy(true);
    try {
      if (remove) {
        await nativeRequest('wallpaper.removeVideo');
        setPreferences({ background: 'none' });
      } else if (await nativeRequest<boolean>('wallpaper.pickVideo')) {
        setPreferences({ background: 'video' });
        window.dispatchEvent(new Event('launcher:wallpaper-changed'));
      }
    } catch (error) {
      notify(error instanceof Error && error.message ? error.message : t('视频操作失败，请重新选择本地视频。'));
    } finally { setVideoBusy(false); }
  };
  const selectImage = () => file.current?.click();
  const openTint = () =>
    openDialog({
      title: t('自定义色调'),
      description: t('调整红、绿、蓝通道，确认后应用到启动器背景。'),
      body: (
        <TintPalette
          value={prefs.backgroundTint}
          onCancel={closeDialog}
          onApply={(tint) => {
            setPreferences({ background: 'diy', backgroundTint: tint });
            closeDialog();
          }}
        />
      ),
    });
  return (
    <>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('界面外观')}</h2>
          <SettingRow title={t('界面语言')} description={t('选择启动器的显示语言。')}>
            <Select
              label={t('界面语言')}
              action="frontend-language"
              options={[
                ['system', t('跟随系统')],
                ['zh-CN', '简体中文'],
                ['en', 'English'],
                ['ru', 'Русский'],
                ['es', 'Español'],
                ['pt', 'Português'],
              ]}
              value={prefs.language}
              onChange={(language) => {
                if (isLanguagePreference(language)) setPreferences({ language });
              }}
            />
          </SettingRow>
          <SettingRow title={t('主题模式')} description={t('选择浅色、深色或跟随系统。')}>
            <div className="theme-options">
              {(
                [
                  ['light', '浅色', 'sun'],
                  ['dark', '深色', 'moon'],
                  ['system', '跟随系统', 'settings'],
                ] as const
              ).map(([theme, label, symbol]) => (
                <Button
                  key={theme}
                  className={`theme-choice ${prefs.theme === theme ? 'active' : ''}`}
                  aria-pressed={prefs.theme === theme}
                  data-theme-choice={theme}
                  onClick={() => setPreferences({ theme })}
                >
                  <Icon name={symbol} />
                  {t(label)}
                </Button>
              ))}
            </div>
          </SettingRow>
          <div className="appearance-pair">
          <SettingRow title={t('主题样式')} description={t('选择启动器使用的主题视觉样式。')}>
            <div className="theme-style-controls">
              {prefs.themeStyle === 'liquid' && <LiquidSettings />}
              <Select
                label={t('主题样式')}
                action="frontend-style"
                options={[
                  ['liquid', t('液态玻璃')],
                  ['tml', t('泰拉风')],
                  ['default', t('玻璃风')],
                ]}
                value={prefs.themeStyle}
                onChange={(themeStyle) => {
                  if (themeStyle === 'default' || themeStyle === 'tml' || themeStyle === 'liquid')
                    setPreferences({ themeStyle });
                }}
              />
            </div>
          </SettingRow>
          <SettingRow title={t('启动器方向')} description={t('默认横屏，切换后保留当前页面。')}>
            <Select
              label={t('启动器方向')}
              options={[
                ['landscape', t('横屏')],
                ['portrait', t('竖屏')],
              ]}
              value={prefs.orientation}
              onChange={(orientation) => {
                if (orientation === 'landscape' || orientation === 'portrait')
                  setPreferences({ orientation });
              }}
            />
          </SettingRow>
          </div>
          <SettingRow title={t('界面动效')} description={t('减少动态效果，保留操作反馈。')}>
            <Switch
              label={t('启用界面动效')}
              action="motion"
              checked={prefs.motion}
              onChange={(motion) => setPreferences({ motion })}
            />
          </SettingRow>
          <LoadingAnimationSetting motion={prefs.motion} theme={prefs.themeStyle} />
          <LoadingAnimationSetting background motion={prefs.motion} theme={prefs.themeStyle} />
        </div>
      </section>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('自定义背景')}</h2>
          <SettingRow title={t('背景样式')} description={t(nativeMode ? '纯色、自定义色调、本地图片或视频。' : '纯色、自定义色调或本地图片。')}>
            {prefs.background === 'video' ? (
              <Button variant="ghost" disabled={videoBusy} onClick={() => void changeVideo(true)}>{t('移除视频')}</Button>
            ) : prefs.background === 'custom' ? (
              <Button
                variant="ghost"
                data-action="remove-background"
                onClick={() => setPreferences({ background: 'none', customImage: undefined })}
              >
                {t('移除图片')}
              </Button>
            ) : (
              <Badge>{t('可选设置')}</Badge>
            )}
          </SettingRow>
          <div className="background-options">
            {(
              [
                ['none', '纯色'],
                ['diy', '自定色'],
              ] as const
            ).map(([background, label]) => (
              <Button
                key={background}
                className={`background-option ${background === 'diy' ? 'diy-bg' : ''} ${prefs.background === background ? 'active' : ''}`}
                data-background={background}
                style={
                  background === 'diy'
                    ? {
                        background: tintGradient(prefs.backgroundTint),
                        color: tintInk(prefs.backgroundTint),
                      }
                    : undefined
                }
                onClick={() => (background === 'diy' ? openTint() : setPreferences({ background }))}
              >
                {t(label)}
                {prefs.background === background && (
                  <span className="chosen-dot">
                    <Icon name="check" />
                  </span>
                )}
              </Button>
            ))}
            <Button
              className={`background-option ${prefs.background === 'custom' ? 'active' : ''}`}
              data-action="upload-background"
              onClick={selectImage}
              style={
                prefs.background === 'custom' && prefs.customImage
                  ? {
                      backgroundImage: `linear-gradient(#0000 45%, #000000a6), url(${prefs.customImage})`,
                      backgroundSize: 'cover',
                      backgroundPosition: 'center',
                      color: '#fff',
                    }
                  : undefined
              }
            >
              {!(prefs.background === 'custom' && prefs.customImage) && (
                <Icon name="plus" className="background-add" />
              )}
              {t('图片背景')}
            </Button>
            {nativeMode && <Button className={`background-option ${prefs.background === 'video' ? 'active' : ''}`}
              data-action="video-background" disabled={videoBusy} aria-pressed={prefs.background === 'video'}
              onClick={() => void changeVideo()}>
              <Icon name="plus" className="background-add" />
              {t(videoBusy ? '正在处理视频…' : '视频背景')}
            </Button>}
          </div>
          <p className="setting-caption">
            {t('可选像素场景、游戏截图或本地图片。背景仅用于启动器界面。')}
          </p>
        </div>
      </section>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('工作空间')}</h2>
          <SettingRow
            title={t('首页快捷入口')}
            description={t('固定四项常用操作，按你的习惯选择。')}
          >
            <Button
              variant="ghost"
              symbol="sliders"
              data-action="extra-shortcuts"
              onClick={customize}
            >
              {t('自定义')}
            </Button>
          </SettingRow>
          <SettingRow title={t('操作记录')} description={t('查看本次预览的配置、任务与管理操作。')}>
            <Button variant="ghost" symbol="file" data-action="extra-activity" onClick={activity}>
              {t('查看记录')}
            </Button>
          </SettingRow>
        </div>
        <p className="setting-caption">
          {t('主题、屏幕方向、动效和快捷入口偏好保存在此浏览器；操作记录仅保留在本次会话。')}
        </p>
      </section>
      <input
          type="file"
          id="background-file"
          ref={file}
          accept="image/*"
          hidden
          onChange={(event) => {
            const image = event.target.files?.[0];
            event.target.value = '';
            if (!image) return;
            if (!image.type.startsWith('image/')) return notify(t('请选择图片文件。'));
            if (image.size > 10 * 1024 * 1024) return notify(t('请选择 10 MB 以内的图片。'));
            const reader = new FileReader();
            reader.onerror = () => notify(t('无法读取图片，请重新选择。'));
            reader.onload = () => {
              if (typeof reader.result === 'string') {
                if (nativeMode) {
                  void prepareBackground(reader.result)
                    .then((customImage) => {
                      setPreferences({ background: 'custom', customImage });
                      notify(t('背景已保存。'));
                    })
                    .catch((error: Error) => notify(t(error.message)));
                } else {
                  setPreferences({ background: 'custom', customImage: reader.result });
                  notify(t('背景已用于本次原型预览。'));
                }
              }
            };
            reader.readAsDataURL(image);
          }}
        />
    </>
  );
}
function LocalSwitch({
  title,
  description,
  label,
  action,
}: {
  title: string;
  description: string;
  label: string;
  action: string;
}) {
  const { t } = useTranslation();
  const [checked, setChecked] = useState(true);
  const { notify } = useWorkspaceActions();
  return (
    <SettingRow title={title} description={description}>
      <Switch
        checked={checked}
        label={label}
        action={action}
        onChange={(value) => {
          setChecked(value);
          notify(t('已更新原型中的设置状态。'));
        }}
      />
    </SettingRow>
  );
}
function Runtime() {
  const { t } = useTranslation();
  const { showInfo, nativeMode, notify } = useWorkspaceActions();
  const [demoProfile, setDemoProfile] = useState<PerformanceProfile>('balanced');
  if (nativeMode) return <NativeRuntimeSettings />;
  return (
    <>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('性能模式')}</h2>
          <PerformanceProfilePicker
            value={demoProfile}
            onChange={(next) => {
              setDemoProfile(next);
              notify(t('已更新原型中的设置状态。'));
            }}
          />
        </div>
      </section>
      <section className="settings-section">
        <div className="panel settings-glass-group">
          <h2>{t('游戏与运行')}</h2>
          <LocalSwitch
            title={t('启动前校验')}
            description={t('检查游戏资源、运行时与启动器补丁。')}
            label={t('启动前校验')}
            action="setting-validation"
          />
          <SettingRow title={t('启动参数')} description={t('高级选项，启动时应用。')}>
            <Button variant="ghost" symbol="chevron" onClick={() => showInfo('launch-args')}>
              {t('编辑参数')}
            </Button>
          </SettingRow>
        </div>
        <ContextNote>{t('设置项在正式接入运行时后生效；不提供无效的内存上限滑块。')}</ContextNote>
      </section>
    </>
  );
}
function Rendering() {
  const { t } = useTranslation();
  const { nativeMode } = useWorkspaceActions();
  if (nativeMode) return <NativeRenderingSettings />;
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('游戏渲染')}</h2>
        <SettingRow title={t('渲染模式')} description={t('只展示当前设备可用的渲染选项。')}>
          <Select
            label={t('渲染模式')}
            defaultValue="auto"
            options={[
              ['auto', t('自动选择')],
              ['gles', 'OpenGL ES'],
            ]}
          />
        </SettingRow>
      </div>
    </section>
  );
}
function Controls() {
  const { t } = useTranslation();
  const { showInfo, nativeMode } = useWorkspaceActions();
  const [opacity, setOpacity] = useState(80);
  if (nativeMode) return <NativeControlsSettings />;
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('触控与输入')}</h2>
        <LocalSwitch
          title={t('屏幕虚拟按键')}
          description={t('显示游戏内的虚拟控制布局。')}
          label={t('显示屏幕虚拟按键')}
          action="setting-touch"
        />
        <SettingRow title={t('按键布局')} description={t('布局编辑与预设单独管理。')}>
          <Button variant="ghost" symbol="chevron" onClick={() => showInfo('controls-layout')}>
            {t('编辑布局')}
          </Button>
        </SettingRow>
        <SettingRow title={t('按键不透明度')} description={t('在游戏内使用。')}>
          <Slider
            label={t('按键不透明度')}
            min={20}
            max={100}
            value={opacity}
            onChange={setOpacity}
          />
        </SettingRow>
        <SettingRow title={t('文本输入')} description={t('使用系统键盘进行游戏内文本输入。')}>
          <Badge>{t('系统键盘')}</Badge>
        </SettingRow>
      </div>
    </section>
  );
}
function Storage() {
  const { t } = useTranslation();
  const { showInfo, tasks, nativeMode } = useWorkspaceActions();
  if (nativeMode) return <NativeStorageSettings />;
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('存储与下载')}</h2>
        <SettingRow title={t('游戏与用户数据')} description={t('资源、存档与模组分开保存。')}>
          <Button variant="ghost" symbol="folder" onClick={() => showInfo('storage-paths')}>
            {t('查看目录')}
          </Button>
        </SettingRow>
        <LocalSwitch
          title={t('仅在 Wi-Fi 下下载')}
          description={t('移动网络下载时再次确认。')}
          label={t('仅在 Wi-Fi 下下载')}
          action="setting-wifi"
        />
        <SettingRow title={t('下载任务')} description={t('查看进度、暂停、重试与安装校验。')}>
          <Button variant="ghost" symbol="chevron" data-action="tasks" onClick={tasks}>
            {t('查看任务')}
          </Button>
        </SettingRow>
        <SettingRow title={t('缓存管理')} description={t('只清理临时下载和可重建缓存。')}>
          <Button variant="ghost" symbol="chevron" onClick={() => showInfo('cache')}>
            {t('管理缓存')}
          </Button>
        </SettingRow>
      </div>
    </section>
  );
}
function AboutLink({ href, label }: { href: string; label: string }) {
  const { t } = useTranslation();
  return href ? (
    <a className="about-link" href={href}>
      {label}
    </a>
  ) : (
    <span className="muted">{t('链接待公布')}</span>
  );
}

function About() {
  const { t } = useTranslation();
  const updates = useLauncherUpdate();
  const { showInfo, nativeMode, nativeState } = useWorkspaceActions();
  return (
    <section className="settings-section">
      <div className="panel settings-glass-group">
        <h2>{t('关于启动器')}</h2>
        <div className="resource-row">
          <span className="resource-icon">
            <img src="/pocket-launcher.png" alt="" />
          </span>
          <div className="resource-copy">
            <h3>tML Pocket Launcher</h3>
            <p>{t('在 Android 上玩 tModLoader。导入自己的 Terraria 资源，为不同玩法建立实例，各自保存角色、世界、模组和触控布局。')}</p>
            <Badge>
              {nativeMode ? `Android · ${nativeState?.appVersion || ''}` : t('界面框架设计稿')}
            </Badge>
          </div>
        </div>
        <SettingRow title={t('项目作者')} description={t('FireworkSky 开发和维护这款启动器，将桌面版 tModLoader 适配到 Android。')}>
          <AboutLink href="https://github.com/FireworkSky" label="FireworkSky" />
        </SettingRow>
        <SettingRow title={t('项目地址')} description={t('源代码、构建步骤和改动记录都在 GitHub 仓库中。')}>
          <AboutLink href={projectUrl} label="GitHub" />
        </SettingRow>
        <SettingRow title={t('贡献者与致谢')} description={t('Aalt-hy 参与了工作区标签、页面过渡和玻璃面板的设计。游戏内触控基于 yu 的 MobileJoystick，部分 Android 适配来自 RotatingartLauncher。')}>
          <AboutLink href={projectUrl + '/graphs/contributors'} label={t('查看贡献记录')} />
        </SettingRow>
        <SettingRow title={t('第一次使用')} description={t('从选择 Steam、GOG 或手机版资源开始，跟着指南完成首次启动，再添加想玩的模组。')}>
          <AboutLink href={projectUrl + '/blob/HEAD/docs/getting-started.md'} label={t('阅读入门指南')} />
        </SettingRow>
        <SettingRow title={t('版本与更新')} description={t('在发布页查看各版本的更新说明和可下载的 APK。')}>
          {nativeMode ? (
            <Button disabled={updates.checking || !nativeState?.appVersion} onClick={updates.check}>
              {t(updates.checking ? '正在检查' : '检查更新')}
            </Button>
          ) : <AboutLink href={projectUrl + '/releases'} label={t('查看发布版本')} />}
        </SettingRow>
      </div>
      <div className="panel settings-glass-group">
        <h2>{t('社区交流')}</h2>
        <SettingRow title={t('QQ 群')} description={t('在「tML Pocket Launcher 一群」聊模组搭配、分享触控布局，或请群友一起排查安装问题。')}>
          <AboutLink href={projectCommunity.qqInvite} label={t('加入 QQ 群')} />
        </SettingRow>
        <SettingRow title="Discord" description={t('来和其他玩家交流游玩体验。分享设备型号、模组版本和截图，方便大家比较同一模组在不同手机上的表现。')}>
          <AboutLink href={projectCommunity.discordInvite} label={t('加入 Discord')} />
        </SettingRow>
        <SettingRow title={t('报告问题或提出建议')} description={t('遇到能重复出现的问题，可以在 GitHub Issues 留下操作步骤和诊断日志，并在同一条记录里跟进进展。')}>
          <AboutLink href={projectUrl + '/issues'} label={t('查看 GitHub Issues')} />
        </SettingRow>
      </div>
      <div className="panel settings-glass-group">
        <h2>{t('支持我们')}</h2>
        <SettingRow title={t('赞助地址')} description={t('可以通过爱发电或 Patreon 自愿赞助项目。')}>
          <div className="about-sponsor-links">
            <AboutLink href={projectCommunity.sponsorshipUrl} label={t('前往爱发电')} />
            <AboutLink href={projectCommunity.patreonUrl} label={t('前往 Patreon')} />
          </div>
        </SettingRow>
        <SettingRow title={t('参与项目')} description={t('发现文档漏了一步，或已经修好了一个问题？可以提交文档修改、代码补丁和设备测试结果。')}>
          <AboutLink href={projectUrl + '/blob/HEAD/CONTRIBUTING.md'} label={t('阅读贡献指南')} />
        </SettingRow>
        <SettingRow title={t('支持者名单')} description={t('感谢支持开发的玩家。这里展示愿意公开署名的支持者昵称。')}>
          {projectCommunity.supporters.length ? (
            <ul className="about-supporters">
              {projectCommunity.supporters.map((name, index) => (
                <li key={index}>{name}</li>
              ))}
            </ul>
          ) : (
            <span className="muted">{t('暂无公开名单')}</span>
          )}
        </SettingRow>
      </div>
      <div className="panel settings-glass-group">
        <h2>{t('日志与许可')}</h2>
        <SettingRow title={t('诊断日志')} description={t('查看并分享最近的游戏运行日志。')}>
          <Button variant="ghost" symbol="chevron" onClick={() => showInfo('logs')}>
            {t('查看日志')}
          </Button>
        </SettingRow>
        <SettingRow title={t('开源与许可')} description={t('依赖、项目来源及授权信息。')}>
          <Button variant="ghost" symbol="chevron" onClick={() => showInfo('licenses')}>
            {t('查看说明')}
          </Button>
        </SettingRow>
        <details className="launcher-notice-settings">
          <summary>{t('法律声明、注意事项与问题反馈')}</summary>
          <LauncherNoticeContent />
        </details>
        <div className="about-preview">
          <DemoControl />
        </div>
      </div>
    </section>
  );
}
