import { useLayoutEffect, useRef, useState } from 'react';
import { Icon } from '../../components/ui';
import { useTranslation } from '../../i18n';
import type { ControlArtworkMap } from './control-artwork';
import { RadialPreview, type ControlData } from './controls-properties';
import { ButtonSurface } from './game-button';
type Viewport = { width: number; height: number };
type Position = { CenterX: number; CenterY: number; Scale: number };
type Control = {
  Id: string;
  Kind: number | string;
  JoystickRole?: number | string;
  Action?: number | string;
  TextureName?: string;
  CustomTexture?: string;
  Appearance?: { Data: ControlData };
  Name?: string;
  X: number;
  Y: number;
  Size: number;
  Multitouch?: boolean;
  ShowInInventory?: boolean;
  KeyboardKey?: string;
  ModKeybind?: string;
  HideModKeybindLabel?: boolean;
  RadialActions?: (number | string)[];
  RadialKeyboardKeys?: string[];
  RadialModKeybinds?: string[];
  Launcher?: { Data: ControlData } | null;
};
type Preset = { Name: string; Controls: Control[]; UseMobileLayoutPositions?: boolean };
export type Profile = {
  ControlLayout?: number | string;
  ActiveCustomPresetIndex?: number;
  CustomPresets?: (Preset | null)[];
  ControlScale?: number;
  Opacity?: number;
  JoystickDeadzone?: number;
  JoystickUpJumps?: boolean;
  EnablePinchZoom?: boolean;
  ShowTopButtons?: boolean;
  LeftStickOffsetX?: number;
  LeftStickOffsetY?: number;
  RightStickOffsetX?: number;
  RightStickOffsetY?: number;
  UIFontScale?: number;
  EdgePadding?: number;
  HotbarOrientation?: number | string;
  InterfaceLayout?: { FormatVersion: number; Style?: string; Regions: Record<string, Position>; InventoryTextures?: Record<string, string>; InventoryElements?: Record<string, Position>; InventoryElementTextures?: Record<string, string> };
  EnableTouchInput?: boolean;
  HideGameControls?: boolean;
  UseMobileInventory?: boolean;
};
const defaultControlMode = 1;
const defaultControlScale = 1.8;
const gameControlScale = (profile: Profile, { width, height }: Viewport) =>
  (profile.ControlScale ?? defaultControlScale) * Math.min(width / 1920, height / 1080);

function hotbarGeometry(profile: Profile, viewport: Viewport) {
  const scale = gameControlScale(profile, viewport);
  const inset = Math.max(4, Math.trunc((profile.EdgePadding ?? 18) * scale * 0.5));
  const top = Math.max(4, Math.trunc(6 * scale));
  const side = Math.max(16, Math.trunc(38 * scale));
  const slot = Math.max(16, Math.trunc(50 * scale));
  const gap = Math.max(2, Math.trunc(3 * scale));
  const horizontal = profile.HotbarOrientation === 1 || profile.HotbarOrientation === 'Horizontal';
  const settingsY = top + (slot + gap) * (horizontal ? 1 : 4);
  return {
    inset,
    left: Math.max(inset, Math.trunc(viewport.width * 0.047)),
    top,
    side,
    slot,
    gap,
    horizontal,
    settingsY,
    width: side + (horizontal ? 10 : 2) * (slot + gap),
    height: horizontal ? settingsY - top + side : 5 * slot + 4 * gap,
  };
}

const ACTIONS = [
  'Jump',
  'Grapple',
  'Heal',
  'Mana',
  'Buff',
  'Mount',
  'SmartInteract',
  'SmartCursor',
  'AimModeToggle',
  'TargetLockToggle',
  'Interact',
  'UseItem',
  'Inventory',
  'Map',
  'MapStyle',
  'Settings',
  'Chat',
  'ZoomIn',
  'ZoomOut',
  'QuickPotions',
  'Zoom',
  'RadialMenu',
  'Unbound',
  'SwapUseInteract',
  'CycleUseProfile',
  'QuickMount',
  'AutoSelect',
  'Loadout1',
  'Loadout2',
  'Loadout3',
  'SwitchLoadout',
  'ModKeybind',
  'LauncherControl',
  'KeyboardKey',
  'ToggleGameControls',
  'MapAlphaCycle',
  'TogglePointerMode',
  'PerformanceDisplay',
  'ShowKeyboard',
  'PreviousHotbarSlot',
  'NextHotbarSlot',
  'MouseMiddle',
  'MouseLeftAndRight',
  'MapAlphaDown',
  'MapAlphaUp',
  'Dash',
  'KeyboardPanel',
  'MousePanel',
];
const ACTION_LABELS = [
  '跳跃',
  '钩爪',
  '治疗',
  '魔力',
  '增益',
  '坐骑',
  '智能互动',
  '智能光标',
  '瞄准模式',
  '锁定',
  '互动',
  '使用物品',
  '背包',
  '地图',
  '地图样式',
  '设置',
  '聊天',
  '放大',
  '缩小',
  '药水',
  '缩放',
  '轮盘',
  '无绑定',
  '使用／互动',
  '切换使用模式',
  '快速坐骑',
  '自动选择',
  '装备配置 1',
  '装备配置 2',
  '装备配置 3',
  '切换装备配置',
  '模组按键',
  '扩展控件',
  '键盘按键',
  '隐藏／显示游戏控制',
  '循环地图透明度',
  '切换触屏和鼠标',
  '性能显示',
  '弹出输入法',
  '鼠标滚轮向上',
  '鼠标滚轮向下',
  '鼠标中键',
  '鼠标左右键同按',
  '降低地图透明度',
  '提高地图透明度',
  '冲刺',
  '键盘面板',
  '鼠标面板',
];
const clamp = (value: number, lower = 0, upper = 1) => Math.min(upper, Math.max(lower, value));
const enumIndex = (value: number | string | undefined, names: readonly string[]) => {
  const index = typeof value === 'number' ? value : names.indexOf(value ?? '');
  return index >= 0 && index < names.length ? index : 0;
};
const isStick = (control: Control) => control.Kind === 0 || control.Kind === 'Joystick';
function modButtonKey(control: Control): string | undefined {
  if (control.Kind !== 1 && control.Kind !== 'Button') return undefined;
  const code = String(control.Launcher?.Data?.keycode ?? '');
  if (code.startsWith('TRIGGER_') && code.includes('/')) return code.slice(8);
  return control.Action === 31 || control.Action === 'ModKeybind' ? control.ModKeybind ?? '' : undefined;
}
function modButtonLabel(control: Control, t: ReturnType<typeof useTranslation>['t']) {
  const key = modButtonKey(control);
  if (key === undefined) return undefined;
  return control.Name?.trim() || key.split('/').slice(1).join('/') || key || t('模组按键');
}
const controlLabel = (control: Control, t: ReturnType<typeof useTranslation>['t']) =>
  modButtonLabel(control, t) || control.Launcher?.Data?.name || control.Name ||
  t(
    isStick(control)
      ? ['移动', '瞄准', '钩爪摇杆', '未绑定摇杆'][
          enumIndex(control.JoystickRole, ['Move', 'Aim', 'Grapple', 'Unbound'])
        ]
      : control.Kind === 2 || control.Kind === 'RadialMenu'
        ? '轮盘'
        : control.Kind === 4 || control.Kind === 'Touchpad' ? '触控板' : ACTION_LABELS[enumIndex(control.Action, ACTIONS)],
  );

const actionGlyphs = [
  '↑',
  '⌁',
  '+',
  '✦',
  '✚',
  '◈',
  '↗',
  '⌖',
  '⊕',
  '◎',
  '↗',
  '◆',
  '▤',
  '▱',
  '⌖',
  '☰',
  '···',
  '+',
  '−',
  '✚',
  '⌕',
  '◉',
];

// Match the centered sprite sizing used by DefaultControlTextures.TryDraw.
function Artwork({
  name,
  textures,
  size = 1,
  x = 0,
  y = 0,
  opacity = 1,
  fill = false,
}: {
  name?: string | null;
  textures: ControlArtworkMap;
  size?: number;
  x?: number;
  y?: number;
  opacity?: number;
  fill?: boolean;
}) {
  const image = name ? textures[name] : undefined;
  return image ? (
    <img
      className="controls-art-layer"
      src={image}
      alt=""
      style={{
        left: `${(0.5 + x) * 100}%`,
        top: `${(0.5 + y) * 100}%`,
        width: `${size * 100}%`,
        height: `${size * 100}%`,
        opacity,
        objectFit: fill ? 'fill' : 'contain',
      }}
    />
  ) : null;
}

function PotionArtwork({ textures }: { textures: ControlArtworkMap }) {
  return <>
    <Artwork name="Items/Item_28" textures={textures} size={20 / 64} y={-0.25} />
    <Artwork name="Items/Item_110" textures={textures} size={20 / 64} x={0.25} />
    <Artwork name="Items/Item_2349" textures={textures} size={20 / 64} y={0.25} />
  </>;
}

function ControlArtwork({
  control,
  mode,
  data,
  textures,
  builtIn,
  jumpHint,
}: {
  control: Control;
  mode: string;
  data?: ControlData;
  textures: ControlArtworkMap;
  builtIn: boolean;
  jumpHint: boolean;
}) {
  if (!data?.paintOverTexture && control.CustomTexture?.startsWith('data:image/png;base64,')) {
    return (
      <img className="controls-art-texture" src={control.CustomTexture} alt="" draggable={false} />
    );
  }
  // Imported launcher controls deliberately keep their own shapes and paints.
  if (data) {
    if (data.type === 'joystick') {
      return (
        <>
          <span
            className="controls-art-ral-pad"
            style={{ opacity: Number(data.opacity ?? 0.35) * 0.8 }}
          />
          <span
            className="controls-art-ral-knob"
            style={{
              width: `${Number(data.stickKnobSize ?? 0.4) * 100}%`,
              height: `${Number(data.stickKnobSize ?? 0.4) * 100}%`,
              opacity: Number(data.stickOpacity ?? 0.7),
            }}
          />
        </>
      );
    }
    const mouseGlyph = data.type === 'button' && (
      data.keycode === 'ACTION_KeyboardPanel' ? 'KeyboardGlyph'
        : data.keycode === 'ACTION_MouseLeftAndRight' ? 'MouseLeftAndRightGlyph'
        : data.keycode === 'ACTION_MousePanel' || data.keycode === 'ACTION_MouseMiddle' || data.keycode === 'MOUSE_MIDDLE' ? 'MouseMiddleGlyph' : undefined
    );
    return (
      <>
        <Artwork name={mouseGlyph || data.nativeTexture as string | undefined} textures={textures} size={mouseGlyph ? .72 : undefined} />
        {data.type === 'button' && !mouseGlyph && <span className="controls-art-launcher-label">{data.name}</span>}
        {data.type === 'radialmenu' && !data.nativeTexture && <Icon name="sun" />}
      </>
    );
  }
  const buttonAction = ACTIONS[enumIndex(control.Action, ACTIONS)];
  const toolbarGlyph: Record<string, string> = {
    PerformanceDisplay: 'PerformanceGlyph',
    TogglePointerMode: 'DirectTouchGlyph',
    ShowKeyboard: 'KeyboardGlyph',
    KeyboardPanel: 'KeyboardGlyph',
    MousePanel: 'MouseMiddleGlyph',
    MouseMiddle: 'MouseMiddleGlyph',
    MouseLeftAndRight: 'MouseLeftAndRightGlyph',
  };
  if (!isStick(control) && toolbarGlyph[buttonAction]) {
    return (
      <>
        <Artwork name="PhoneTealCircle" textures={textures} />
        <Artwork name={toolbarGlyph[buttonAction]} textures={textures} size={0.675} />
      </>
    );
  }
  const role = enumIndex(control.JoystickRole, STICK_ROLES);
  if (textures.JoystickPad && isStick(control) && role !== 2) {
    const defaultKnob = role === 0 ? 'JoystickKnob' : 'AttackAimUse';
    const selectedKnob = control.TextureName;
    const knob =
      selectedKnob &&
      selectedKnob !== defaultKnob &&
      !(role === 1 && selectedKnob === 'AttackAimOnly')
        ? selectedKnob
        : role === 0
          ? 'JoystickKnob'
          : role === 1
            ? 'AttackAimOnly'
            : 'ItemButtonFrame';
    return (
      <>
        <Artwork name="JoystickPad" textures={textures} />
        <Artwork name={knob} textures={textures} size={0.5} />
        {role === 0 && jumpHint && (
          <Artwork
            name="MoveJumpHint"
            textures={textures}
            y={-0.38}
            size={25 / (132 * control.Size)}
          />
        )}
      </>
    );
  }
  if (textures.PhoneTealCircle && (!isStick(control) || role === 2)) {
    const action =
      role === 2 && isStick(control)
        ? 1
        : control.Kind === 2 || control.Kind === 'RadialMenu'
          ? 21
          : enumIndex(control.Action, ACTIONS);
    // Keep these rules aligned with MobileControlArtwork and MobileHudArtwork.
    const defaults = [
      'Jump',
      'GrappleHook',
      'Heal',
      'Mana',
      'Buff',
      'Mount',
      'SmartCursor',
      'SmartCursor',
      'AimUseMode',
      'TargetLockOn',
      'ItemButtonFrame',
      'ItemButtonFrame',
      'BackpackIcon',
      'Map',
      'MapStyle',
      'Settings',
      'ChatBubble',
      'ZoomIn',
      'ZoomOut',
      'QuickPotions',
      'ZoomPair',
      'DirectionalArrowsOriginal',
      'ItemButtonFrame',
      'ItemButtonFrame',
      'SmartCursor',
      'Mount',
      'SmartCursor',
      'BackpackIcon',
      'BackpackIcon',
      'BackpackIcon',
      'BackpackIcon',
    ];
    const selected = control.TextureName;
    if (selected && selected !== defaults[action] && textures[selected])
      return <Artwork name={selected} textures={textures} />;
    if ([13, 14, 16].includes(action)) {
      const glyph = action === 16 ? 'HudChat' : action === 14 ? 'HudMinimapSelected' : 'HudMap';
      return (
        <>
          <span
            className="controls-art-toolbar"
            style={{ borderImageSource: textures.HudToolbar ? `url("${textures.HudToolbar}")` : undefined }}
          />
          <Artwork name={glyph} textures={textures} size={0.72} opacity={0.95} />
        </>
      );
    }
    if (action === 19)
      return (
        <>
          <Artwork name="PhoneTealCircle" textures={textures} />
          <PotionArtwork textures={textures} />
        </>
      );
    const background = [0, 7, 8, 9].includes(action)
      ? 'PhoneTealCircle'
      : [1, 5, 25].includes(action)
        ? 'PhoneGreenCircle'
        : [2, 3, 4, 6, 10, 11, 21, 22, 23].includes(action)
          ? 'PhonePurpleCircle'
          : null;
    const glyphs = [
      'PhoneJumpGlyph',
      'PhoneEmptyGrappleGlyph',
      'Items/Item_28',
      'Items/Item_110',
      'Items/Item_2349',
      'PhoneMountGlyph',
      'PhoneSmartInteractGlyph',
      'PhoneSmartCursorOnGlyph',
      'PhoneAimModeGlyph',
      'PhoneTargetGlyph',
      'PhoneInteractGlyph',
      'PhoneUseGlyph',
    ];
    const glyph =
      glyphs[action] ??
      (action === 22
        ? 'PhoneUnboundGlyph'
        : action === 23
          ? 'PhoneSwapGlyph'
          : action === 21
            ? 'PhoneRadialGlyph'
            : defaults[action]);
    return (
      <>
        <Artwork name={background} textures={textures} />
        <Artwork
          name={glyph}
          textures={textures}
          size={background ? 0.675 : builtIn && [12, 15].includes(action) ? 0.8 : 1}
        />
      </>
    );
  }
  if (isStick(control)) {
    const aim = enumIndex(control.JoystickRole, ['Move', 'Aim', 'Grapple', 'Unbound']) === 1;
    const pad = textures.JoystickPad;
    const knob = textures[aim ? 'AttackAimUse' : 'JoystickKnob'];
    return (
      <>
        <span className="controls-art-stick-ring">
          {pad && <img className="controls-art-texture" src={pad} alt="" />}
        </span>
        <span className={`controls-art-stick-knob${knob ? ' has-texture' : ''}`}>
          {knob ? <img className="controls-art-texture" src={knob} alt="" /> : aim ? '⌖' : '✥'}
        </span>
      </>
    );
  }
  if (control.Kind === 2 || control.Kind === 'RadialMenu')
    return (
      <span className="controls-art-radial">
        {textures.PhoneRadialGlyph ? (
          <img className="controls-art-texture" src={textures.PhoneRadialGlyph} alt="" />
        ) : (
          <>
            <i>↑</i>
            <i>→</i>
            <i>↓</i>
            <i>←</i>
          </>
        )}
      </span>
    );
  const action = enumIndex(control.Action, ACTIONS);
  const textureNames = [
    'PhoneJumpGlyph',
    'PhoneEmptyGrappleGlyph',
    'Heal',
    'Mana',
    'Buff',
    'PhoneMountGlyph',
    'PhoneSmartInteractGlyph',
    'PhoneSmartCursorGlyph',
    'PhoneAimModeGlyph',
    'PhoneTargetGlyph',
    'PhoneInteractGlyph',
    'PhoneUseGlyph',
    'PhoneInventoryGlyph',
    'Map',
    'MapStyle',
    'PhoneMenuGlyph',
    'Chat',
    'PhoneZoomInGlyph',
    'PhoneZoomOutGlyph',
    'QuickPotions',
    'ZoomPair',
    'PhoneRadialGlyph',
    'PhoneUnboundGlyph',
    'PhoneSwapGlyph',
    'PhoneUseProfileGlyph',
    'PhoneMountGlyph',
    'PhoneAutoSelectGlyph',
    'PhoneLoadoutGlyph',
    'PhoneLoadoutGlyph',
    'PhoneLoadoutGlyph',
    'PhoneLoadoutGlyph',
    null,
    null,
    null,
  ];
  const texture = control.TextureName || textureNames[action];
  if (texture && textures[texture])
    return (
      <img
        className="controls-art-texture controls-art-action-texture"
        src={textures[texture]}
        alt=""
      />
    );
  const symbol = mode === 'Advanced' && action === 20 ? '⌕' : (actionGlyphs[action] ?? '●');
  return <span className="controls-art-button">{symbol}</span>;
}

function FittedModLabel({ text }: { text: string }) {
  const label = useRef<SVGTextElement>(null);
  const [box, setBox] = useState('0 0 100 24');
  useLayoutEffect(() => {
    const bounds = label.current?.getBBox();
    if (bounds && bounds.width > 0 && bounds.height > 0) {
      setBox(`${bounds.x - 1} ${bounds.y - 1} ${bounds.width + 2} ${bounds.height + 2}`);
    }
  }, [text]);
  return <svg viewBox={box} aria-label={text} style={{ position: 'absolute', inset: '6%', width: '88%', height: '88%', pointerEvents: 'none' }}>
    <text ref={label} fontSize="24" fontWeight="650" fill="white" stroke="#192036" strokeWidth="1.1" paintOrder="stroke">{text}</text>
  </svg>;
}

const wheelGlyphs: Record<string, string> = {
  PreviousHotbarSlot: 'MouseWheelUpGlyph', ACTION_PreviousHotbarSlot: 'MouseWheelUpGlyph',
  MOUSE_WHEEL_UP: 'MouseWheelUpGlyph', TRIGGER_HotbarMinus: 'MouseWheelUpGlyph',
  NextHotbarSlot: 'MouseWheelDownGlyph', ACTION_NextHotbarSlot: 'MouseWheelDownGlyph',
  MOUSE_WHEEL_DOWN: 'MouseWheelDownGlyph', TRIGGER_HotbarPlus: 'MouseWheelDownGlyph',
};
const wheelSurfaceNames = new Set(['ItemButtonFrame', 'PhoneEditorSlot', 'PhoneGrapplePad', 'PhoneGreenCircle',
  'PhonePressedCircle', 'PhonePurpleCircle', 'PhoneTealCircle', 'PhoneYellowCircle']);

export function ControlFace({ entry, textures, builtIn, mode, jumpHint, width, height }: {
  entry: Control; textures: ControlArtworkMap; builtIn: boolean; mode: number;
  jumpHint: boolean; width: number; height: number;
}) {
  const { t } = useTranslation();
  const data = entry.Launcher?.Data;
  const style = entry.Appearance?.Data;
  const radial = data?.type === 'radialmenu' || entry.Kind === 2 || entry.Kind === 'RadialMenu';
  const paint = data ?? style;
  if (radial && textures['Radial/Hub'] && (!paint || (paint.gameArtwork && !paint.customShape))) {
    const selected = entry.TextureName || String(paint?.nativeTexture || '');
    const face = selected && selected !== 'DirectionalArrowsOriginal' && selected !== 'mobile.joystick.directional-arrows-original'
      && textures[selected] ? selected : 'Radial/Hub';
    return <>
      {entry.CustomTexture && !paint?.paintOverTexture
        ? <img className="controls-art-texture" src={entry.CustomTexture} alt="" draggable={false} />
        : <Artwork name={face} textures={textures} />}
      <RadialPreview data={data ?? {
        type: 'radialmenu', gameArtwork: true, sectorCount: 4, expandedScale: 2.8, expandDuration: style?.expandDuration ?? 160,
        showDividers: style?.showDividers,
        sectors: entry.RadialModKeybinds?.map(key => ({ keycode: key ? 'TRIGGER_' + key : '', label: '' })),
      }} textures={textures} hideModLabels={entry.HideModKeybindLabel} />
    </>;
  }
  const wheel = (entry.Kind === 1 || entry.Kind === 'Button') && wheelGlyphs[data ? String(data.keycode) : ACTIONS[enumIndex(entry.Action, ACTIONS)]];
  if (wheel) {
    const paint = data ?? style;
    if (entry.CustomTexture && !paint?.paintOverTexture)
      return <img className="controls-art-texture" src={entry.CustomTexture} alt="" draggable={false} />;
    const gameSurface = !paint || (paint.gameArtwork === true && paint.customShape !== true);
    const selected = gameSurface ? entry.TextureName || String(paint?.nativeTexture || '')
      : data && !data.gameArtwork ? String(data.nativeTexture || '') : '';
    if (textures[selected] && !selected.startsWith('mobile.surface.') && !wheelSurfaceNames.has(selected))
      return <Artwork name={selected} textures={textures} />;
    return <>
      {textures[selected] || gameSurface || !paint
        ? <Artwork name={textures[selected] ? selected : 'PhoneTealCircle'} textures={textures} />
        : <ButtonSurface data={paint} width={width} height={height} />}
      {textures[wheel] ? <Artwork name={wheel} textures={textures} size={.675} />
        : <span className="controls-art-launcher-label">{wheel === 'MouseWheelUpGlyph' ? '↑' : '↓'}</span>}
    </>;
  }
  const modLabel = modButtonLabel(entry, t);
  if (modLabel !== undefined) {
    const paint = data ?? style;
    return <span className="controls-data-face">
      {entry.CustomTexture && !data?.paintOverTexture
        ? <img className="controls-art-texture" src={entry.CustomTexture} alt="" draggable={false} />
        : paint ? <ButtonSurface data={paint} width={width} height={height} />
          : <Artwork name={entry.TextureName || 'ItemButtonFrame'} textures={textures} />}
      {!entry.HideModKeybindLabel && <FittedModLabel text={modLabel} />}
    </span>;
  }
  if (style && !data && !entry.CustomTexture) {
    const action = ACTIONS[enumIndex(entry.Action, ACTIONS)];
    const rgb = (value: unknown, fallback: number) => '#' + (Number(value ?? fallback) & 0xffffff).toString(16).padStart(6, '0');
    return <span className="controls-data-face">
      <ButtonSurface data={style} width={width} height={height} />
      {isStick(entry)
        ? <span className="controls-data-knob" style={{
            width: Number(style.stickKnobSize ?? .36) * 100 + '%', background: rgb(style.bgColor, 0xff808080),
            borderColor: rgb(style.strokeColor, 0xffaaaaaa), opacity: Number(style.stickOpacity ?? .75),
          }} />
        : action === 'QuickPotions' ? <PotionArtwork textures={textures} />
        : action === 'Grapple' || action === 'Interact'
          ? <Artwork name={action === 'Grapple' ? 'PhoneEmptyGrappleGlyph' : 'PhoneInteractGlyph'} textures={textures} size={.675} />
          : <span className="controls-data-label" style={{color: rgb(style.textColor, 0xffffffff), opacity: Number(style.textOpacity ?? .9)}}>{controlLabel(entry, t)}</span>}
    </span>;
  }
  return <>
    {data?.type === 'button' && (!entry.CustomTexture || data.paintOverTexture === true) && <ButtonSurface data={data} width={width} height={height} />}
    <ControlArtwork control={entry} mode={mode === 1 ? 'Advanced' : 'Simple'} data={data}
      textures={textures} builtIn={builtIn} jumpHint={jumpHint} />
    {data?.type === 'radialmenu' && <RadialPreview data={data} textures={textures} hideModLabels={entry.HideModKeybindLabel} />}
  </>;
}

function defaultControls(
  profile: Profile,
  mode: number,
  viewport: Viewport,
  hotbar: ReturnType<typeof hotbarGeometry>,
  hotbarPosition: Position | undefined,
): Control[] {
  const { width, height } = viewport;
  const scale = gameControlScale(profile, viewport);
  const edge = (profile.EdgePadding ?? 18) * scale * 0.5;
  const stickY = height - 104 * scale - edge;
  const left = Math.max(width * 0.19, 166 * scale + edge) + (profile.LeftStickOffsetX ?? 0);
  const right =
    width - Math.max(width * 0.145, 166 * scale + edge) + (profile.RightStickOffsetX ?? 0);
  const leftY = stickY + (profile.LeftStickOffsetY ?? 0);
  const rightY = stickY + (profile.RightStickOffsetY ?? 0);
  const button = (action: number, x: number, y: number, size = 1): Control => ({
    Id: `button-${ACTIONS[action]}`,
    Kind: 1,
    Action: action,
    X: x / width,
    Y: y / height,
    Size: size,
  });
  const near = (action: number, hand: 'left' | 'right', x: number, y: number, size?: number) =>
    button(
      action,
      (hand === 'left' ? left : right) + x * scale,
      (hand === 'left' ? leftY : rightY) + y * scale,
      size,
    );
  const hotbarButton = (action: number, y: number) => {
    const size = hotbarPosition?.Scale ?? 1;
    const halfSide = Math.floor(Math.max(1, Math.round(hotbar.side * size)) / 2);
    const x = hotbarPosition
      ? Math.round(hotbarPosition.CenterX * width - Math.floor(hotbar.width / 2) * size)
      : hotbar.left;
    const top = hotbarPosition
      ? Math.round(
          hotbarPosition.CenterY * height + (y - hotbar.top - Math.floor(hotbar.height / 2)) * size,
        )
      : y;
    return button(action, x + halfSide, top + halfSide, (hotbar.side * size) / (48 * scale));
  };
  const controls: Control[] = [
    { Id: 'joystick-move', Kind: 0, JoystickRole: 0, X: left / width, Y: leftY / height, Size: 1 },
    { Id: 'joystick-aim', Kind: 0, JoystickRole: 1, X: right / width, Y: rightY / height, Size: 1 },
    near(1, 'right', -106, -84, 32 / 24),
    near(0, 'right', 122, -84, 32 / 24),
    near(5, 'right', 126, 7),
    near(9, 'right', -104, 80),
    near(7, 'right', 104, 80),
    near(10, 'left', -106, -84, 32 / 24),
    near(8, 'left', -96, 80),
    near(11, 'right', -126, 7, 25 / 24),
    hotbarButton(12, hotbar.top),
    hotbarButton(15, hotbar.settingsY),
  ];
  if (mode === 1) {
    controls.push(near(19, 'left', 110, -84, 32 / 24), near(20, 'left', 104, 80));
  } else {
    controls.push(
      near(2, 'left', 110, -84, 32 / 24),
      near(3, 'left', 128, 7),
      near(4, 'left', 106, 80),
      near(18, 'left', 176, 80, 16 / 24),
      near(17, 'right', -176, 80, 16 / 24),
    );
  }
  const size = Math.trunc(40 * scale);
  const toolbarActions = [ACTIONS.indexOf('PerformanceDisplay'), 16, 14, 13];
  toolbarActions.forEach((action, index) => {
    if (index > 0 && profile.ShowTopButtons === false) return;
    controls.push(
      button(
        action,
        width - hotbar.inset - size * (4 - index) + Math.floor(size / 2),
        hotbar.top + Math.floor(size / 2),
        size / (48 * scale),
      ),
    );
  });
  return controls;
}

const STICK_ROLES = ['Move', 'Aim', 'Grapple', 'Unbound'];
export function controlBounds(entry: Control, profile: Profile, customMode: boolean, viewport: Viewport) {
  const data = entry.Launcher?.Data;
  const action = enumIndex(entry.Action, ACTIONS);
  const size =
    customMode && !isStick(entry) && action === 12 ? Math.max(1, entry.Size) : entry.Size;
  const radius = (isStick(entry) ? 66 : 24) * gameControlScale(profile, viewport) * size;
  const width =
    (data ? (data.width ?? 0.16) * size * viewport.height : radius * 2) / viewport.width;
  const height = data ? (data.height ?? 0.16) * size : (radius * 2) / viewport.height;
  const x = data
    ? entry.X + width / 2
    : customMode
      ? clamp(entry.X, Math.min(0.5, width / 2), Math.max(0.5, 1 - width / 2))
      : entry.X;
  const y = data
    ? entry.Y + height / 2
    : customMode
      ? clamp(entry.Y, Math.min(0.5, height / 2), Math.max(0.5, 1 - height / 2))
      : entry.Y;
  return { x, y, width, height };
}

export function previewLayout(profile: Profile, viewport: Viewport) {
  const mode = enumIndex(profile.ControlLayout ?? defaultControlMode, [
    'Simple',
    'Advanced',
    'Custom',
  ]);
  const presetIndex = clamp(profile.ActiveCustomPresetIndex ?? 0, 0, 3);
  const preset = profile.CustomPresets?.[presetIndex];
  const customControls = mode === 2 && !preset?.UseMobileLayoutPositions ? preset?.Controls : undefined;
  const builtInMode = mode === 2 ? defaultControlMode : mode;
  const hotbar = hotbarGeometry(profile, viewport);
  const savedHotbar = profile.InterfaceLayout?.FormatVersion === 1 ? profile.InterfaceLayout.Regions?.Hotbar : undefined;
  let hotbarPosition: Position | undefined;
  if (savedHotbar) {
    const maxScale = Math.min((viewport.width - 2 * hotbar.inset) / hotbar.width, (viewport.height - 8) / hotbar.height);
    const scale = clamp(savedHotbar.Scale, 0.5, clamp(maxScale, 0.5, 2));
    const insetX = Math.min(0.5, (hotbar.inset + hotbar.width * scale / 2) / viewport.width);
    const insetY = Math.min(0.5, (4 + hotbar.height * scale / 2) / viewport.height);
    hotbarPosition = { CenterX: clamp(savedHotbar.CenterX, insetX, 1 - insetX), CenterY: clamp(savedHotbar.CenterY, insetY, 1 - insetY), Scale: scale };
  }
  const positioned =
    customControls ??
    defaultControls(
      profile,
      builtInMode,
      viewport,
      hotbar,
      hotbarPosition,
    );
  const controls = mode === 2 && preset?.UseMobileLayoutPositions
    ? positioned.map((slot) => {
        const skin = preset.Controls.find((entry) => entry.Id === slot.Id);
        return skin ? { ...slot, Appearance: skin.Appearance, CustomTexture: skin.CustomTexture,
          Name: skin.Name, ShowInInventory: skin.ShowInInventory, HideModKeybindLabel: skin.HideModKeybindLabel } : slot;
      })
    : positioned;
  return { mode, presetIndex, preset, customControls, builtInMode, controls };
}
