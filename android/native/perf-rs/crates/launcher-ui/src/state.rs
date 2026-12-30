//! Binary-decoded UI state snapshot (protocol v8) and theme palettes matching `LauncherTheme.kt`.
//! Supports Phase 1 (Home/.NET), Phase 2 (Library), Phase 3 (Settings/Controls/Logs/Activity/News),
//! and Phase 4 (Store/Workshop/Downloads/ModProjects/Notice/Crash).

#![allow(dead_code)]

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum Skin {
    Liquid = 0,
    Tml = 1,
    Default = 2,
    Aero = 3,
    Abyss = 4,
}

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum ScreenMode {
    Home = 0,
    DotnetDownload = 1,
    Games = 2,
    Versions = 3,
    InstalledVersions = 4,
    Instances = 5,
    ManageMods = 6,
    Packs = 7,
    Players = 8,
    Worlds = 9,
    Textures = 10,
    Backups = 11,
    Files = 12,
    Patches = 13,
    Settings = 14,
    Controls = 15,
    Logs = 16,
    Activity = 17,
    News = 18,
    Workshop = 19,
    Downloads = 20,
    ModProjects = 21,
    Notice = 22,
    Steam = 23,
    Gog = 24,
}

#[derive(Copy, Clone, Debug, PartialEq, Eq)]
#[repr(u8)]
pub enum ModalKind {
    None = 0,
    DotnetSetup = 1,
    PerfFixesConflict = 2,
    LowRamWarning = 3,
    LaunchError = 4,
    RuntimeCheck = 5,
    ExitConfirm = 6,
    Help = 7,
    CrashReport = 8,
    MissingDepInstall = 9,
}

/// Stable icon IDs shared between `RustUiBridge.kt` and `tml-launcher-ui-rs`.
pub mod icon_id {
    pub const HOME: u8 = 0;
    pub const GAME: u8 = 1;
    pub const MOD: u8 = 2;
    pub const WRENCH: u8 = 3;
    pub const SLIDERS: u8 = 4;
    pub const SETTINGS: u8 = 5;
    pub const PLAY: u8 = 6;
    pub const CHECK: u8 = 7;
    pub const CHEVRON: u8 = 8;
    pub const DOWNLOAD: u8 = 9;
    pub const INFO: u8 = 10;
    pub const FILE: u8 = 11;
    pub const FOLDER: u8 = 12;
    pub const PATCH: u8 = 13;
    pub const USER: u8 = 14;
    pub const CLOSE: u8 = 15;
    pub const RESET: u8 = 16;
    pub const WALLPAPER: u8 = 17;
    pub const TERRARIA_LOGO: u8 = 19;
    pub const TML_LOGO: u8 = 20;
    pub const STEAM_BRAND: u8 = 21;
    pub const GOG_BRAND: u8 = 22;
    pub const TERRARIA_MOBILE: u8 = 23;
    pub const PLUS: u8 = 24;
    pub const TRASH: u8 = 25;
    pub const SEARCH: u8 = 26;
    pub const LOCK: u8 = 27;
    pub const UNLOCK: u8 = 28;
    pub const ARROW_BACK: u8 = 29;
    pub const EXPORT: u8 = 30;
    pub const CHART: u8 = 31;
    pub const JOYSTICK: u8 = 32;
    pub const LAYOUT: u8 = 33;
    pub const COPY: u8 = 34;
    pub const POCKET_LAUNCHER: u8 = 35;
    pub const STEAM_ICON: u8 = 36;
    pub const STEAM_CLOUD: u8 = 37;
    pub const STEAM_LOCK: u8 = 38;
    pub const COUNT: usize = 39;
}

#[derive(Clone, Debug, Default)]
pub struct QuickToolItem {
    pub id: String,
    pub icon: u8,
    pub title: String,
    pub subtitle: String,
}

#[derive(Clone, Debug, Default)]
pub struct TopTabItem {
    pub action: String,
    pub label: String,
    pub selected: bool,
}

#[derive(Copy, Clone, Debug)]
pub struct Rgba(pub f32, pub f32, pub f32, pub f32);

impl Rgba {
    pub const WHITE: Rgba = Rgba(1.0, 1.0, 1.0, 1.0);
    pub const TRANSPARENT: Rgba = Rgba(0.0, 0.0, 0.0, 0.0);

    pub const fn from_rgb_hex(rgb: u32, a: f32) -> Self {
        Self(
            ((rgb >> 16) & 0xFF) as f32 / 255.0,
            ((rgb >> 8) & 0xFF) as f32 / 255.0,
            (rgb & 0xFF) as f32 / 255.0,
            a,
        )
    }

    pub const fn from_argb_hex(argb: u32) -> Self {
        Self(
            ((argb >> 16) & 0xFF) as f32 / 255.0,
            ((argb >> 8) & 0xFF) as f32 / 255.0,
            (argb & 0xFF) as f32 / 255.0,
            ((argb >> 24) & 0xFF) as f32 / 255.0,
        )
    }

    pub const fn with_alpha(self, a: f32) -> Self {
        Self(self.0, self.1, self.2, a)
    }

    pub const fn to_array(self) -> [f32; 4] {
        [self.0, self.1, self.2, self.3]
    }
}

#[derive(Copy, Clone, Debug)]
pub struct ThemePalette {
    pub bg: Rgba,
    pub surface: Rgba,
    pub selected: Rgba,
    pub on_surface: Rgba,
    pub on_surface_variant: Rgba,
    pub outline: Rgba,
    pub primary: Rgba,
    pub on_primary: Rgba,
    pub success: Rgba,
    pub warning: Rgba,
    pub error: Rgba,
}

impl ThemePalette {
    /// Exact color tokens from `LauncherTheme.kt`.
    pub fn for_skin(skin: Skin, dark: bool) -> Self {
        let hex: [u32; 7] = match (skin, dark) {
            (Skin::Tml, true) => [0x131b37, 0x212b4f, 0x34477e, 0xf1f5ff, 0xbec9ee, 0x465889, 0xa9c6ff],
            (Skin::Tml, false) => [0xe4ecf8, 0xf6f9ff, 0xdde7f7, 0x1d2a47, 0x53648a, 0xb7c5df, 0x4369a6],
            (Skin::Liquid, true) => [0x080b13, 0x181c28, 0x223851, 0xe8ecf5, 0x98a2b8, 0x333743, 0x3898ff],
            (Skin::Liquid, false) => [0xeef1f8, 0xf7f8fc, 0xdbeaff, 0x1c1f26, 0x586074, 0xd3d7e0, 0x007aff],
            (Skin::Default, true) => [0x151c19, 0x1d2721, 0x2c3c2a, 0xeef3e8, 0xa1b09f, 0x364337, 0xb9d497],
            (Skin::Default, false) => [0xf3f5f0, 0xffffff, 0xe9f0e5, 0x1c2d25, 0x68766d, 0xe1e6df, 0x2e674d],
            (Skin::Aero, true) => [0x020a18, 0x071a33, 0x1560c4, 0xf4faff, 0xc4e6ff, 0x2f5d8a, 0x4db8ff],
            (Skin::Aero, false) => [0xd2ecff, 0xeaf5ff, 0xbcdcff, 0x06203f, 0x234f7a, 0x6fa3d6, 0x1463d6],
            (Skin::Abyss, true) => [0x040410, 0x0c0e28, 0x282d68, 0xeef0ff, 0xa8b0ee, 0x4d56a8, 0x8b94ff],
            (Skin::Abyss, false) => [0xe4e7ff, 0xf4f5ff, 0xd2d8ff, 0x14163a, 0x4b5188, 0x8e98db, 0x525cd6],
        };
        let bg = Rgba::from_rgb_hex(hex[0], 1.0);
        Self {
            bg,
            surface: Rgba::from_rgb_hex(hex[1], 1.0),
            selected: Rgba::from_rgb_hex(hex[2], 1.0),
            on_surface: Rgba::from_rgb_hex(hex[3], 1.0),
            on_surface_variant: Rgba::from_rgb_hex(hex[4], 1.0),
            outline: Rgba::from_rgb_hex(hex[5], 1.0),
            primary: Rgba::from_rgb_hex(hex[6], 1.0),
            on_primary: if dark { bg } else { Rgba::WHITE },
            success: Rgba::from_rgb_hex(if dark { 0x9ed48e } else { 0x2f6b22 }, 1.0),
            warning: Rgba::from_rgb_hex(if dark { 0xf59e0b } else { 0xb45309 }, 1.0),
            error: Rgba::from_rgb_hex(if dark { 0xf87171 } else { 0xdc2626 }, 1.0),
        }
    }
}

// ---------------------------------------------------------------------------
// Phase 2 Library Payloads
// ---------------------------------------------------------------------------

#[derive(Clone, Debug, Default)]
pub struct EditionCard {
    pub source_id: String,
    pub label: String,
    pub version_pill: String,
    pub manage_label: String,
    pub manage_enabled: bool,
    pub primary_label: String,
    pub primary_enabled: bool,
    pub secondary_label: String,
    pub secondary_enabled: bool,
    pub is_android: bool,
    pub android_unlocked: bool,
    pub accent_rgb: u32,
    pub icon_id: u8,
}

#[derive(Clone, Debug, Default)]
pub struct ReleaseItem {
    pub id: String,
    pub tag: String,
    pub name: String,
    pub subtitle: String,
    pub badge: String,
    pub is_preview: bool,
    pub is_current: bool,
    pub confirm_msg: String,
    pub task_status: String,
    pub task_percent: i32,
}

#[derive(Clone, Debug, Default)]
pub struct CatalogState {
    pub title: String,
    pub summary: String,
    pub query: String,
    pub channel: u8, // 0=all, 1=stable, 2=preview
    pub sort: u8,    // 0=latest, 1=oldest, 2=name
    pub source: u8,  // 0=auto, 1=gitee, 2=github
    pub loading: bool,
    pub pinned: bool,
    pub has_more: bool,
    pub busy: bool,
    pub error: String,
    pub s_all: String,
    pub s_stable: String,
    pub s_preview: String,
    pub s_sort_label: String,
    pub s_source_label: String,
    pub s_versions_btn: String,
    pub s_import_zip: String,
    pub s_search_hint: String,
    pub s_load_more: String,
    pub s_retry: String,
    pub s_download_btn: String,
    pub s_empty: String,
    pub s_pinned_hint: String,
    pub s_loading: String,
    pub s_collapse_btn: String,
    pub can_collapse: bool,
    pub items: Vec<ReleaseItem>,
}

#[derive(Clone, Debug, Default)]
pub struct GamesState {
    pub game_tab: u8, // 0 = terraria editions, 1 = tml
    pub catalog_expanded: bool,
    pub editions: Vec<EditionCard>,
    pub tml_panel_title: String,
    pub tml_current_title: String,
    pub tml_current_sub: String,
    pub tml_has_installed: bool,
    pub tml_can_switch: bool,
    pub tml_switch_label: String,
    pub tml_manage_label: String,
    pub tml_releases_title: String,
    pub tml_expand_label: String,
    pub catalog: CatalogState,
}

#[derive(Clone, Debug, Default)]
pub struct InstalledVersionItem {
    pub id: String,
    pub version: String,
    pub subtitle: String,
    pub active: bool,
    pub available: bool,
    pub confirm_title: String,
    pub confirm_msg: String,
}

#[derive(Clone, Debug, Default)]
pub struct InstalledVersionsState {
    pub ready: bool,
    pub s_releases_btn: String,
    pub s_import_zip: String,
    pub s_empty: String,
    pub s_set_active: String,
    pub s_active_lbl: String,
    pub s_uninstall: String,
    pub items: Vec<InstalledVersionItem>,
}

#[derive(Clone, Debug, Default)]
pub struct InstanceItem {
    pub id: String,
    pub title: String,
    pub detail: String,
    pub active: bool,
    pub archived: bool,
    pub deleting: bool,
    pub is_default: bool,
}

#[derive(Clone, Debug, Default)]
pub struct InstancesState {
    pub ready: bool,
    pub s_create_btn: String,
    pub s_backups_btn: String,
    pub s_switch: String,
    pub s_rename: String,
    pub s_archive: String,
    pub s_unarchive: String,
    pub s_delete: String,
    pub s_continue_delete: String,
    pub s_delete_msg: String,
    pub items: Vec<InstanceItem>,
}

#[derive(Clone, Debug, Default)]
pub struct ModItem {
    pub id: String,
    pub title: String,
    pub meta: String,
    pub size_str: String,
    pub update_badge: String,
    pub error: String,
    pub builtin: bool,
    pub enabled: bool,
    pub thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct ModsState {
    pub ready: bool,
    pub checking_updates: bool,
    pub can_update: bool,
    pub can_manage: bool,
    pub has_pending_updates: bool,
    pub update_count: i32,
    pub compact_mode: bool,
    pub query: String,
    pub filter: u8, // 0=all, 1=on, 2=off, 3=updates
    pub sort: u8,   // 0=name, 1=enabled, 2=size, 3=updated, 4=updates
    pub s_tab_mods: String,
    pub s_tab_resources: String,
    pub s_search_hint: String,
    pub s_filter_all: String,
    pub s_filter_on: String,
    pub s_filter_off: String,
    pub s_filter_updates: String,
    pub s_sort_label: String,
    pub s_update_btn: String,
    pub s_enable_all: String,
    pub s_disable_all: String,
    pub s_view_toggle: String,
    pub s_empty_title: String,
    pub s_empty_desc: String,
    pub s_reset_filter: String,
    pub s_config_btn: String,
    pub s_enable_all_msg: String,
    pub s_disable_all_msg: String,
    pub total_mods_unfiltered: i32,
    pub items: Vec<ModItem>,
}

#[derive(Clone, Debug, Default)]
pub struct PackItem {
    pub name: String,
    pub subtitle: String,
    pub mod_count: i32,
    pub mods_preview: String,
}

#[derive(Clone, Debug, Default)]
pub struct PacksState {
    pub ready: bool,
    pub can_share_current: bool,
    pub query: String,
    pub sort: u8, // 0=name, 1=size
    pub header_title: String,
    pub header_sub: String,
    pub s_search_hint: String,
    pub s_sort_label: String,
    pub s_save_pack: String,
    pub s_share_current: String,
    pub s_import_code: String,
    pub s_import_json: String,
    pub s_apply: String,
    pub s_share: String,
    pub s_export: String,
    pub s_details: String,
    pub s_delete: String,
    pub s_empty_title: String,
    pub s_empty_desc: String,
    pub s_apply_msg: String,
    pub s_delete_msg: String,
    pub items: Vec<PackItem>,
}

#[derive(Clone, Debug, Default)]
pub struct SaveItem {
    pub file: String,
    pub name: String,
    pub selected: bool,
    pub favorite: bool,
    pub readable: bool,
    pub can_rename: bool,
    pub partial: bool,
    pub snapshot: bool,
    pub drawn_wing: bool,
    pub female: bool,
    pub special: bool,
    pub wings: [(i32, u64); 2],
    pub difficulty: String,
    pub duration_or_size: String,
    pub hp_or_date: String,
    pub mp_or_seed: String,
    pub dimensions: String,
    pub sprite: u64,
    pub layers: [u64; 26],
    pub colors: [u32; 7],
}

#[derive(Clone, Debug, Default)]
pub struct StoredItem {
    pub slot: i32,
    pub sprite: u64,
    pub stack: i32,
    pub favorite: bool,
    pub name: String,
    pub section: String,
    pub location: String,
    pub tip: String,
    pub source: String,
    pub prefix: String,
    pub bonus: String,
    pub item_id: i32,
    pub defense: i32,
    pub wing: bool,
    pub hidden: bool,
    pub pending: bool,
    pub frames: i32,
}

#[derive(Clone, Debug, Default)]
pub struct SavesState {
    pub is_player: bool,
    pub editable: bool,
    pub status: String,
    pub error: bool,
    pub labels: Vec<String>,
    pub art: [u64; 13],
    pub expanded: String,
    pub loading: bool,
    pub inline_hint: bool,
    pub draft: String,
    pub map_path: String,
    pub map_size: (u32, u32),
    pub cached: bool,
    pub catalog: bool,
    pub spawn: (f32, f32),
    pub group: i32,
    pub horizontal: bool,
    pub partial: bool,
    pub contents: Vec<StoredItem>,
    pub items: Vec<SaveItem>,
}

#[derive(Clone, Debug, Default)]
pub struct TextureItem {
    pub file: String,
    pub title: String,
    pub summary: String,
    pub description: String,
    pub archived: bool,
    pub valid: bool,
    pub thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct TexturesState {
    pub ready: bool,
    pub loading: bool,
    pub query: String,
    pub error: String,
    pub s_tab_mods: String,
    pub s_tab_resources: String,
    pub s_search_hint: String,
    pub s_import_btn: String,
    pub s_refresh: String,
    pub s_empty: String,
    pub s_in_game_lbl: String,
    pub s_details: String,
    pub s_delete: String,
    pub s_delete_msg: String,
    pub s_invalid_manifest: String,
    pub items: Vec<TextureItem>,
}

#[derive(Clone, Debug, Default)]
pub struct BackupItem {
    pub id: String,
    pub title: String,
    pub size_str: String,
}

#[derive(Clone, Debug, Default)]
pub struct BackupsState {
    pub ready: bool,
    pub loading: bool,
    pub error: String,
    pub s_create: String,
    pub s_import: String,
    pub s_refresh: String,
    pub s_empty: String,
    pub s_restore: String,
    pub s_export: String,
    pub s_delete: String,
    pub s_restore_msg: String,
    pub s_delete_msg: String,
    pub items: Vec<BackupItem>,
}

#[derive(Clone, Debug, Default)]
pub struct ImportKindItem {
    pub kind: String,
    pub label: String,
    pub enabled: bool,
}

#[derive(Clone, Debug, Default)]
pub struct FilesState {
    pub items: Vec<ImportKindItem>,
}

#[derive(Clone, Debug, Default)]
pub struct PatchItem {
    pub id: String,
    pub title: String,
    pub description: String,
    pub meta_line: String,
    pub status_badge: String,
    pub enabled: bool,
    pub required: bool,
    pub thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct PatchesState {
    pub scope: u8, // 0=game, 1=mod
    pub s_tab_game: String,
    pub s_tab_mod: String,
    pub s_import_patch: String,
    pub s_settings_btn: String,
    pub s_footer_note: String,
    pub s_empty_title: String,
    pub s_empty_desc: String,
    pub items: Vec<PatchItem>,
}

// ---- Phase 3: Settings, Controls, Logs, Activity, News ----

#[derive(Clone, Debug, Default)]
pub struct SettingCategory {
    pub id: String,
    pub label: String,
    pub icon: u8,
    pub badge: String,
    pub selected: bool,
}

#[derive(Clone, Debug, Default)]
pub struct SettingBtn {
    pub label: String,
    pub action: String,
    pub style: u8, // 0=normal, 1=primary, 2=selected, 3=destructive
    pub enabled: bool,
}

#[derive(Clone, Debug, Default)]
pub struct SettingChip {
    pub label: String,
    pub action: String,
    pub selected: bool,
    pub enabled: bool,
    pub progress: i32, // -1 if idle, else 0..100
}

#[derive(Clone, Debug, Default)]
pub struct SettingOptionCard {
    pub title: String,
    pub tag: String,
    pub summary: String,
    pub selected: bool,
    pub highlighted_tag: bool,
    pub action: String,
}

#[derive(Clone, Debug, Default)]
pub struct SettingMetric {
    pub label: String,
    pub level: u8, // 0..4
    pub warn_high: bool,
}

#[derive(Clone, Debug)]
pub enum SettingBlock {
    Banner {
        text: String,
        tone: u8, // 0=muted, 1=warn, 2=error
        btn_label: String,
        btn_action: String,
    },
    ActionRow {
        title: String,
        detail: String,
        icon: u8, // 255 = none
        badge: String,
        buttons: Vec<SettingBtn>,
    },
    ToggleRow {
        title: String,
        detail: String,
        checked: bool,
        enabled: bool,
        action: String,
        warning: String,
    },
    ChipsRow {
        title: String,
        detail: String,
        warning: String,
        chips: Vec<SettingChip>,
    },
    OptionCards {
        cols_wide: u8,
        cards: Vec<SettingOptionCard>,
    },
    MeterBar {
        metrics: Vec<SettingMetric>,
        toggle_label: String,
        toggle_action: String,
    },
    KeyValueGrid {
        pairs: Vec<(String, String)>,
    },
    SliderBlock {
        id: u32,
        title: String,
        detail: String,
        value: i32,
        min: i32,
        max: i32,
        step: i32,
        value_text: String,
        unit: String,
        action_prefix: String,
        edit_action: String,
        presets: Vec<SettingChip>,
        warning: String,
    },
    RamBar {
        used_pct: f32,
        alloc_pct: f32,
        over_avail: bool,
        left_text: String,
        right_text: String,
    },
    HeroHeader {
        icon: u8,
        thumb_id: u64,
        title: String,
        subtitle: String,
        badge: String,
    },
    Divider {
        label: String,
    },
}

#[derive(Clone, Debug, Default)]
pub struct SettingPanel {
    pub title: String,
    pub subtitle: String,
    pub collapsible: bool,
    pub expanded: bool,
    pub expand_action: String,
    pub has_master_toggle: bool,
    pub master_checked: bool,
    pub master_label: String,
    pub master_action: String,
    pub blocks: Vec<SettingBlock>,
}

#[derive(Clone, Debug, Default)]
pub struct SettingsState {
    pub standalone: bool,
    pub search_query: String,
    pub s_search_hint: String,
    pub categories: Vec<SettingCategory>,
    pub embedded_patches: Option<PatchesState>,
    pub panels: Vec<SettingPanel>,
}

#[derive(Clone, Debug, Default)]
pub struct ControlPackItem {
    pub id: String,
    pub name: String,
    pub active: bool,
    pub selected: bool,
}

#[derive(Clone, Debug, Default)]
pub struct ControlCanvasNode {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    pub kind: u8, // 0=stick, 1=btn, 2=radial, 4=touchpad
    pub is_rect: bool,
    pub label: String,
    pub bg_argb: u32,
    pub stroke_argb: u32,
    pub opacity: f32,
    pub knob_ratio: f32,
    pub thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct ControlsState {
    pub busy: bool,
    pub loading: bool,
    pub error: String,
    pub show_bg: bool,
    pub bg_thumb_id: u64,
    pub texture_source: u8,
    pub can_pe: bool,
    pub selected_id: String,
    pub active_id: String,
    pub selected_title: String,
    pub selected_meta: String,
    pub selected_desc: String,
    pub selected_notes_full: String,
    pub s_header: String,
    pub s_new: String,
    pub s_import: String,
    pub s_apply: String,
    pub s_applied: String,
    pub s_export: String,
    pub s_copy: String,
    pub s_delete: String,
    pub s_tex_label: String,
    pub s_tex_drawn: String,
    pub s_tex_calamity: String,
    pub s_tex_pe: String,
    pub s_bg_label: String,
    pub s_notes_label: String,
    pub s_hint: String,
    pub s_empty: String,
    pub s_refresh: String,
    pub s_apply_confirm: String,
    pub s_delete_confirm: String,
    pub control_mode: u8,
    pub s_mode_label: String,
    pub s_mode_mobile: String,
    pub s_mode_ral: String,
    pub s_mode_pc: String,
    pub s_pc_canvas_hint: String,
    pub packs: Vec<ControlPackItem>,
    pub nodes: Vec<ControlCanvasNode>,
}

#[derive(Clone, Debug, Default)]
pub struct LogLineItem {
    pub level: u8, // 0=normal, 1=info, 2=warn, 3=error, 4=debug
    pub text: String,
}

#[derive(Clone, Debug, Default)]
pub struct LogsState {
    pub loading: bool,
    pub filter: u8, // 0=all, 1=error, 2=warn, 3=info
    pub s_refresh: String,
    pub s_copy: String,
    pub s_export_game: String,
    pub s_share_crash: String,
    pub s_export_launcher: String,
    pub s_filter_all: String,
    pub s_filter_err: String,
    pub s_filter_warn: String,
    pub s_filter_info: String,
    pub s_empty: String,
    pub lines: Vec<LogLineItem>,
}

#[derive(Clone, Debug, Default)]
pub struct ActivityItem {
    pub icon: u8,
    pub text: String,
    pub meta: String,
}

#[derive(Clone, Debug, Default)]
pub struct ActivityState {
    pub filter: u8, // 0=all, 1=config, 2=task, 3=tip
    pub s_filter_all: String,
    pub s_filter_cfg: String,
    pub s_filter_task: String,
    pub s_filter_tip: String,
    pub s_clear: String,
    pub s_clear_title: String,
    pub s_clear_msg: String,
    pub s_clear_confirm: String,
    pub s_session_badge: String,
    pub s_empty_title: String,
    pub s_empty_desc: String,
    pub items: Vec<ActivityItem>,
}

#[derive(Clone, Debug, Default)]
pub struct NewsItem {
    pub title: String,
    pub meta: String,
    pub body: String,
    pub links: Vec<(String, String)>,
}

#[derive(Clone, Debug, Default)]
pub struct NewsState {
    pub loading: bool,
    pub error_banner: String,
    pub s_refresh: String,
    pub s_empty: String,
    pub items: Vec<NewsItem>,
}

// ---- Phase 4: Workshop, Downloads, Mod Projects, First-Run Notice ----

#[derive(Clone, Debug, Default)]
pub struct WorkshopCardItem {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub votes_badge: String,
    pub comments_badge: String,
    pub right_badge: String,
    pub foot_meta: String,
    pub install_label: String,
    pub install_action: String,
    pub install_state: u8, // 0=primary, 1=selected/progress, 2=muted/done
    pub install_enabled: bool,
    pub banner_thumb_id: u64,
    pub icon_thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct WorkshopState {
    pub is_mod: bool,
    pub loading: bool,
    pub has_more: bool,
    pub filters_open: bool,
    pub query: String,
    pub count_text: String,
    pub error: String,
    pub s_search_hint: String,
    pub s_filters_btn: String,
    pub s_reset: String,
    pub s_load_more: String,
    pub s_retry: String,
    pub s_loading: String,
    pub s_empty_title: String,
    pub s_empty_desc: String,
    pub s_footer_note: String,
    pub filter_chips: Vec<SettingChip>,
    pub items: Vec<WorkshopCardItem>,
}

#[derive(Clone, Debug, Default)]
pub struct DownloadTaskItem {
    pub id: u64,
    pub icon: u8,
    pub source: String,
    pub name: String,
    pub status_label: String,
    pub size_text: String,
    pub message: String,
    pub progress: i32, // -1 if none/indeterminate, else 0..100
    pub running: bool,
    pub failed: bool,
    pub completed: bool,
    pub buttons: Vec<SettingBtn>,
}

#[derive(Clone, Debug, Default)]
pub struct DownloadsState {
    pub concurrent_limit: u8,
    pub has_history: bool,
    pub s_title: String,
    pub s_limit_label: String,
    pub s_clear_all: String,
    pub s_clear_msg: String,
    pub s_empty_title: String,
    pub s_browse_btn: String,
    pub tasks: Vec<DownloadTaskItem>,
}

#[derive(Clone, Debug, Default)]
pub struct ModProjectItem {
    pub name: String,
    pub path: String,
    pub abs_path: String,
    pub thumb_id: u64,
}

#[derive(Clone, Debug, Default)]
pub struct ModProjectsState {
    pub busy: bool,
    pub has_legacy_session: bool,
    pub error: String,
    pub s_title: String,
    pub s_subtitle: String,
    pub s_new_btn: String,
    pub s_import_btn: String,
    pub s_extract_btn: String,
    pub s_refresh: String,
    pub s_empty: String,
    pub s_legacy_btn: String,
    pub s_loading: String,
    pub items: Vec<ModProjectItem>,
}

#[derive(Clone, Debug, Default)]
pub struct NoticeSectionItem {
    pub heading: String,
    pub body: String,
    pub links: Vec<(String, String)>,
}

#[derive(Clone, Debug, Default)]
pub struct NoticeState {
    pub saving: bool,
    pub failed: bool,
    pub title: String,
    pub error_msg: String,
    pub s_exit_btn: String,
    pub s_accept_btn: String,
    pub sections: Vec<NoticeSectionItem>,
}

#[derive(Clone, Debug, Default)]
pub struct GogState {
    pub width_dp: i32,
    pub ready: bool,
    pub pending: bool,
    pub loading: bool,
    pub error: String,
    pub domain: String,
    pub account: String,
    pub message: String,
    pub owned: bool,
    pub labels: Vec<String>,
    pub installers: Vec<SettingChip>,
}

impl GogState {
    fn decode(r: &mut BinReader<'_>) -> Option<Self> {
        let mut s = Self {
            width_dp: r.read_i32()?, ready: r.read_bool()?, pending: r.read_bool()?,
            loading: r.read_bool()?, error: r.read_str()?, ..Self::default()
        };
        if !s.ready {
            s.domain = r.read_str()?;
            for _ in 0..6 { s.labels.push(r.read_str()?); }
            s.labels[1].push_str(" GOG");
        } else {
            s.account = r.read_str()?;
            s.message = r.read_str()?;
            s.owned = r.read_bool()?;
            for _ in 0..5 { s.labels.push(r.read_str()?); }
            let count = r.read_u32()?;
            if count > 4096 { return None; }
            for _ in 0..count {
                let id = r.read_str()?;
                s.installers.push(SettingChip {
                    label: r.read_str()?, action: format!("gog.selectInstaller:{id}"),
                    selected: r.read_bool()?, enabled: !id.is_empty() && !s.pending, progress: -1,
                });
            }
        }
        Some(s)
    }
}

#[derive(Clone, Debug, Default)]
pub struct SteamState {
    pub phase: String,
    pub width_dp: i32,
    pub ime_bottom: i32,
    pub pending: bool,
    pub error: String,
    pub account: String,
    pub message: String,
    pub can_reconnect: bool,
    pub username: String,
    pub password_len: u32,
    pub guard: String,
    pub diagnostics: bool,
    pub report: String,
    pub owned: bool,
    pub queued: bool,
    pub loading: bool,
    pub header: u64,
    pub game: String,
    pub description: String,
    pub facts: String,
    pub details_error: String,
    pub stale: String,
    pub labels: Vec<String>,
}

impl SteamState {
    fn decode(r: &mut BinReader<'_>) -> Option<Self> {
        let mut s = Self {
            phase: r.read_str()?, width_dp: r.read_i32()?, ime_bottom: r.read_i32()?,
            pending: r.read_bool()?, error: r.read_str()?, account: r.read_str()?, ..Self::default()
        };
        let count = if s.phase == "ready" {
            s.owned = r.read_bool()?;
            s.queued = r.read_bool()?;
            s.loading = r.read_bool()?;
            s.header = r.read_u64()?;
            s.game = r.read_str()?;
            s.description = r.read_str()?;
            s.facts = r.read_str()?;
            s.details_error = r.read_str()?;
            s.stale = r.read_str()?;
            14
        } else {
            s.message = r.read_str()?;
            s.can_reconnect = r.read_bool()?;
            s.username = r.read_str()?;
            s.password_len = r.read_u32()?;
            s.guard = r.read_str()?;
            if s.password_len > 256 || s.username.chars().count() > 128 || s.guard.chars().count() > 10 { return None; }
            s.diagnostics = r.read_bool()?;
            s.report = r.read_str()?;
            19
        };
        for _ in 0..count { s.labels.push(r.read_str()?); }
        Some(s)
    }
}

#[derive(Clone, Debug, Default)]
pub enum LibraryPayload {
    #[default]
    None,
    Games(GamesState),
    Catalog(CatalogState),
    InstalledVersions(InstalledVersionsState),
    Instances(InstancesState),
    Mods(ModsState),
    Packs(PacksState),
    Saves(SavesState),
    Textures(TexturesState),
    Backups(BackupsState),
    Files(FilesState),
    Patches(PatchesState),
    Settings(SettingsState),
    Controls(ControlsState),
    Logs(LogsState),
    Activity(ActivityState),
    News(NewsState),
    Workshop(WorkshopState),
    Downloads(DownloadsState),
    ModProjects(ModProjectsState),
    Notice(NoticeState),
    Steam(SteamState),
    Gog(GogState),
}

#[derive(Clone, Debug)]
pub struct UiState {
    pub skin: Skin,
    pub font_key: u64,
    pub dark: bool,
    pub motion: bool,
    pub liquid_clear: bool,
    pub liquid_blur: i32,
    pub liquid_transparency: i32,
    pub liquid_highlight: i32,
    pub flow_speed: i32,
    pub flow_fade: i32,
    pub flow_colors: [u32; 4],

    pub screen_mode: ScreenMode,
    pub modal_kind: ModalKind,

    // Shared app chrome
    pub page_title: String,
    pub can_go_back: bool,
    pub rail_active_idx: u8,
    pub top_tabs: Vec<TopTabItem>,
    pub top_import_label: String,
    pub return_to_game_label: String,
    pub s_toast: String,
    pub s_cancel_common: String,
    pub s_close_common: String,
    pub active_search_key: String,

    // Home / .NET fields (Phase 1)
    pub storage_granted: bool,
    pub game_ready: bool,
    pub launch_blocked: bool,
    pub busy: bool,
    pub terraria_ready: bool,
    pub tml_ready: bool,
    pub runtime_ready: bool,
    pub can_prepare_assets: bool,
    pub show_missing_runtime_banner: bool,
    pub show_perf_conflict_banner: bool,
    pub is_downloading_dotnet: bool,
    pub needs_runtime_setup: bool,
    pub net10_supported: bool,
    pub net11_supported: bool,
    pub net10_installed: bool,
    pub net11_installed: bool,
    pub preferred_dotnet_major: u8,
    pub download_major: u8,
    pub download_progress: i32,
    pub enabled_mods_count: i32,
    pub total_mods_count: i32,
    pub active_downloads_count: i32,

    pub s_home_title: String,
    pub s_tab_dashboard: String,
    pub s_tab_overview: String,
    pub s_tab_news: String,
    pub s_storage_banner: String,
    pub s_storage_btn: String,
    pub s_missing_runtime_banner: String,
    pub s_missing_runtime_btn: String,
    pub s_perf_conflict_banner: String,
    pub s_perf_conflict_btn: String,
    pub s_setup_eyebrow: String,
    pub s_ready_badge: String,
    pub s_terraria_title: String,
    pub s_terraria_caption: String,
    pub s_tml_title: String,
    pub s_tml_caption: String,
    pub s_runtime_title: String,
    pub s_runtime_caption: String,
    pub s_quick_tools_header: String,
    pub s_customize_btn: String,
    pub quick_tools: Vec<QuickToolItem>,
    pub s_overview_title: String,
    pub s_overview_version: String,
    pub s_manage_btn: String,
    pub s_stat_mods_label: String,
    pub s_stat_controls_label: String,
    pub s_stat_tasks_label: String,
    pub s_dock_terraria_title: String,
    pub s_dock_terraria_sub: String,
    pub s_dock_tml_version: String,
    pub s_dock_instance_name: String,
    pub s_dock_play_label: String,
    pub s_error_banner: String,

    pub s_dl_status: String,
    pub s_dl_subtitle: String,
    pub s_dl_cancel: String,

    pub s_net_modal_title: String,
    pub s_net_modal_intro: String,
    pub s_net10_desc: String,
    pub s_net11_desc: String,
    pub s_net_badge_installed: String,
    pub s_net_badge_recommended: String,
    pub s_net_error: String,
    pub s_net_later: String,
    pub s_net_confirm_10: String,
    pub s_net_confirm_11: String,

    pub s_modal_title: String,
    pub s_modal_body: String,
    pub s_modal_btn_cancel: String,
    pub s_modal_btn_secondary: String,
    pub s_modal_btn_primary: String,

    // Phase 2 active page payload
    pub library: LibraryPayload,
}

impl Default for UiState {
    fn default() -> Self {
        Self {
            skin: Skin::Tml,
            font_key: 0,
            dark: true,
            motion: true,
            liquid_clear: true,
            liquid_blur: 18,
            liquid_transparency: 48,
            liquid_highlight: 65,
            flow_speed: 100,
            flow_fade: 0,
            flow_colors: [0; 4],
            screen_mode: ScreenMode::Home,
            modal_kind: ModalKind::None,
            page_title: "Home".into(),
            can_go_back: false,
            rail_active_idx: 0,
            top_tabs: Vec::new(),
            top_import_label: String::new(),
            return_to_game_label: String::new(),
            s_toast: String::new(),
            s_cancel_common: "Cancel".into(),
            s_close_common: "Close".into(),
            active_search_key: String::new(),
            storage_granted: true,
            game_ready: false,
            launch_blocked: false,
            busy: false,
            terraria_ready: false,
            tml_ready: false,
            runtime_ready: false,
            can_prepare_assets: false,
            show_missing_runtime_banner: false,
            show_perf_conflict_banner: false,
            is_downloading_dotnet: false,
            needs_runtime_setup: false,
            net10_supported: true,
            net11_supported: true,
            net10_installed: false,
            net11_installed: false,
            preferred_dotnet_major: 10,
            download_major: 10,
            download_progress: -1,
            enabled_mods_count: 0,
            total_mods_count: 0,
            active_downloads_count: 0,
            s_home_title: "Home".into(),
            s_tab_dashboard: "Dashboard".into(),
            s_tab_overview: "Overview".into(),
            s_tab_news: "News".into(),
            s_storage_banner: String::new(),
            s_storage_btn: String::new(),
            s_missing_runtime_banner: String::new(),
            s_missing_runtime_btn: String::new(),
            s_perf_conflict_banner: String::new(),
            s_perf_conflict_btn: String::new(),
            s_setup_eyebrow: "Game Setup".into(),
            s_ready_badge: "0 / 3".into(),
            s_terraria_title: "Terraria".into(),
            s_terraria_caption: String::new(),
            s_tml_title: "tModLoader".into(),
            s_tml_caption: String::new(),
            s_runtime_title: "Runtime".into(),
            s_runtime_caption: String::new(),
            s_quick_tools_header: "Quick Tools".into(),
            s_customize_btn: "Customize".into(),
            quick_tools: Vec::new(),
            s_overview_title: "Overview".into(),
            s_overview_version: String::new(),
            s_manage_btn: "Manage".into(),
            s_stat_mods_label: "Enabled Mods".into(),
            s_stat_controls_label: "Controls".into(),
            s_stat_tasks_label: "Downloads".into(),
            s_dock_terraria_title: "Terraria Assets".into(),
            s_dock_terraria_sub: String::new(),
            s_dock_tml_version: String::new(),
            s_dock_instance_name: "Default".into(),
            s_dock_play_label: "Launch".into(),
            s_error_banner: String::new(),
            s_dl_status: String::new(),
            s_dl_subtitle: String::new(),
            s_dl_cancel: "Cancel".into(),
            s_net_modal_title: "Download .NET Runtime".into(),
            s_net_modal_intro: String::new(),
            s_net10_desc: String::new(),
            s_net11_desc: String::new(),
            s_net_badge_installed: "Installed".into(),
            s_net_badge_recommended: "Recommended".into(),
            s_net_error: String::new(),
            s_net_later: "Later".into(),
            s_net_confirm_10: "Download .NET 10".into(),
            s_net_confirm_11: "Download .NET 11".into(),
            s_modal_title: String::new(),
            s_modal_body: String::new(),
            s_modal_btn_cancel: String::new(),
            s_modal_btn_secondary: String::new(),
            s_modal_btn_primary: String::new(),
            library: LibraryPayload::None,
        }
    }
}

struct BinReader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> BinReader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Self { data, pos: 0 }
    }
    fn read_u8(&mut self) -> Option<u8> {
        let v = *self.data.get(self.pos)?;
        self.pos += 1;
        Some(v)
    }
    fn read_bool(&mut self) -> Option<bool> {
        Some(self.read_u8()? != 0)
    }
    fn read_i32(&mut self) -> Option<i32> {
        let b: [u8; 4] = self.data.get(self.pos..self.pos + 4)?.try_into().ok()?;
        self.pos += 4;
        Some(i32::from_le_bytes(b))
    }
    fn read_u32(&mut self) -> Option<u32> {
        let b: [u8; 4] = self.data.get(self.pos..self.pos + 4)?.try_into().ok()?;
        self.pos += 4;
        Some(u32::from_le_bytes(b))
    }
    fn read_u64(&mut self) -> Option<u64> {
        let b: [u8; 8] = self.data.get(self.pos..self.pos + 8)?.try_into().ok()?;
        self.pos += 8;
        Some(u64::from_le_bytes(b))
    }
    fn read_f32(&mut self) -> Option<f32> {
        let b: [u8; 4] = self.data.get(self.pos..self.pos + 4)?.try_into().ok()?;
        self.pos += 4;
        Some(f32::from_le_bytes(b))
    }
    fn read_str(&mut self) -> Option<String> {
        let len = self.read_u32()? as usize;
        if len > 262_144 {
            return None;
        }
        let bytes = self.data.get(self.pos..self.pos + len)?;
        self.pos += len;
        Some(String::from_utf8_lossy(bytes).into_owned())
    }
}

fn decode_catalog(r: &mut BinReader<'_>) -> Option<CatalogState> {
    let title = r.read_str()?;
    let summary = r.read_str()?;
    let query = r.read_str()?;
    let channel = r.read_u8()?;
    let sort = r.read_u8()?;
    let source = r.read_u8()?;
    let loading = r.read_bool()?;
    let pinned = r.read_bool()?;
    let has_more = r.read_bool()?;
    let busy = r.read_bool()?;
    let error = r.read_str()?;
    let s_all = r.read_str()?;
    let s_stable = r.read_str()?;
    let s_preview = r.read_str()?;
    let s_sort_label = r.read_str()?;
    let s_source_label = r.read_str()?;
    let s_versions_btn = r.read_str()?;
    let s_import_zip = r.read_str()?;
    let s_search_hint = r.read_str()?;
    let s_load_more = r.read_str()?;
    let s_retry = r.read_str()?;
    let s_download_btn = r.read_str()?;
    let s_empty = r.read_str()?;
    let s_pinned_hint = r.read_str()?;
    let s_loading = r.read_str()?;
    let s_collapse_btn = r.read_str()?;
    let can_collapse = r.read_bool()?;
    let count = (r.read_u32()? as usize).min(512);
    let mut items = Vec::with_capacity(count);
    for _ in 0..count {
        items.push(ReleaseItem {
            id: r.read_str()?,
            tag: r.read_str()?,
            name: r.read_str()?,
            subtitle: r.read_str()?,
            badge: r.read_str()?,
            is_preview: r.read_bool()?,
            is_current: r.read_bool()?,
            confirm_msg: r.read_str()?,
            task_status: r.read_str()?,
            task_percent: r.read_i32()?,
        });
    }
    Some(CatalogState {
        title,
        summary,
        query,
        channel,
        sort,
        source,
        loading,
        pinned,
        has_more,
        busy,
        error,
        s_all,
        s_stable,
        s_preview,
        s_sort_label,
        s_source_label,
        s_versions_btn,
        s_import_zip,
        s_search_hint,
        s_load_more,
        s_retry,
        s_download_btn,
        s_empty,
        s_pinned_hint,
        s_loading,
        s_collapse_btn,
        can_collapse,
        items,
    })
}

fn decode_patches(r: &mut BinReader<'_>) -> Option<PatchesState> {
    let scope = r.read_u8()?;
    let s_tab_game = r.read_str()?;
    let s_tab_mod = r.read_str()?;
    let s_import_patch = r.read_str()?;
    let s_settings_btn = r.read_str()?;
    let s_footer_note = r.read_str()?;
    let s_empty_title = r.read_str()?;
    let s_empty_desc = r.read_str()?;
    let count = (r.read_u32()? as usize).min(256);
    let mut items = Vec::with_capacity(count);
    for _ in 0..count {
        items.push(PatchItem {
            id: r.read_str()?,
            title: r.read_str()?,
            description: r.read_str()?,
            meta_line: r.read_str()?,
            status_badge: r.read_str()?,
            enabled: r.read_bool()?,
            required: r.read_bool()?,
            thumb_id: r.read_u64()?,
        });
    }
    Some(PatchesState {
        scope,
        s_tab_game,
        s_tab_mod,
        s_import_patch,
        s_settings_btn,
        s_footer_note,
        s_empty_title,
        s_empty_desc,
        items,
    })
}

fn decode_setting_chips(r: &mut BinReader<'_>) -> Option<Vec<SettingChip>> {
    let n = (r.read_u32()? as usize).min(64);
    let mut out = Vec::with_capacity(n);
    for _ in 0..n {
        out.push(SettingChip {
            label: r.read_str()?,
            action: r.read_str()?,
            selected: r.read_bool()?,
            enabled: r.read_bool()?,
            progress: r.read_i32()?,
        });
    }
    Some(out)
}

fn decode_settings(r: &mut BinReader<'_>) -> Option<SettingsState> {
    let standalone = r.read_bool()?;
    let search_query = r.read_str()?;
    let s_search_hint = r.read_str()?;
    let cat_n = (r.read_u32()? as usize).min(32);
    let mut categories = Vec::with_capacity(cat_n);
    for _ in 0..cat_n {
        categories.push(SettingCategory {
            id: r.read_str()?,
            label: r.read_str()?,
            icon: r.read_u8()?,
            badge: r.read_str()?,
            selected: r.read_bool()?,
        });
    }
    let has_patches = r.read_bool()?;
    let embedded_patches = if has_patches {
        Some(decode_patches(r)?)
    } else {
        None
    };
    let panel_n = (r.read_u32()? as usize).min(64);
    let mut panels = Vec::with_capacity(panel_n);
    for _ in 0..panel_n {
        let title = r.read_str()?;
        let subtitle = r.read_str()?;
        let collapsible = r.read_bool()?;
        let expanded = r.read_bool()?;
        let expand_action = r.read_str()?;
        let has_master_toggle = r.read_bool()?;
        let master_checked = r.read_bool()?;
        let master_label = r.read_str()?;
        let master_action = r.read_str()?;
        let block_n = (r.read_u32()? as usize).min(256);
        let mut blocks = Vec::with_capacity(block_n);
        for _ in 0..block_n {
            let tag = r.read_u8()?;
            let block = match tag {
                0 => SettingBlock::Banner {
                    text: r.read_str()?,
                    tone: r.read_u8()?,
                    btn_label: r.read_str()?,
                    btn_action: r.read_str()?,
                },
                1 => {
                    let title = r.read_str()?;
                    let detail = r.read_str()?;
                    let icon = r.read_u8()?;
                    let badge = r.read_str()?;
                    let bn = (r.read_u32()? as usize).min(16);
                    let mut buttons = Vec::with_capacity(bn);
                    for _ in 0..bn {
                        buttons.push(SettingBtn {
                            label: r.read_str()?,
                            action: r.read_str()?,
                            style: r.read_u8()?,
                            enabled: r.read_bool()?,
                        });
                    }
                    SettingBlock::ActionRow { title, detail, icon, badge, buttons }
                }
                2 => SettingBlock::ToggleRow {
                    title: r.read_str()?,
                    detail: r.read_str()?,
                    checked: r.read_bool()?,
                    enabled: r.read_bool()?,
                    action: r.read_str()?,
                    warning: r.read_str()?,
                },
                3 => SettingBlock::ChipsRow {
                    title: r.read_str()?,
                    detail: r.read_str()?,
                    warning: r.read_str()?,
                    chips: decode_setting_chips(r)?,
                },
                4 => {
                    let cols_wide = r.read_u8()?;
                    let cn = (r.read_u32()? as usize).min(16);
                    let mut cards = Vec::with_capacity(cn);
                    for _ in 0..cn {
                        cards.push(SettingOptionCard {
                            title: r.read_str()?,
                            tag: r.read_str()?,
                            summary: r.read_str()?,
                            selected: r.read_bool()?,
                            highlighted_tag: r.read_bool()?,
                            action: r.read_str()?,
                        });
                    }
                    SettingBlock::OptionCards { cols_wide, cards }
                }
                5 => {
                    let mn = (r.read_u32()? as usize).min(12);
                    let mut metrics = Vec::with_capacity(mn);
                    for _ in 0..mn {
                        metrics.push(SettingMetric {
                            label: r.read_str()?,
                            level: r.read_u8()?,
                            warn_high: r.read_bool()?,
                        });
                    }
                    SettingBlock::MeterBar {
                        metrics,
                        toggle_label: r.read_str()?,
                        toggle_action: r.read_str()?,
                    }
                }
                6 => {
                    let pn = (r.read_u32()? as usize).min(32);
                    let mut pairs = Vec::with_capacity(pn);
                    for _ in 0..pn {
                        pairs.push((r.read_str()?, r.read_str()?));
                    }
                    SettingBlock::KeyValueGrid { pairs }
                }
                7 => SettingBlock::SliderBlock {
                    id: r.read_u32()?,
                    title: r.read_str()?,
                    detail: r.read_str()?,
                    value: r.read_i32()?,
                    min: r.read_i32()?,
                    max: r.read_i32()?,
                    step: r.read_i32()?.max(1),
                    value_text: r.read_str()?,
                    unit: r.read_str()?,
                    action_prefix: r.read_str()?,
                    edit_action: r.read_str()?,
                    presets: decode_setting_chips(r)?,
                    warning: r.read_str()?,
                },
                8 => SettingBlock::RamBar {
                    used_pct: r.read_f32()?.clamp(0.0, 1.0),
                    alloc_pct: r.read_f32()?.clamp(0.0, 1.0),
                    over_avail: r.read_bool()?,
                    left_text: r.read_str()?,
                    right_text: r.read_str()?,
                },
                9 => SettingBlock::HeroHeader {
                    icon: r.read_u8()?,
                    thumb_id: r.read_u64()?,
                    title: r.read_str()?,
                    subtitle: r.read_str()?,
                    badge: r.read_str()?,
                },
                _ => SettingBlock::Divider { label: r.read_str()? },
            };
            blocks.push(block);
        }
        panels.push(SettingPanel {
            title,
            subtitle,
            collapsible,
            expanded,
            expand_action,
            has_master_toggle,
            master_checked,
            master_label,
            master_action,
            blocks,
        });
    }
    Some(SettingsState {
        standalone,
        search_query,
        s_search_hint,
        categories,
        embedded_patches,
        panels,
    })
}

impl UiState {
    pub fn decode(bytes: &[u8]) -> Option<Self> {
        let mut r = BinReader::new(bytes);
        let version = r.read_u8()?;
        if version != 8 {
            return None;
        }

        let mut st = UiState::default();
        st.font_key = r.read_u64()?;
        st.skin = match r.read_u8()? {
            1 => Skin::Tml,
            2 => Skin::Default,
            3 => Skin::Aero,
            4 => Skin::Abyss,
            _ => Skin::Liquid,
        };
        st.dark = r.read_bool()?;
        st.motion = r.read_bool()?;
        st.liquid_clear = r.read_bool()?;
        st.liquid_blur = r.read_i32()?.clamp(0, 32);
        st.liquid_transparency = r.read_i32()?.clamp(0, 100);
        st.liquid_highlight = r.read_i32()?.clamp(0, 100);
        st.flow_speed = r.read_i32()?.clamp(0, 200);
        st.flow_fade = r.read_i32()?.clamp(0, 100);
        st.flow_colors = [r.read_u32()?, r.read_u32()?, r.read_u32()?, r.read_u32()?];

        st.screen_mode = match r.read_u8()? {
            1 => ScreenMode::DotnetDownload,
            2 => ScreenMode::Games,
            3 => ScreenMode::Versions,
            4 => ScreenMode::InstalledVersions,
            5 => ScreenMode::Instances,
            6 => ScreenMode::ManageMods,
            7 => ScreenMode::Packs,
            8 => ScreenMode::Players,
            9 => ScreenMode::Worlds,
            10 => ScreenMode::Textures,
            11 => ScreenMode::Backups,
            12 => ScreenMode::Files,
            13 => ScreenMode::Patches,
            14 => ScreenMode::Settings,
            15 => ScreenMode::Controls,
            16 => ScreenMode::Logs,
            17 => ScreenMode::Activity,
            18 => ScreenMode::News,
            19 => ScreenMode::Workshop,
            20 => ScreenMode::Downloads,
            21 => ScreenMode::ModProjects,
            22 => ScreenMode::Notice,
            23 => ScreenMode::Steam,
            24 => ScreenMode::Gog,
            _ => ScreenMode::Home,
        };
        st.modal_kind = match r.read_u8()? {
            1 => ModalKind::DotnetSetup,
            2 => ModalKind::PerfFixesConflict,
            3 => ModalKind::LowRamWarning,
            4 => ModalKind::LaunchError,
            5 => ModalKind::RuntimeCheck,
            6 => ModalKind::ExitConfirm,
            7 => ModalKind::Help,
            8 => ModalKind::CrashReport,
            9 => ModalKind::MissingDepInstall,
            _ => ModalKind::None,
        };

        // Shared App Chrome
        st.page_title = r.read_str()?;
        st.can_go_back = r.read_bool()?;
        st.rail_active_idx = r.read_u8()?.min(5);
        let tab_count = (r.read_u8()? as usize).min(6);
        st.top_tabs = Vec::with_capacity(tab_count);
        for _ in 0..tab_count {
            st.top_tabs.push(TopTabItem {
                action: r.read_str()?,
                label: r.read_str()?,
                selected: r.read_bool()?,
            });
        }
        st.top_import_label = r.read_str()?;
        st.return_to_game_label = r.read_str()?;
        st.s_toast = r.read_str()?;
        st.s_cancel_common = r.read_str()?;
        st.s_close_common = r.read_str()?;
        st.active_search_key = r.read_str()?;

        // Modal payload (shared across screens)
        st.busy = r.read_bool()?;
        st.net10_supported = r.read_bool()?;
        st.net11_supported = r.read_bool()?;
        st.net10_installed = r.read_bool()?;
        st.net11_installed = r.read_bool()?;
        st.preferred_dotnet_major = r.read_u8()?;
        st.download_major = r.read_u8()?;
        st.download_progress = r.read_i32()?;

        if st.modal_kind == ModalKind::DotnetSetup {
            st.s_net_modal_title = r.read_str()?;
            st.s_net_modal_intro = r.read_str()?;
            st.s_net10_desc = r.read_str()?;
            st.s_net11_desc = r.read_str()?;
            st.s_net_badge_installed = r.read_str()?;
            st.s_net_badge_recommended = r.read_str()?;
            st.s_net_error = r.read_str()?;
            st.s_net_later = r.read_str()?;
            st.s_net_confirm_10 = r.read_str()?;
            st.s_net_confirm_11 = r.read_str()?;
        } else if st.modal_kind != ModalKind::None {
            st.s_modal_title = r.read_str()?;
            st.s_modal_body = r.read_str()?;
            st.s_modal_btn_cancel = r.read_str()?;
            st.s_modal_btn_secondary = r.read_str()?;
            st.s_modal_btn_primary = r.read_str()?;
        }

        // Screen-specific payload
        match st.screen_mode {
            ScreenMode::DotnetDownload => {
                st.s_dl_status = r.read_str()?;
                st.s_dl_subtitle = r.read_str()?;
                st.s_dl_cancel = r.read_str()?;
            }
            ScreenMode::Home => {
                st.storage_granted = r.read_bool()?;
                st.game_ready = r.read_bool()?;
                st.launch_blocked = r.read_bool()?;
                st.terraria_ready = r.read_bool()?;
                st.tml_ready = r.read_bool()?;
                st.runtime_ready = r.read_bool()?;
                st.can_prepare_assets = r.read_bool()?;
                st.show_missing_runtime_banner = r.read_bool()?;
                st.show_perf_conflict_banner = r.read_bool()?;
                st.is_downloading_dotnet = r.read_bool()?;
                st.needs_runtime_setup = r.read_bool()?;
                st.enabled_mods_count = r.read_i32()?;
                st.total_mods_count = r.read_i32()?;
                st.active_downloads_count = r.read_i32()?;

                st.s_home_title = st.page_title.clone();
                st.s_tab_dashboard = r.read_str()?;
                st.s_tab_overview = r.read_str()?;
                st.s_tab_news = r.read_str()?;
                st.s_storage_banner = r.read_str()?;
                st.s_storage_btn = r.read_str()?;
                st.s_missing_runtime_banner = r.read_str()?;
                st.s_missing_runtime_btn = r.read_str()?;
                st.s_perf_conflict_banner = r.read_str()?;
                st.s_perf_conflict_btn = r.read_str()?;
                st.s_setup_eyebrow = r.read_str()?;
                st.s_ready_badge = r.read_str()?;
                st.s_terraria_title = r.read_str()?;
                st.s_terraria_caption = r.read_str()?;
                st.s_tml_title = r.read_str()?;
                st.s_tml_caption = r.read_str()?;
                st.s_runtime_title = r.read_str()?;
                st.s_runtime_caption = r.read_str()?;
                st.s_quick_tools_header = r.read_str()?;
                st.s_customize_btn = r.read_str()?;

                let tc = (r.read_u8()? as usize).min(8);
                st.quick_tools = Vec::with_capacity(tc);
                for _ in 0..tc {
                    st.quick_tools.push(QuickToolItem {
                        id: r.read_str()?,
                        icon: r.read_u8()?,
                        title: r.read_str()?,
                        subtitle: r.read_str()?,
                    });
                }

                st.s_overview_title = r.read_str()?;
                st.s_overview_version = r.read_str()?;
                st.s_manage_btn = r.read_str()?;
                st.s_stat_mods_label = r.read_str()?;
                st.s_stat_controls_label = r.read_str()?;
                st.s_stat_tasks_label = r.read_str()?;
                st.s_dock_terraria_title = r.read_str()?;
                st.s_dock_terraria_sub = r.read_str()?;
                st.s_dock_tml_version = r.read_str()?;
                st.s_dock_instance_name = r.read_str()?;
                st.s_dock_play_label = r.read_str()?;
                st.s_error_banner = r.read_str()?;
            }
            ScreenMode::Games => {
                let game_tab = r.read_u8()?;
                let catalog_expanded = r.read_bool()?;
                let ec = (r.read_u8()? as usize).min(6);
                let mut editions = Vec::with_capacity(ec);
                for _ in 0..ec {
                    editions.push(EditionCard {
                        source_id: r.read_str()?,
                        label: r.read_str()?,
                        version_pill: r.read_str()?,
                        manage_label: r.read_str()?,
                        manage_enabled: r.read_bool()?,
                        primary_label: r.read_str()?,
                        primary_enabled: r.read_bool()?,
                        secondary_label: r.read_str()?,
                        secondary_enabled: r.read_bool()?,
                        is_android: r.read_bool()?,
                        android_unlocked: r.read_bool()?,
                        accent_rgb: r.read_u32()?,
                        icon_id: r.read_u8()?,
                    });
                }
                let tml_panel_title = r.read_str()?;
                let tml_current_title = r.read_str()?;
                let tml_current_sub = r.read_str()?;
                let tml_has_installed = r.read_bool()?;
                let tml_can_switch = r.read_bool()?;
                let tml_switch_label = r.read_str()?;
                let tml_manage_label = r.read_str()?;
                let tml_releases_title = r.read_str()?;
                let tml_expand_label = r.read_str()?;
                let catalog = if catalog_expanded {
                    decode_catalog(&mut r)?
                } else {
                    CatalogState::default()
                };
                st.library = LibraryPayload::Games(GamesState {
                    game_tab,
                    catalog_expanded,
                    editions,
                    tml_panel_title,
                    tml_current_title,
                    tml_current_sub,
                    tml_has_installed,
                    tml_can_switch,
                    tml_switch_label,
                    tml_manage_label,
                    tml_releases_title,
                    tml_expand_label,
                    catalog,
                });
            }
            ScreenMode::Versions => {
                st.library = LibraryPayload::Catalog(decode_catalog(&mut r)?);
            }
            ScreenMode::InstalledVersions => {
                let ready = r.read_bool()?;
                let s_releases_btn = r.read_str()?;
                let s_import_zip = r.read_str()?;
                let s_empty = r.read_str()?;
                let s_set_active = r.read_str()?;
                let s_active_lbl = r.read_str()?;
                let s_uninstall = r.read_str()?;
                let count = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(InstalledVersionItem {
                        id: r.read_str()?,
                        version: r.read_str()?,
                        subtitle: r.read_str()?,
                        active: r.read_bool()?,
                        available: r.read_bool()?,
                        confirm_title: r.read_str()?,
                        confirm_msg: r.read_str()?,
                    });
                }
                st.library = LibraryPayload::InstalledVersions(InstalledVersionsState {
                    ready,
                    s_releases_btn,
                    s_import_zip,
                    s_empty,
                    s_set_active,
                    s_active_lbl,
                    s_uninstall,
                    items,
                });
            }
            ScreenMode::Instances => {
                let ready = r.read_bool()?;
                let s_create_btn = r.read_str()?;
                let s_backups_btn = r.read_str()?;
                let s_switch = r.read_str()?;
                let s_rename = r.read_str()?;
                let s_archive = r.read_str()?;
                let s_unarchive = r.read_str()?;
                let s_delete = r.read_str()?;
                let s_continue_delete = r.read_str()?;
                let s_delete_msg = r.read_str()?;
                let count = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(InstanceItem {
                        id: r.read_str()?,
                        title: r.read_str()?,
                        detail: r.read_str()?,
                        active: r.read_bool()?,
                        archived: r.read_bool()?,
                        deleting: r.read_bool()?,
                        is_default: r.read_bool()?,
                    });
                }
                st.library = LibraryPayload::Instances(InstancesState {
                    ready,
                    s_create_btn,
                    s_backups_btn,
                    s_switch,
                    s_rename,
                    s_archive,
                    s_unarchive,
                    s_delete,
                    s_continue_delete,
                    s_delete_msg,
                    items,
                });
            }
            ScreenMode::ManageMods => {
                let ready = r.read_bool()?;
                let checking_updates = r.read_bool()?;
                let can_update = r.read_bool()?;
                let can_manage = r.read_bool()?;
                let has_pending_updates = r.read_bool()?;
                let update_count = r.read_i32()?;
                let compact_mode = r.read_bool()?;
                let query = r.read_str()?;
                let filter = r.read_u8()?;
                let sort = r.read_u8()?;
                let s_tab_mods = r.read_str()?;
                let s_tab_resources = r.read_str()?;
                let s_search_hint = r.read_str()?;
                let s_filter_all = r.read_str()?;
                let s_filter_on = r.read_str()?;
                let s_filter_off = r.read_str()?;
                let s_filter_updates = r.read_str()?;
                let s_sort_label = r.read_str()?;
                let s_update_btn = r.read_str()?;
                let s_enable_all = r.read_str()?;
                let s_disable_all = r.read_str()?;
                let s_view_toggle = r.read_str()?;
                let s_empty_title = r.read_str()?;
                let s_empty_desc = r.read_str()?;
                let s_reset_filter = r.read_str()?;
                let s_config_btn = r.read_str()?;
                let s_enable_all_msg = r.read_str()?;
                let s_disable_all_msg = r.read_str()?;
                let total_mods_unfiltered = r.read_i32()?;
                let count = (r.read_u32()? as usize).min(1024);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(ModItem {
                        id: r.read_str()?,
                        title: r.read_str()?,
                        meta: r.read_str()?,
                        size_str: r.read_str()?,
                        update_badge: r.read_str()?,
                        error: r.read_str()?,
                        builtin: r.read_bool()?,
                        enabled: r.read_bool()?,
                        thumb_id: r.read_u64()?,
                    });
                }
                st.library = LibraryPayload::Mods(ModsState {
                    ready,
                    checking_updates,
                    can_update,
                    can_manage,
                    has_pending_updates,
                    update_count,
                    compact_mode,
                    query,
                    filter,
                    sort,
                    s_tab_mods,
                    s_tab_resources,
                    s_search_hint,
                    s_filter_all,
                    s_filter_on,
                    s_filter_off,
                    s_filter_updates,
                    s_sort_label,
                    s_update_btn,
                    s_enable_all,
                    s_disable_all,
                    s_view_toggle,
                    s_empty_title,
                    s_empty_desc,
                    s_reset_filter,
                    s_config_btn,
                    s_enable_all_msg,
                    s_disable_all_msg,
                    total_mods_unfiltered,
                    items,
                });
            }
            ScreenMode::Packs => {
                let ready = r.read_bool()?;
                let can_share_current = r.read_bool()?;
                let query = r.read_str()?;
                let sort = r.read_u8()?;
                let header_title = r.read_str()?;
                let header_sub = r.read_str()?;
                let s_search_hint = r.read_str()?;
                let s_sort_label = r.read_str()?;
                let s_save_pack = r.read_str()?;
                let s_share_current = r.read_str()?;
                let s_import_code = r.read_str()?;
                let s_import_json = r.read_str()?;
                let s_apply = r.read_str()?;
                let s_share = r.read_str()?;
                let s_export = r.read_str()?;
                let s_details = r.read_str()?;
                let s_delete = r.read_str()?;
                let s_empty_title = r.read_str()?;
                let s_empty_desc = r.read_str()?;
                let s_apply_msg = r.read_str()?;
                let s_delete_msg = r.read_str()?;
                let count = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(PackItem {
                        name: r.read_str()?,
                        subtitle: r.read_str()?,
                        mod_count: r.read_i32()?,
                        mods_preview: r.read_str()?,
                    });
                }
                st.library = LibraryPayload::Packs(PacksState {
                    ready,
                    can_share_current,
                    query,
                    sort,
                    header_title,
                    header_sub,
                    s_search_hint,
                    s_sort_label,
                    s_save_pack,
                    s_share_current,
                    s_import_code,
                    s_import_json,
                    s_apply,
                    s_share,
                    s_export,
                    s_details,
                    s_delete,
                    s_empty_title,
                    s_empty_desc,
                    s_apply_msg,
                    s_delete_msg,
                    items,
                });
            }
            ScreenMode::Players | ScreenMode::Worlds => {
                let mut saves = SavesState {
                    is_player: r.read_bool()?, editable: r.read_bool()?, status: r.read_str()?,
                    error: r.read_bool()?, loading: r.read_bool()?, inline_hint: r.read_bool()?,
                    draft: r.read_str()?, ..Default::default()
                };
                let labels = r.read_u32()?;
                if !(79..=96).contains(&labels) { return None; }
                for _ in 0..labels { saves.labels.push(r.read_str()?); }
                for id in &mut saves.art { *id = r.read_u64()?; }
                saves.expanded = r.read_str()?;
                saves.map_path = r.read_str()?;
                saves.map_size = (r.read_u32()?, r.read_u32()?);
                saves.cached = r.read_bool()?;
                saves.catalog = r.read_bool()?;
                saves.spawn = (r.read_f32()?, r.read_f32()?);
                saves.group = r.read_i32()?;
                saves.horizontal = r.read_bool()?;
                saves.partial = r.read_bool()?;
                let count = r.read_u32()?;
                if count > 1024 { return None; }
                for _ in 0..count {
                    saves.contents.push(StoredItem {
                        slot: r.read_i32()?, sprite: r.read_u64()?, stack: r.read_i32()?, favorite: r.read_bool()?,
                        name: r.read_str()?, section: r.read_str()?, location: r.read_str()?, tip: r.read_str()?,
                        source: r.read_str()?, prefix: r.read_str()?, bonus: r.read_str()?,
                        item_id: r.read_i32()?, defense: r.read_i32()?, wing: r.read_bool()?,
                        hidden: r.read_bool()?, pending: r.read_bool()?, frames: r.read_i32()?,
                    });
                }
                let count = r.read_u32()?;
                if count > 10000 { return None; }
                for _ in 0..count {
                    let mut item = SaveItem {
                        file: r.read_str()?, name: r.read_str()?, selected: r.read_bool()?,
                        favorite: r.read_bool()?, readable: r.read_bool()?, can_rename: r.read_bool()?,
                        partial: r.read_bool()?, snapshot: r.read_bool()?, drawn_wing: r.read_bool()?,
                        female: r.read_bool()?, special: r.read_bool()?, wings: [(r.read_i32()?, r.read_u64()?), (r.read_i32()?, r.read_u64()?)],
                        difficulty: r.read_str()?,
                        duration_or_size: r.read_str()?, hp_or_date: r.read_str()?, mp_or_seed: r.read_str()?,
                        dimensions: r.read_str()?, sprite: r.read_u64()?, ..Default::default()
                    };
                    for id in &mut item.layers { *id = r.read_u64()?; }
                    for color in &mut item.colors { *color = r.read_u32()?; }
                    saves.items.push(item);
                }
                st.library = LibraryPayload::Saves(saves);
            }
            ScreenMode::Textures => {
                let ready = r.read_bool()?;
                let loading = r.read_bool()?;
                let query = r.read_str()?;
                let error = r.read_str()?;
                let s_tab_mods = r.read_str()?;
                let s_tab_resources = r.read_str()?;
                let s_search_hint = r.read_str()?;
                let s_import_btn = r.read_str()?;
                let s_refresh = r.read_str()?;
                let s_empty = r.read_str()?;
                let s_in_game_lbl = r.read_str()?;
                let s_details = r.read_str()?;
                let s_delete = r.read_str()?;
                let s_delete_msg = r.read_str()?;
                let s_invalid_manifest = r.read_str()?;
                let count = (r.read_u32()? as usize).min(512);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(TextureItem {
                        file: r.read_str()?,
                        title: r.read_str()?,
                        summary: r.read_str()?,
                        description: r.read_str()?,
                        archived: r.read_bool()?,
                        valid: r.read_bool()?,
                        thumb_id: r.read_u64()?,
                    });
                }
                st.library = LibraryPayload::Textures(TexturesState {
                    ready,
                    loading,
                    query,
                    error,
                    s_tab_mods,
                    s_tab_resources,
                    s_search_hint,
                    s_import_btn,
                    s_refresh,
                    s_empty,
                    s_in_game_lbl,
                    s_details,
                    s_delete,
                    s_delete_msg,
                    s_invalid_manifest,
                    items,
                });
            }
            ScreenMode::Backups => {
                let ready = r.read_bool()?;
                let loading = r.read_bool()?;
                let error = r.read_str()?;
                let s_create = r.read_str()?;
                let s_import = r.read_str()?;
                let s_refresh = r.read_str()?;
                let s_empty = r.read_str()?;
                let s_restore = r.read_str()?;
                let s_export = r.read_str()?;
                let s_delete = r.read_str()?;
                let s_restore_msg = r.read_str()?;
                let s_delete_msg = r.read_str()?;
                let count = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(BackupItem {
                        id: r.read_str()?,
                        title: r.read_str()?,
                        size_str: r.read_str()?,
                    });
                }
                st.library = LibraryPayload::Backups(BackupsState {
                    ready,
                    loading,
                    error,
                    s_create,
                    s_import,
                    s_refresh,
                    s_empty,
                    s_restore,
                    s_export,
                    s_delete,
                    s_restore_msg,
                    s_delete_msg,
                    items,
                });
            }
            ScreenMode::Files => {
                let count = (r.read_u32()? as usize).min(64);
                let mut items = Vec::with_capacity(count);
                for _ in 0..count {
                    items.push(ImportKindItem {
                        kind: r.read_str()?,
                        label: r.read_str()?,
                        enabled: r.read_bool()?,
                    });
                }
                st.library = LibraryPayload::Files(FilesState { items });
            }
            ScreenMode::Patches => {
                st.library = LibraryPayload::Patches(decode_patches(&mut r)?);
            }
            ScreenMode::Settings => {
                st.library = LibraryPayload::Settings(decode_settings(&mut r)?);
            }
            ScreenMode::Controls => {
                let busy = r.read_bool()?;
                let loading = r.read_bool()?;
                let error = r.read_str()?;
                let show_bg = r.read_bool()?;
                let bg_thumb_id = r.read_u64()?;
                let texture_source = r.read_u8()?;
                let can_pe = r.read_bool()?;
                let selected_id = r.read_str()?;
                let active_id = r.read_str()?;
                let selected_title = r.read_str()?;
                let selected_meta = r.read_str()?;
                let selected_desc = r.read_str()?;
                let selected_notes_full = r.read_str()?;
                let s_header = r.read_str()?;
                let s_new = r.read_str()?;
                let s_import = r.read_str()?;
                let s_apply = r.read_str()?;
                let s_applied = r.read_str()?;
                let s_export = r.read_str()?;
                let s_copy = r.read_str()?;
                let s_delete = r.read_str()?;
                let s_tex_label = r.read_str()?;
                let s_tex_drawn = r.read_str()?;
                let s_tex_calamity = r.read_str()?;
                let s_tex_pe = r.read_str()?;
                let s_bg_label = r.read_str()?;
                let s_notes_label = r.read_str()?;
                let s_hint = r.read_str()?;
                let s_empty = r.read_str()?;
                let s_refresh = r.read_str()?;
                let s_apply_confirm = r.read_str()?;
                let s_delete_confirm = r.read_str()?;
                let control_mode = r.read_u8()?;
                let s_mode_label = r.read_str()?;
                let s_mode_mobile = r.read_str()?;
                let s_mode_ral = r.read_str()?;
                let s_mode_pc = r.read_str()?;
                let s_pc_canvas_hint = r.read_str()?;
                let pn = (r.read_u32()? as usize).min(256);
                let mut packs = Vec::with_capacity(pn);
                for _ in 0..pn {
                    packs.push(ControlPackItem {
                        id: r.read_str()?,
                        name: r.read_str()?,
                        active: r.read_bool()?,
                        selected: r.read_bool()?,
                    });
                }
                let nn = (r.read_u32()? as usize).min(128);
                let mut nodes = Vec::with_capacity(nn);
                for _ in 0..nn {
                    nodes.push(ControlCanvasNode {
                        x: r.read_f32()?,
                        y: r.read_f32()?,
                        w: r.read_f32()?,
                        h: r.read_f32()?,
                        kind: r.read_u8()?,
                        is_rect: r.read_bool()?,
                        label: r.read_str()?,
                        bg_argb: r.read_u32()?,
                        stroke_argb: r.read_u32()?,
                        opacity: r.read_f32()?,
                        knob_ratio: r.read_f32()?,
                        thumb_id: r.read_u64()?,
                    });
                }
                st.library = LibraryPayload::Controls(ControlsState {
                    busy,
                    loading,
                    error,
                    show_bg,
                    bg_thumb_id,
                    texture_source,
                    can_pe,
                    selected_id,
                    active_id,
                    selected_title,
                    selected_meta,
                    selected_desc,
                    selected_notes_full,
                    s_header,
                    s_new,
                    s_import,
                    s_apply,
                    s_applied,
                    s_export,
                    s_copy,
                    s_delete,
                    s_tex_label,
                    s_tex_drawn,
                    s_tex_calamity,
                    s_tex_pe,
                    s_bg_label,
                    s_notes_label,
                    s_hint,
                    s_empty,
                    s_refresh,
                    s_apply_confirm,
                    s_delete_confirm,
                    control_mode,
                    s_mode_label,
                    s_mode_mobile,
                    s_mode_ral,
                    s_mode_pc,
                    s_pc_canvas_hint,
                    packs,
                    nodes,
                });
            }
            ScreenMode::Logs => {
                let loading = r.read_bool()?;
                let filter = r.read_u8()?;
                let s_refresh = r.read_str()?;
                let s_copy = r.read_str()?;
                let s_export_game = r.read_str()?;
                let s_share_crash = r.read_str()?;
                let s_export_launcher = r.read_str()?;
                let s_filter_all = r.read_str()?;
                let s_filter_err = r.read_str()?;
                let s_filter_warn = r.read_str()?;
                let s_filter_info = r.read_str()?;
                let s_empty = r.read_str()?;
                let ln = (r.read_u32()? as usize).min(1000);
                let mut lines = Vec::with_capacity(ln);
                for _ in 0..ln {
                    lines.push(LogLineItem {
                        level: r.read_u8()?,
                        text: r.read_str()?,
                    });
                }
                st.library = LibraryPayload::Logs(LogsState {
                    loading,
                    filter,
                    s_refresh,
                    s_copy,
                    s_export_game,
                    s_share_crash,
                    s_export_launcher,
                    s_filter_all,
                    s_filter_err,
                    s_filter_warn,
                    s_filter_info,
                    s_empty,
                    lines,
                });
            }
            ScreenMode::Activity => {
                let filter = r.read_u8()?;
                let s_filter_all = r.read_str()?;
                let s_filter_cfg = r.read_str()?;
                let s_filter_task = r.read_str()?;
                let s_filter_tip = r.read_str()?;
                let s_clear = r.read_str()?;
                let s_clear_title = r.read_str()?;
                let s_clear_msg = r.read_str()?;
                let s_clear_confirm = r.read_str()?;
                let s_session_badge = r.read_str()?;
                let s_empty_title = r.read_str()?;
                let s_empty_desc = r.read_str()?;
                let an = (r.read_u32()? as usize).min(128);
                let mut items = Vec::with_capacity(an);
                for _ in 0..an {
                    items.push(ActivityItem {
                        icon: r.read_u8()?,
                        text: r.read_str()?,
                        meta: r.read_str()?,
                    });
                }
                st.library = LibraryPayload::Activity(ActivityState {
                    filter,
                    s_filter_all,
                    s_filter_cfg,
                    s_filter_task,
                    s_filter_tip,
                    s_clear,
                    s_clear_title,
                    s_clear_msg,
                    s_clear_confirm,
                    s_session_badge,
                    s_empty_title,
                    s_empty_desc,
                    items,
                });
            }
            ScreenMode::News => {
                let loading = r.read_bool()?;
                let error_banner = r.read_str()?;
                let s_refresh = r.read_str()?;
                let s_empty = r.read_str()?;
                let nn = (r.read_u32()? as usize).min(128);
                let mut items = Vec::with_capacity(nn);
                for _ in 0..nn {
                    let title = r.read_str()?;
                    let meta = r.read_str()?;
                    let body = r.read_str()?;
                    let kn = (r.read_u32()? as usize).min(16);
                    let mut links = Vec::with_capacity(kn);
                    for _ in 0..kn {
                        links.push((r.read_str()?, r.read_str()?));
                    }
                    items.push(NewsItem { title, meta, body, links });
                }
                st.library = LibraryPayload::News(NewsState {
                    loading,
                    error_banner,
                    s_refresh,
                    s_empty,
                    items,
                });
            }
            ScreenMode::Workshop => {
                let is_mod = r.read_bool()?;
                let loading = r.read_bool()?;
                let has_more = r.read_bool()?;
                let filters_open = r.read_bool()?;
                let query = r.read_str()?;
                let count_text = r.read_str()?;
                let error = r.read_str()?;
                let s_search_hint = r.read_str()?;
                let s_filters_btn = r.read_str()?;
                let s_reset = r.read_str()?;
                let s_load_more = r.read_str()?;
                let s_retry = r.read_str()?;
                let s_loading = r.read_str()?;
                let s_empty_title = r.read_str()?;
                let s_empty_desc = r.read_str()?;
                let s_footer_note = r.read_str()?;
                let filter_chips = decode_setting_chips(&mut r)?;
                let n = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(n);
                for _ in 0..n {
                    items.push(WorkshopCardItem {
                        id: r.read_str()?,
                        title: r.read_str()?,
                        subtitle: r.read_str()?,
                        votes_badge: r.read_str()?,
                        comments_badge: r.read_str()?,
                        right_badge: r.read_str()?,
                        foot_meta: r.read_str()?,
                        install_label: r.read_str()?,
                        install_action: r.read_str()?,
                        install_state: r.read_u8()?,
                        install_enabled: r.read_bool()?,
                        banner_thumb_id: r.read_u64()?,
                        icon_thumb_id: r.read_u64()?,
                    });
                }
                st.library = LibraryPayload::Workshop(WorkshopState {
                    is_mod,
                    loading,
                    has_more,
                    filters_open,
                    query,
                    count_text,
                    error,
                    s_search_hint,
                    s_filters_btn,
                    s_reset,
                    s_load_more,
                    s_retry,
                    s_loading,
                    s_empty_title,
                    s_empty_desc,
                    s_footer_note,
                    filter_chips,
                    items,
                });
            }
            ScreenMode::Downloads => {
                let concurrent_limit = r.read_u8()?.clamp(1, 5);
                let has_history = r.read_bool()?;
                let s_title = r.read_str()?;
                let s_limit_label = r.read_str()?;
                let s_clear_all = r.read_str()?;
                let s_clear_msg = r.read_str()?;
                let s_empty_title = r.read_str()?;
                let s_browse_btn = r.read_str()?;
                let n = (r.read_u32()? as usize).min(256);
                let mut tasks = Vec::with_capacity(n);
                for _ in 0..n {
                    let id = r.read_u64()?;
                    let icon = r.read_u8()?;
                    let source = r.read_str()?;
                    let name = r.read_str()?;
                    let status_label = r.read_str()?;
                    let size_text = r.read_str()?;
                    let message = r.read_str()?;
                    let progress = r.read_i32()?;
                    let running = r.read_bool()?;
                    let failed = r.read_bool()?;
                    let completed = r.read_bool()?;
                    let bn = (r.read_u32()? as usize).min(12);
                    let mut buttons = Vec::with_capacity(bn);
                    for _ in 0..bn {
                        buttons.push(SettingBtn {
                            label: r.read_str()?,
                            action: r.read_str()?,
                            style: r.read_u8()?,
                            enabled: r.read_bool()?,
                        });
                    }
                    tasks.push(DownloadTaskItem {
                        id,
                        icon,
                        source,
                        name,
                        status_label,
                        size_text,
                        message,
                        progress,
                        running,
                        failed,
                        completed,
                        buttons,
                    });
                }
                st.library = LibraryPayload::Downloads(DownloadsState {
                    concurrent_limit,
                    has_history,
                    s_title,
                    s_limit_label,
                    s_clear_all,
                    s_clear_msg,
                    s_empty_title,
                    s_browse_btn,
                    tasks,
                });
            }
            ScreenMode::ModProjects => {
                let busy = r.read_bool()?;
                let has_legacy_session = r.read_bool()?;
                let error = r.read_str()?;
                let s_title = r.read_str()?;
                let s_subtitle = r.read_str()?;
                let s_new_btn = r.read_str()?;
                let s_import_btn = r.read_str()?;
                let s_extract_btn = r.read_str()?;
                let s_refresh = r.read_str()?;
                let s_empty = r.read_str()?;
                let s_legacy_btn = r.read_str()?;
                let s_loading = r.read_str()?;
                let n = (r.read_u32()? as usize).min(256);
                let mut items = Vec::with_capacity(n);
                for _ in 0..n {
                    items.push(ModProjectItem {
                        name: r.read_str()?,
                        path: r.read_str()?,
                        abs_path: r.read_str()?,
                        thumb_id: r.read_u64()?,
                    });
                }
                st.library = LibraryPayload::ModProjects(ModProjectsState {
                    busy,
                    has_legacy_session,
                    error,
                    s_title,
                    s_subtitle,
                    s_new_btn,
                    s_import_btn,
                    s_extract_btn,
                    s_refresh,
                    s_empty,
                    s_legacy_btn,
                    s_loading,
                    items,
                });
            }
            ScreenMode::Gog => st.library = LibraryPayload::Gog(GogState::decode(&mut r)?),
            ScreenMode::Steam => st.library = LibraryPayload::Steam(SteamState::decode(&mut r)?),
            ScreenMode::Notice => {
                let saving = r.read_bool()?;
                let failed = r.read_bool()?;
                let title = r.read_str()?;
                let error_msg = r.read_str()?;
                let s_exit_btn = r.read_str()?;
                let s_accept_btn = r.read_str()?;
                let n = (r.read_u32()? as usize).min(16);
                let mut sections = Vec::with_capacity(n);
                for _ in 0..n {
                    let heading = r.read_str()?;
                    let body = r.read_str()?;
                    let kn = (r.read_u32()? as usize).min(12);
                    let mut links = Vec::with_capacity(kn);
                    for _ in 0..kn {
                        links.push((r.read_str()?, r.read_str()?));
                    }
                    sections.push(NoticeSectionItem { heading, body, links });
                }
                st.library = LibraryPayload::Notice(NoticeState {
                    saving,
                    failed,
                    title,
                    error_msg,
                    s_exit_btn,
                    s_accept_btn,
                    sections,
                });
            }
        }

        Some(st)
    }
}

#[cfg(test)]
mod protocol_tests {
    use super::*;

    #[test]
    fn gog_decodes_both_phases_and_rejects_incomplete_payloads() {
        fn string(buf: &mut Vec<u8>, value: &str) {
            buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
            buf.extend_from_slice(value.as_bytes());
        }
        for ready in [false, true] {
            let mut buf = vec![8];
            buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
            buf.extend_from_slice(&[24, 0]);
            string(&mut buf, "GOG");
            buf.extend_from_slice(&[1, 1, 0]);
            for _ in 0..6 { string(&mut buf, ""); }
            buf.extend_from_slice(&[0; 11]);
            buf.extend_from_slice(&900i32.to_le_bytes());
            buf.extend_from_slice(&[ready as u8, 0, 0]);
            string(&mut buf, "");
            if ready {
                string(&mut buf, "account");
                string(&mut buf, "connected");
                buf.push(1);
                for _ in 0..5 { string(&mut buf, "label"); }
                buf.extend_from_slice(&1u32.to_le_bytes());
                string(&mut buf, "123");
                string(&mut buf, "1.4");
                buf.push(1);
            } else {
                string(&mut buf, "");
                for _ in 0..6 { string(&mut buf, "label"); }
            }
            let LibraryPayload::Gog(s) = UiState::decode(&buf).unwrap().library else { panic!() };
            assert_eq!(s.ready, ready);
            if ready { assert_eq!(s.installers[0].action, "gog.selectInstaller:123"); }
            else { assert_eq!(s.labels[1], "label GOG"); }
            buf.pop();
            assert!(UiState::decode(&buf).is_none());
        }
    }

    #[test]
    fn steam_payload_decodes_login_and_library_separately() {
        fn string(buf: &mut Vec<u8>, value: &str) {
            buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
            buf.extend_from_slice(value.as_bytes());
        }
        for ready in [false, true] {
            let mut buf = vec![8];
            buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
            buf.extend_from_slice(&[23, 0]);
            string(&mut buf, "Steam");
            buf.extend_from_slice(&[1, 1, 0]);
            for _ in 0..6 { string(&mut buf, ""); }
            buf.extend_from_slice(&[0; 11]);
            string(&mut buf, if ready { "ready" } else { "signedOut" });
            buf.extend_from_slice(&850i32.to_le_bytes());
            buf.extend_from_slice(&[0; 5]);
            string(&mut buf, "");
            string(&mut buf, "example");
            if ready {
                buf.extend_from_slice(&[1, 0, 0]);
                buf.extend_from_slice(&42u64.to_le_bytes());
                for text in ["Terraria", "description", "facts", "", ""] { string(&mut buf, text); }
            } else {
                string(&mut buf, "");
                buf.push(0);
                string(&mut buf, "example");
                buf.extend_from_slice(&6u32.to_le_bytes());
                string(&mut buf, "");
                buf.push(1);
                string(&mut buf, "report");
            }
            for _ in 0..if ready { 14 } else { 19 } { string(&mut buf, "label"); }
            let state = UiState::decode(&buf).expect("Steam page");
            let LibraryPayload::Steam(s) = state.library else { panic!("expected Steam") };
            assert_eq!(s.owned, ready);
            assert_eq!(s.password_len, if ready { 0 } else { 6 });
            assert_eq!(s.header, if ready { 42 } else { 0 });
            buf.pop();
            assert!(UiState::decode(&buf).is_none());
        }
    }

    #[test]
    fn save_pages_decode_favorites_layers_and_item_details() {
        fn string(buf: &mut Vec<u8>, value: &str) {
            buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
            buf.extend_from_slice(value.as_bytes());
        }
        for page in [8, 9] {
            let mut buf = vec![8];
            buf.extend_from_slice(&[0; 8 + 4 + 9 * 4]);
            buf.extend_from_slice(&[page, 0]);
            string(&mut buf, "Library");
            buf.extend_from_slice(&[1, 1, 0]);
            for _ in 0..6 { string(&mut buf, ""); }
            buf.extend_from_slice(&[0; 11]);
            buf.extend_from_slice(&[(page == 8) as u8, 1]);
            string(&mut buf, "");
            buf.push(0);
            buf.extend_from_slice(&[0, 1]);
            string(&mut buf, "draft");
            buf.extend_from_slice(&79u32.to_le_bytes());
            for _ in 0..79 { string(&mut buf, ""); }
            buf.extend_from_slice(&[0; 13 * 8]);
            string(&mut buf, "example");
            string(&mut buf, "map.rgba");
            buf.extend_from_slice(&[0; 4 * 4 + 4 + 4]);
            buf.extend_from_slice(&1u32.to_le_bytes());
            buf.extend_from_slice(&0i32.to_le_bytes());
            buf.extend_from_slice(&42u64.to_le_bytes());
            buf.extend_from_slice(&[0; 5]);
            for text in ["Item", "Armor", "Slot", "Tip", "Source", "Prefix", "Bonus"] { string(&mut buf, text); }
            buf.extend_from_slice(&[0; 15]);
            buf.extend_from_slice(&1u32.to_le_bytes());
            for text in ["example", "Name"] { string(&mut buf, text); }
            buf.extend_from_slice(&[0, 1, 1]);
            buf.extend_from_slice(&[0; 30]);
            for _ in 0..5 { string(&mut buf, ""); }
            buf.extend_from_slice(&[0; 27 * 8 + 7 * 4]);
            let state = UiState::decode(&buf).expect("save page");
            let LibraryPayload::Saves(saves) = state.library else { panic!("expected saves") };
            assert_eq!(saves.is_player, page == 8);
            assert!(saves.items[0].favorite && saves.items[0].readable);
            assert_eq!(saves.contents[0].sprite, 42);
            assert_eq!(saves.map_path, "map.rgba");
            assert_eq!(saves.contents[0].section, "Armor");
            assert_eq!(saves.draft, "draft");
            buf.pop();
            assert!(UiState::decode(&buf).is_none());
        }
    }

    #[test]
    fn versions_keep_the_font_key_and_each_download_status() {
        fn string(buf: &mut Vec<u8>, value: &str) {
            buf.extend_from_slice(&(value.len() as u32).to_le_bytes());
            buf.extend_from_slice(value.as_bytes());
        }
        let mut buf = vec![8];
        buf.extend_from_slice(&1234u64.to_le_bytes());
        buf.extend_from_slice(&[1, 1, 1, 1]); // Terraria, dark, motion, clear
        buf.extend_from_slice(&[0; 9 * 4]); // appearance parameters and four colors
        buf.extend_from_slice(&[3, 0]); // versions, no modal
        string(&mut buf, "tModLoader");
        buf.extend_from_slice(&[1, 1, 0]); // back, rail, tabs
        for _ in 0..6 { string(&mut buf, ""); }
        buf.extend_from_slice(&[0; 11]); // runtime flags, two versions and progress
        for text in ["Versions", "Two releases", ""] { string(&mut buf, text); }
        buf.extend_from_slice(&[0; 7]);
        for _ in 0..16 { string(&mut buf, ""); }
        buf.push(0);
        buf.extend_from_slice(&2u32.to_le_bytes());
        for (id, status, percent) in [("one", "45%", 45_i32), ("two", "", -1_i32)] {
            for text in [id, "v1", "release", "", ""] { string(&mut buf, text); }
            buf.extend_from_slice(&[0, 0]);
            string(&mut buf, "install");
            string(&mut buf, status);
            buf.extend_from_slice(&percent.to_le_bytes());
        }
        let state = UiState::decode(&buf).expect("valid catalog");
        assert_eq!(state.font_key, 1234);
        assert_eq!(state.skin, Skin::Tml);
        assert!(state.dark);
        let LibraryPayload::Catalog(cat) = state.library else { panic!("expected versions") };
        assert_eq!(cat.items[0].task_percent, 45);
        assert_eq!(cat.items[0].task_status, "45%");
        assert_eq!(cat.items[1].id, "two");
        assert!(cat.items[1].task_status.is_empty());
        assert_eq!(cat.items[1].task_percent, -1);
        buf.pop();
        assert!(UiState::decode(&buf).is_none());
    }
}
