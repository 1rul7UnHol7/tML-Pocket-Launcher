/**
 * tML Pocket Launcher — Interactive Visual Architecture Explorer
 * High-FPS SVG knowledge graph engine tailored for GitHub Pages.
 *
 * Performance & Liquid Glass guarantees:
 *  - Zero SVG <feDropShadow> filters (avoids per-frame offscreen blur rasterization)
 *  - rAF-coalesced GPU transform (translate3d + scale) during pan & zoom
 *  - Paint containment on canvas stage; lensing="off" on large canvas host
 *  - Full-screen immersive explorer with floating <liquid-glass> HUD & collapsible inspector
 */

const REPO_BASE = 'https://github.com/Infer2/tML-Pocket-Launcher';
const LANG_KEY = 'tml-pocket-launcher.website.language';

const UI_STRINGS = {
    en: {
        pageTitle: 'Architecture · tML Pocket Launcher',
        navHome: 'Home',
        navExplorer: 'Interactive Graph',
        navContracts: 'Boundary Contracts',
        navStorage: 'On-Device Layout',
        langSwitch: '简体中文',
        heroKicker: 'Visual Architecture · Live Map',
        heroTitlePre: 'Inside ',
        heroTitleEm: 'tML Pocket',
        heroLead:
            'Explore the entire repository interactively — from the offline React launcher, Android Kotlin services, native C++ JNI/CoreCLR host, C# managed adapters, SDL3/FNA3D renderer stack, BossEffects plugins, and build/verification scripts.',
        btnExplore: 'Explore Graph',
        btnFullscreen: 'Full Screen',
        btnExitFullscreen: 'Exit Full Screen',
        btnNativeFs: 'OS Fullscreen',
        btnInspector: 'Inspector',
        btnTour: 'Guided Tour',
        btnRepo: 'View docs/architecture.md',
        statLayers: 'Architectural Layers',
        statModules: 'Repo Modules Mapped',
        statViews: 'Interactive Graph Views',
        statContracts: 'Cross-Boundary Contracts',
        explorerKicker: 'Interactive Knowledge Graph',
        explorerTitle: 'Full Project & Pipeline Explorer',
        explorerDesc:
            'Open Full Screen to pan and zoom the entire repository smoothly with mouse wheel, search any module or file path, or switch into focused runtime pipelines.',
        viewFull: 'Full Project',
        viewSystem: 'Runtime Core',
        viewBoot: 'Boot Lifecycle',
        viewRender: 'Render & Plugins',
        viewMods: 'Stores & ModLoad',
        searchPlaceholder: 'Search nodes, files, scripts… (Enter to jump)',
        btnFit: 'Fit',
        btnReset: 'Reset',
        btnExport: 'Export SVG',
        btnCopyLink: 'Copy Link',
        copied: 'Copied!',
        allLayers: 'All Layers',
        edgeLabel: 'Edges:',
        hintNav: 'Drag to pan · Ctrl + Scroll (or Scroll in Full Screen) to zoom · Press F for Full Screen',
        hintFs: 'Drag to pan · Scroll to zoom · Click node to inspect · Press Esc to exit',
        inspectorEmptyTitle: 'Select a component',
        inspectorEmptyDesc:
            'Click any module in the graph to inspect its responsibilities, source files, runtime boundaries, and incoming/outgoing dependencies.',
        inspectorPaths: 'Repository Paths',
        inspectorContracts: 'Key Contracts & Invariants',
        inspectorInbound: 'Depends On / Incoming',
        inspectorOutbound: 'Calls / Outgoing',
        inspectorNone: 'None in this view',
        inspectorJump: 'Jump to node',
        tourBadge: 'Guided Walkthrough',
        tourPrev: 'Previous',
        tourNext: 'Next',
        tourFinish: 'Finish',
        tourClose: 'Exit Tour',
        contractsKicker: 'Cross-Boundary Invariants',
        contractsTitle: 'Runtime & ABI Contracts',
        contractsDesc:
            'These are the critical seams between Kotlin, C++ JNI, .NET CoreCLR, and external renderer APKs that static single-language analyzers miss.',
        storageKicker: 'Private App Filesystem',
        storageTitle: 'On-Device Storage & Transactional Safety',
        storageDesc:
            'App updates never overwrite imported game files. Every install and uninstall runs through staging and a durable transaction journal.',
        footerNote:
            'An independent community project licensed under GPL-3.0-only. Not affiliated with Re-Logic or the tModLoader team.',
        footerBack: 'Back to Home',
        footerDocs: 'Architecture Docs',
        footerIssues: 'Report an issue',
        footerLicense: 'License',
    },
    zh: {
        pageTitle: '架构图谱 · tML Pocket Launcher',
        navHome: '返回官网',
        navExplorer: '交互架构图',
        navContracts: '跨边界契约',
        navStorage: '设备存储布局',
        langSwitch: 'English',
        heroKicker: '可视化架构 · 完整项目图谱',
        heroTitlePre: '深入 ',
        heroTitleEm: 'tML Pocket 架构',
        heroLead:
            '交互式探索整个仓库架构——涵盖离线 React 启动器界面、Android Kotlin 服务、原生 C++ JNI/CoreCLR 宿主、C# 托管适配层、SDL3/FNA3D 渲染管线、BossEffects 插件以及构建校验脚本。',
        btnExplore: '浏览交互图谱',
        btnFullscreen: '全屏浏览',
        btnExitFullscreen: '退出全屏',
        btnNativeFs: '系统全屏',
        btnInspector: '详情面板',
        btnTour: '架构导览',
        btnRepo: '查看 architecture.md',
        statLayers: '核心架构层级',
        statModules: '已映射仓库模块',
        statViews: '交互式视图模式',
        statContracts: '跨语言边界契约',
        explorerKicker: '交互式知识图谱',
        explorerTitle: '完整项目与管线浏览器',
        explorerDesc:
            '点击“全屏浏览”即可丝滑缩放与拖拽探索整个仓库，支持滚轮缩放、搜索定位源码路径，以及切换聚焦运行时管线视图。',
        viewFull: '完整项目',
        viewSystem: '运行时核心',
        viewBoot: '启动生命周期',
        viewRender: '渲染与插件',
        viewMods: '商店与模组加速',
        searchPlaceholder: '搜索模块、源码或脚本…（回车定位）',
        btnFit: '自适应',
        btnReset: '重置',
        btnExport: '导出 SVG',
        btnCopyLink: '复制链接',
        copied: '已复制!',
        allLayers: '全部层级',
        edgeLabel: '关系连线：',
        hintNav: '拖拽画布平移 · Ctrl + 滚轮（全屏直接滚轮）缩放 · 按 F 切换全屏',
        hintFs: '拖拽平移 · 滚轮直接缩放 · 点击节点查看详情 · 按 Esc 退出全屏',
        inspectorEmptyTitle: '选择一个模块节点',
        inspectorEmptyDesc:
            '点击图谱中的任意组件，即可查看其职责说明、仓库源码路径、关键契约以及上下游依赖关系。',
        inspectorPaths: '仓库源码路径',
        inspectorContracts: '关键契约与不变量',
        inspectorInbound: '上游调用 / 依赖来源',
        inspectorOutbound: '下游调用 / 输出目标',
        inspectorNone: '当前视图无直接连线',
        inspectorJump: '跳转节点',
        tourBadge: '架构导览',
        tourPrev: '上一步',
        tourNext: '下一步',
        tourFinish: '完成导览',
        tourClose: '退出导览',
        contractsKicker: '跨边界不变量',
        contractsTitle: '运行时与 ABI 契约',
        contractsDesc:
            'Kotlin、C++ JNI、.NET CoreCLR 与外部渲染器 APK 之间的核心边界——也是单语言静态分析最容易忽略的部分。',
        storageKicker: '应用私有文件系统',
        storageTitle: '设备端目录布局与事务安全',
        storageDesc:
            '启动器更新绝不覆盖已导入的游戏资源；所有安装与卸载均通过暂存目录和持久化事务日志保证原子性。',
        footerNote:
            '独立社区项目，遵循 GPL-3.0-only 许可证。与 Re-Logic 或 tModLoader 官方团队无隶属关系。',
        footerBack: '返回官网首页',
        footerDocs: '架构文档',
        footerIssues: '反馈问题',
        footerLicense: '许可证',
    },
};

const LAYERS = {
    presentation: {
        id: 'presentation',
        name: { en: 'Launcher UI & WebView', zh: '启动器界面与 WebView' },
        color: { light: '#2276eb', dark: '#5aa9ff' },
        bg: { light: 'rgba(34, 118, 235, 0.07)', dark: 'rgba(90, 169, 255, 0.09)' },
        border: { light: 'rgba(34, 118, 235, 0.26)', dark: 'rgba(90, 169, 255, 0.30)' },
    },
    android: {
        id: 'android',
        name: { en: 'Android Feature Services', zh: 'Android 业务服务层' },
        color: { light: '#0f8c6c', dark: '#38d98b' },
        bg: { light: 'rgba(15, 140, 108, 0.07)', dark: 'rgba(56, 217, 139, 0.09)' },
        border: { light: 'rgba(15, 140, 108, 0.26)', dark: 'rgba(56, 217, 139, 0.30)' },
    },
    runtime: {
        id: 'runtime',
        name: { en: 'Game Host & Native C++ Bridge', zh: '游戏宿主与原生 C++ 桥接' },
        color: { light: '#c96f07', dark: '#f7b955' },
        bg: { light: 'rgba(201, 111, 7, 0.07)', dark: 'rgba(247, 185, 85, 0.09)' },
        border: { light: 'rgba(201, 111, 7, 0.28)', dark: 'rgba(247, 185, 85, 0.32)' },
    },
    managed: {
        id: 'managed',
        name: { en: 'Managed .NET Host & Gameplay', zh: '.NET 托管宿主与游戏适配' },
        color: { light: '#7c3aed', dark: '#b692ff' },
        bg: { light: 'rgba(124, 58, 237, 0.07)', dark: 'rgba(182, 146, 255, 0.09)' },
        border: { light: 'rgba(124, 58, 237, 0.26)', dark: 'rgba(182, 146, 255, 0.32)' },
    },
    graphics: {
        id: 'graphics',
        name: { en: 'Graphics, Audio & Renderer Plugins', zh: '图形、音频与渲染器插件' },
        color: { light: '#db2777', dark: '#f472b6' },
        bg: { light: 'rgba(219, 39, 119, 0.065)', dark: 'rgba(244, 114, 182, 0.09)' },
        border: { light: 'rgba(219, 39, 119, 0.26)', dark: 'rgba(244, 114, 182, 0.32)' },
    },
    storage: {
        id: 'storage',
        name: { en: 'On-Device Data & Contracts', zh: '设备端持久化存储' },
        color: { light: '#0284c7', dark: '#38bdf8' },
        bg: { light: 'rgba(2, 132, 199, 0.07)', dark: 'rgba(56, 189, 248, 0.09)' },
        border: { light: 'rgba(2, 132, 199, 0.26)', dark: 'rgba(56, 189, 248, 0.30)' },
    },
    tooling: {
        id: 'tooling',
        name: { en: 'Build, Verification & Website', zh: '构建脚本、校验与官网' },
        color: { light: '#4f46e5', dark: '#818cf8' },
        bg: { light: 'rgba(79, 70, 229, 0.07)', dark: 'rgba(129, 140, 248, 0.09)' },
        border: { light: 'rgba(79, 70, 229, 0.26)', dark: 'rgba(129, 140, 248, 0.32)' },
    },
};

const EDGE_TYPES = {
    calls: {
        id: 'calls',
        label: { en: 'Control Flow', zh: '控制调用' },
        color: { light: '#2276eb', dark: '#5aa9ff' },
        dash: '',
    },
    jni: {
        id: 'jni',
        label: { en: 'JNI / C ABI / P/Invoke', zh: 'JNI / C ABI 跨边界' },
        color: { light: '#d97706', dark: '#f7b955' },
        dash: '7 4',
    },
    loads: {
        id: 'loads',
        label: { en: 'Loads / Stages', zh: '加载 / 暂存' },
        color: { light: '#199a5d', dark: '#38d98b' },
        dash: '',
    },
    patches: {
        id: 'patches',
        label: { en: 'MonoMod / Runtime Hook', zh: 'MonoMod / 运行时补丁' },
        color: { light: '#7c3aed', dark: '#c084fc' },
        dash: '3 4',
    },
    data: {
        id: 'data',
        label: { en: 'State / Filesystem', zh: '状态 / 文件读写' },
        color: { light: '#0284c7', dark: '#38bdf8' },
        dash: '2 4',
    },
};

const NODES = {
    'ui-launcher': {
        id: 'ui-launcher',
        layer: 'presentation',
        badge: 'React 19 · TS',
        title: { en: 'Launcher Web UI', zh: '离线启动器 Web UI' },
        subtitle: { en: 'Animate UI · Vite offline assets', zh: 'Animate UI · 离线资源包' },
        summary: {
            en: 'Offline React 19 + TypeScript workspace (Home, Games, Mods, Patches, Settings) built with @animate-ui/react and packaged into APK assets.',
            zh: '基于 React 19、严格 TypeScript 与 @animate-ui/react 构建的离线启动器界面（首页、游戏、模组、补丁、设置），打包进 APK 本地运行。',
        },
        paths: ['ui/launcher/src/features', 'ui/launcher/src/components', 'docs/ui-framework.md'],
        contracts: {
            en: [
                'Pure DOM state owned by React; zero legacy innerHTML rendering.',
                'Browser preview mode keeps sample data; Android WebView swaps in real device snapshots.',
            ],
            zh: [
                '完全由 React 管理 DOM 与焦点，无遗留 innerHTML 渲染。',
                '浏览器模式提供示例数据预览，Android WebView 中自动切换为真实设备快照。',
            ],
        },
    },
    'ui-domain': {
        id: 'ui-domain',
        layer: 'presentation',
        badge: 'TS · Domain/State',
        title: { en: 'UI Domain, State & i18n', zh: 'UI 领域模型与多语言状态' },
        subtitle: { en: 'src/domain · src/state · src/i18n', zh: '模组依赖解析 · 偏好配置 · 国际化' },
        summary: {
            en: 'Pure TypeScript domain logic for typed mod metadata, dependency resolution, modpack validation, versioned visual preferences, and multi-language catalogs.',
            zh: '纯 TypeScript 领域逻辑，负责模组元数据校验、依赖图解析、整合包验证、版本化视觉偏好以及多语言词条。',
        },
        paths: ['ui/launcher/src/domain', 'ui/launcher/src/state', 'ui/launcher/src/i18n'],
        contracts: {
            en: [
                'Keeps validation and session state decoupled from React presentation components.',
                'Visual preference schema is versioned and shared between portrait & landscape layouts.',
            ],
            zh: [
                '校验逻辑与会话状态与 React 展示组件解耦。',
                '外观偏好模式支持版本演进，横竖屏布局共用同一份状态。',
            ],
        },
    },
    'ui-bridge': {
        id: 'ui-bridge',
        layer: 'presentation',
        badge: 'Typed IPC',
        title: { en: 'Origin-Scoped Native Bridge', zh: '同源受限原生桥接' },
        subtitle: { en: 'src/native ↔ feature/launcher', zh: 'src/native ↔ WebView 宿主' },
        summary: {
            en: 'Typed request/response transport connecting the offline WebView to Kotlin controllers, keeping external URLs completely isolated from native APIs.',
            zh: '连接离线 WebView 与 Kotlin 控制器的强类型请求/响应传输层，确保外部网页无法访问任何原生桥接能力。',
        },
        paths: ['ui/launcher/src/native', 'android/app/src/main/java/app/com/tmlpocket/feature/launcher'],
        contracts: {
            en: [
                'Origin-scoped: external pages cannot invoke Android bridge endpoints.',
                'UI renders snapshots and dispatches intents; Controllers own background task lifecycles.',
            ],
            zh: [
                '严格限制同源访问：外部页面无法调用 Android 原生桥接接口。',
                'UI 仅负责渲染状态与转发操作，后台任务生命周期归属控制器。',
            ],
        },
    },
    'kt-launcher': {
        id: 'kt-launcher',
        layer: 'presentation',
        badge: 'Kotlin',
        title: { en: 'LauncherController & Settings', zh: '启动器控制器与设置' },
        subtitle: { en: 'feature/launcher · operation state', zh: 'feature/launcher · 任务编排' },
        summary: {
            en: 'Coordinates game preparation, version selection, mod/store pages, touch layout preview, and hands off launch requests to the game Activity.',
            zh: '协调游戏资源准备、版本切换、模组与商店页面、触控预览编辑器，并将最终启动请求移交给独立游戏 Activity。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/launcher/LauncherController.kt',
            'android/app/src/main/java/app/com/tmlpocket/feature/launcher/LauncherSettings.kt',
        ],
        contracts: {
            en: [
                'Version selection and uninstall are locked while the game process is running.',
                'Shares userdata/MobileControls.json with the in-game live layout editor.',
            ],
            zh: [
                '游戏进程运行期间锁定版本切换与卸载操作，避免文件竞态。',
                '与游戏内实时布局编辑器共用 userdata/MobileControls.json。',
            ],
        },
    },
    'kt-install': {
        id: 'kt-install',
        layer: 'android',
        badge: 'Kotlin · Atomic',
        title: { en: 'Transactional Installer', zh: '事务型安装器' },
        subtitle: { en: 'feature/installation · journaled', zh: 'feature/installation · 事务日志' },
        summary: {
            en: 'Validates Steam/GOG/tML ZIP archives, stages files outside live directories, and commits multi-version catalogs using a recoverable transaction journal.',
            zh: '校验 Steam/GOG/tML 压缩包，在独立暂存区解包并通过可恢复事务日志原子提交多版本目录。',
        },
        paths: ['android/app/src/main/java/app/com/tmlpocket/feature/installation'],
        contracts: {
            en: [
                'Destinations derive from canonical UUID or "legacy" keys—never raw labels or bridge paths.',
                'Interrupted installs or uninstalls roll back cleanly on next launch; userdata/ is never touched.',
            ],
            zh: [
                '安装目录仅由规范 UUID 或 legacy 键派生，绝不直接拼接版本名称或外部路径。',
                '中断的安装或卸载在下次启动时自动回滚或清理，绝不删除 userdata/。',
            ],
        },
    },
    'kt-mods': {
        id: 'kt-mods',
        layer: 'android',
        badge: 'Kotlin',
        title: { en: 'Mods & Releases Services', zh: '模组与官方发行服务' },
        subtitle: { en: 'feature/mods · feature/releases', zh: 'TMOD 元数据 · GitHub Releases' },
        summary: {
            en: 'Parses .tmod metadata, manages enabled.json and modpacks, resolves mod dependencies, and fetches official tML/launcher GitHub release manifests.',
            zh: '解析 .tmod 元数据，管理 enabled.json 与模组预设包，解析模组依赖并拉取官方 GitHub 发行清单。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/mods',
            'android/app/src/main/java/app/com/tmlpocket/feature/releases',
        ],
        contracts: {
            en: [
                'Pure JVM file and network APIs—zero dependency on Activities or JNI.',
                'Coordinates cleanly with Workshop downloads and enabled mod manifests.',
            ],
            zh: [
                '仅使用纯 JVM 文件与网络 API，不依赖 Activity 或 JNI。',
                '与创意工坊下载和 enabled.json 模组清单保持一致。',
            ],
        },
    },
    'kt-files-patches': {
        id: 'kt-files-patches',
        layer: 'android',
        badge: 'Kotlin · SAF',
        title: { en: 'Files & Patch Catalog', zh: '文件浏览与补丁目录' },
        subtitle: { en: 'feature/files · feature/patches', zh: '受限外部文件 · 声明式补丁开关' },
        summary: {
            en: 'Provides restricted external file browsing/export, image decoding for custom wallpapers, and the declarative catalog for built-in adapters and optional launch patches.',
            zh: '提供受限外部文件导入导出、图片解码，以及内置适配层与可选启动补丁的声明式开关目录。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/files',
            'android/app/src/main/java/app/com/tmlpocket/feature/patches',
        ],
        contracts: {
            en: [
                'Optional 120 FPS and BossEffects launch patches are toggled declaratively.',
                'External file access remains scoped through Android SAF document pickers.',
            ],
            zh: [
                '可选 120 FPS 与 BossEffects 等启动补丁通过声明式目录控制开关。',
                '外部文件访问严格限制在 Android SAF 文档选择器范围内。',
            ],
        },
    },
    'kt-stores': {
        id: 'kt-stores',
        layer: 'android',
        badge: 'Kotlin · Keystore',
        title: { en: 'Store Runtime & Workshop UI', zh: '商店运行时与工坊服务' },
        subtitle: { en: 'feature/stores · Keystore tokens', zh: 'Steam / GOG 认证与工坊缓存' },
        summary: {
            en: 'Manages Android Keystore-backed credentials, official GOG OAuth login, Workshop thumbnail/query caching, and launches the managed MobileLauncher.Stores worker.',
            zh: '通过 Android Keystore 安全管理凭据，处理 GOG 官方登录、工坊缩略图与查询缓存，并驱动托管商店工作进程。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/stores/StoreRuntime.kt',
            'android/app/src/main/java/app/com/tmlpocket/feature/launcher/ui/StoreWorkshop.kt',
        ],
        contracts: {
            en: [
                'Tokens stay inside Android Keystore; Workshop previews cache queries and thumbnails locally.',
                'Delegates heavy SteamKit2 protocol transport to managed MobileLauncher.Stores.',
            ],
            zh: [
                '登录令牌受 Android Keystore 保护；工坊预览具备本地查询与缩略图缓存。',
                'SteamKit2 协议通信委托给托管模块 MobileLauncher.Stores 执行。',
            ],
        },
    },
    'kt-renderers': {
        id: 'kt-renderers',
        layer: 'android',
        badge: 'Plugin Protocol v1',
        title: { en: 'Renderer Plugin Discovery', zh: '渲染器插件发现与校验' },
        subtitle: { en: 'feature/renderers · SHA-256', zh: 'RENDERER_PLUGIN · 双重哈希校验' },
        summary: {
            en: 'Discovers standalone renderer APKs via marker service action, validates manifest allowlists & SHA-256 digests, and stages verified .so libs before launch.',
            zh: '通过声明式标记 Service 发现独立渲染器 APK，校验允许列表与 SHA-256 摘要，并在启动前将 .so 库暂存至私有目录。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/renderers',
            'docs/renderer-plugin.md',
        ],
        contracts: {
            en: [
                'Discovery marker stays dev.tml.mobilelauncher.action.RENDERER_PLUGIN (never started/bound).',
                'SHA-256 verified twice (discovery + staging); any failure safely falls back to System GLES 3.',
            ],
            zh: [
                '包发现标记保持 dev.tml.mobilelauncher.action.RENDERER_PLUGIN（仅扫描，不启动不绑定）。',
                '发现与复制暂存阶段双重校验 SHA-256，校验失败自动安全回退至系统 GLES 3。',
            ],
        },
    },
    'kt-game': {
        id: 'kt-game',
        layer: 'runtime',
        badge: 'Kotlin · SDL3',
        title: { en: 'GameHostActivity & Runtime Prep', zh: '游戏 Activity 与运行时准备' },
        subtitle: { en: 'feature/game · core/runtime', zh: 'SDLActivity · CoreCLR 解包准备' },
        summary: {
            en: 'Dedicated landscape SDL game Activity that prepares extracted Android CoreCLR, managed launcher DLLs, renderer env vars, and startup splash overlay.',
            zh: '独立横屏 SDL 游戏 Activity，负责准备 Android CoreCLR 运行时、托管宿主程序集、渲染器环境变量及首帧启动遮罩。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/feature/game/GameHostActivity.kt',
            'android/app/src/main/java/app/com/tmlpocket/core/runtime',
        ],
        contracts: {
            en: [
                'Runs in an isolated game process; successful final buffer swap owns the first-frame overlay signal.',
                'Reads verified selected installation root atomically from installation().',
            ],
            zh: [
                '运行于独立游戏进程；由最终缓冲区交换成功事件驱动启动遮罩消隐。',
                '从 installation() 原子读取已校验的当前选中 tML 安装根目录。',
            ],
        },
    },
    'java-sdl-crypto': {
        id: 'java-sdl-crypto',
        layer: 'runtime',
        badge: 'Java · Platform',
        title: { en: 'SDL Java & Android Crypto', zh: 'SDL Java 与 CoreCLR 加密绑定' },
        subtitle: { en: 'org/libsdl/app · net/dot/android/crypto', zh: 'HID 手柄 · X509/TLS · PBKDF2' },
        summary: {
            en: 'Java platform bindings for SDLActivity, SDLSurface, USB/BLE HID gamepads, VirtualXboxController, and .NET Android X509/TLS/PBKDF2 crypto bridges.',
            zh: 'SDL Java 层绑定（窗口、音频、USB/BLE 手柄与虚拟 Xbox 控制器）以及 .NET Android X509/TLS/PBKDF2 加密信任桥接。',
        },
        paths: [
            'android/app/src/main/java/org/libsdl/app/SDLActivity.java',
            'android/app/src/main/java/org/libsdl/app/VirtualXboxController.java',
            'android/app/src/main/java/net/dot/android/crypto/DotnetProxyTrustManager.java',
        ],
        contracts: {
            en: [
                'Provides Android TLS certificate trust & PBKDF2 primitives required by CoreCLR HTTPS stacks.',
                'Bridges physical/virtual controllers and Android IME input into SDL3 native callbacks.',
            ],
            zh: [
                '为 CoreCLR HTTPS 通信提供 Android 系统证书信任链与 PBKDF2 原语。',
                '将实体/虚拟手柄与 Android 输入法桥接至 SDL3 原生回调。',
            ],
        },
    },
    'native-jni': {
        id: 'native-jni',
        layer: 'runtime',
        badge: 'C++ · JNI · hostfxr',
        title: { en: 'NativeCoreClr & JNI Bridge', zh: 'CoreCLR 与 JNI 原生桥接' },
        subtitle: { en: 'jni_entry.cpp · android_bridge.cpp', zh: 'libhostfxr · 平台服务桥' },
        summary: {
            en: 'Hosts Android CoreCLR via libhostfxr, boots MobileLauncher.Host, and bridges Android clipboard, IME text input, display metrics, lifecycle, and raw input.',
            zh: '通过 libhostfxr 拉起 Android CoreCLR 并进入 MobileLauncher.Host，同时桥接剪贴板、输入法、屏幕参数、生命周期与原生输入事件。',
        },
        paths: [
            'android/app/src/main/java/app/com/tmlpocket/core/platform/NativeCoreClr.kt',
            'android/native/src/jni_entry.cpp',
            'android/native/src/android_bridge.cpp',
            'android/native/dotnethost/CMakeLists.txt',
        ],
        contracts: {
            en: [
                'NativeCoreClr package name, JNI symbols, and native class lookups MUST change together.',
                'Numeric input event IDs and C ABI struct layouts are versioned—never reorder enum members.',
            ],
            zh: [
                'NativeCoreClr 包名、JNI 入口符号与原生类查找路径必须同步修改。',
                '数字输入事件 ID 与 C ABI 结构体布局属于版本化契约，严禁重排枚举成员。',
            ],
        },
    },
    'native-perf': {
        id: 'native-perf',
        layer: 'runtime',
        badge: 'C / C++ · Perf',
        title: { en: 'ADPF, Swappy & CPU/GPU Pinning', zh: 'ADPF、Swappy 与核频调度' },
        subtitle: { en: 'adpf · swappy · cpu_scheduling · gpu_clock', zh: '帧步调 · 温控 · 大核亲和性' },
        summary: {
            en: 'Native Android performance managers providing Swappy frame pacing, ADPF thermal/performance hints, prime-core CPU affinity pinning, and GPU clock hints.',
            zh: '原生 Android 性能管理组件，提供 Swappy 帧步调控制、ADPF 性能/温控提示、超大核线程绑定与 GPU 时钟调优。',
        },
        paths: [
            'android/native/src/swappy_manager.cpp',
            'android/native/src/adpf_manager.cpp',
            'android/native/src/cpu_scheduling.cpp',
            'android/native/src/gpu_clock_pin.c',
        ],
        contracts: {
            en: [
                'Exposes lightweight C ABI hooks consumed by both SDL3 presentation and ModLoadAccelerator.',
                'Gracefully degrades on devices lacking ADPF or privileged thermal/clock interfaces.',
            ],
            zh: [
                '向 SDL3 渲染呈递与 ModLoadAccelerator 暴露轻量 C ABI 钩子。',
                '在不支持 ADPF 或底层频控接口的机型上自动优雅降级。',
            ],
        },
    },
    'native-pe': {
        id: 'native-pe',
        layer: 'runtime',
        badge: 'C / C++ · Assets',
        title: { en: 'Terraria PE Asset Converter', zh: 'Terraria PE 资源转换器' },
        subtitle: { en: 'mobile-terraria · Unity/XNB/FSB5', zh: 'Unity 解包 · XNB · FSB5/ADPCM' },
        summary: {
            en: 'Native C/C++ converter that extracts textures, audio (FSB5/ADPCM), LZX streams, and control art from installed Terraria PE Unity bundles into desktop XNB assets.',
            zh: '原生 C/C++ 资源转换管线，将手机版 Terraria PE 的 Unity 资源包、FSB5/ADPCM 音频与 LZX 数据转换为桌面端兼容的 XNB 资源。',
        },
        paths: [
            'android/native/mobile-terraria/converter.cpp',
            'android/native/mobile-terraria/unity.cpp',
            'android/native/mobile-terraria/xnb.cpp',
            'android/native/mobile-terraria/fsb5.c',
        ],
        contracts: {
            en: [
                'Runs entirely on-device from user-owned Terraria PE; no copyrighted game assets ship in the APK.',
                'Produces standard Content/ files consumed transparently by tModLoader.',
            ],
            zh: [
                '完全在用户本地从已拥有的 Terraria PE 转换生成，APK 不内置任何版权游戏资源。',
                '输出标准桌面 Content/ 结构，供 tModLoader 透明加载。',
            ],
        },
    },
    'cs-host': {
        id: 'cs-host',
        layer: 'managed',
        badge: 'C# · .NET',
        title: { en: 'MobileLauncher.Host & Bootstrap', zh: '托管进程入口与引导器' },
        subtitle: { en: 'CoreCLR entry · AssemblyLoadContext', zh: '程序集加载 · Android 兼容适配' },
        summary: {
            en: 'Managed entry point invoked by hostfxr. Resolves selected tML/FNA assemblies, enforces Android native library resolution, and loads APK-owned patch assemblies before game Main().',
            zh: '由 hostfxr 唤起的托管入口；负责解析当前选中的 tML 与 FNA 程序集、劫持 Android 原生库解析，并在进入游戏主循环前加载 APK 内置补丁程序集。',
        },
        paths: [
            'managed/MobileLauncher.Host',
            'managed/MobileLauncher.Bootstrap/GameBootstrap.cs',
            'managed/MobileLauncher.Bootstrap/Compatibility',
        ],
        contracts: {
            en: [
                'Windows/Linux native libraries inside tML release ZIPs can never override APK Android .so libs.',
                'Loads APK-owned MobileLauncher.Patches.dll & MobileLauncher.Gameplay.dll before tML entry.',
            ],
            zh: [
                'tML 发行 ZIP 中附带的 Windows/Linux 原生库绝不能覆盖 APK 的 Android .so 库。',
                '在进入 tML 入口前优先加载 APK 专属的 Patches 与 Gameplay 程序集。',
            ],
        },
    },
    'cs-patches': {
        id: 'cs-patches',
        layer: 'managed',
        badge: 'C# · MonoMod',
        title: { en: 'tML-Pocket-Patches & MonoMod', zh: '核心运行时与联机补丁层' },
        subtitle: { en: 'FNA polling · hosting · MonoMod ARM64', zh: 'MonoMod 适配 · 房主联机 · MVID 校验' },
        summary: {
            en: 'Fixed APK-owned adapter suite plus prebuilt Android MonoMod runtime providing FNA touch/pointer polling, resource/social/logging/URL hooks, and MVID-verified room hosting.',
            zh: 'APK 专属核心补丁套件与 Android MonoMod 运行时，提供 FNA 触控/指针轮询、资源/社交/日志适配以及经 MVID 校验的游戏内建房联机。',
        },
        paths: ['external/tML-Pocket-Patches', 'external/monomod', 'external/monomod-arm32'],
        contracts: {
            en: [
                'Only the fixed APK-owned MobileLauncher.Patches.dll is permitted to execute patches.',
                'Hosting checks exact tML assembly MVID (2026.09.3.1 / 2026.10.3.1); otherwise falls back to client mode.',
            ],
            zh: [
                '仅允许固定 APK 归属的 MobileLauncher.Patches.dll 执行底层补丁。',
                '联机建房严格校验 tML 程序集 MVID，版本不匹配时自动回退为纯客户端模式。',
            ],
        },
    },
    'cs-gameplay': {
        id: 'cs-gameplay',
        layer: 'managed',
        badge: 'C# · Touch & UI',
        title: { en: 'MobileLauncher.Gameplay', zh: '移动端触控与游戏内 UI 层' },
        subtitle: { en: 'Dual-stick · Inventory · Mod Keybinds', zh: '双摇杆 · 背包/制作手势 · 实时编辑器' },
        summary: {
            en: 'Implements dual joysticks, trackpad/single-touch mouse, vanilla inventory/crafting/shop/Journey touch adaptations, mod keybind pickers, performance HUD, and live layout editor.',
            zh: '实现双摇杆、触控板与单指鼠标、原版背包/制作/商店/旅途模式触控改造、模组快捷键选择器、性能 HUD 与游戏内实时布局编辑器。',
        },
        paths: [
            'managed/MobileLauncher.Gameplay/Controls',
            'managed/MobileLauncher.Gameplay/Input',
            'managed/MobileLauncher.Gameplay/Patches',
            'managed/MobileLauncher.Gameplay/UI',
        ],
        contracts: {
            en: [
                'Attaches and cleanly tears down systems on tML content load and unload cycles.',
                'Reads frame statistics directly from successful buffer presents; migrates legacy MobileJoystick configs.',
            ],
            zh: [
                '随 tML 内容加载与卸载周期自动挂载并干净释放所有触控系统。',
                '从成功帧呈递读取性能统计；自动迁移旧版 MobileJoystick 配置至 MobileControls.json。',
            ],
        },
    },
    'cs-modload': {
        id: 'cs-modload',
        layer: 'managed',
        badge: 'C# · Perf Engine',
        title: { en: 'ModLoadAccelerator', zh: '模组加载加速引擎' },
        subtitle: { en: 'Cold-boot fast path · SHA-1 · Pre-JIT', zh: '冷启动快速路径 · 哈希缓存 · 大核绑定' },
        summary: {
            en: 'High-impact mod loading optimizer combining cold-boot unload skip, persistent SHA-1 mod hash cache, prime-core CPU pinning, speculative pre-JIT compilation, and concurrent GC tuning.',
            zh: '模组加载性能优化引擎，集成冷启动卸载快速路径、持久化 SHA-1 模组哈希缓存、超大核线程绑定、推测式预 JIT 与并发 GC 调优。',
        },
        paths: ['managed/MobileLauncher.Gameplay/Performance/ModLoadAccelerator.cs'],
        contracts: {
            en: [
                'Hooks tML ModLoader stages non-destructively via MonoMod; falls back cleanly on signature mismatch.',
                'Coordinates thread pinning with native cpu_scheduling.cpp during heavy mod compilation/load.',
            ],
            zh: [
                '通过 MonoMod 无损挂钩 tML ModLoader 阶段，方法签名不匹配时自动回退。',
                '在重度模组加载阶段与原生 cpu_scheduling.cpp 协同进行超大核调度。',
            ],
        },
    },
    'cs-bosseffects': {
        id: 'cs-bosseffects',
        layer: 'managed',
        badge: 'C# · .tmlpatch',
        title: { en: 'BossEffects Optimization Plugins', zh: 'Boss 特效性能优化补丁' },
        subtitle: { en: 'Calamity · Fargo · Wrath · CombatLoad', zh: '灾厄 · 法狗 · 众神之怒特效减负' },
        summary: {
            en: 'Optional .tmlpatch performance plugins targeting heavy boss shader/particle workloads in Calamity, Fargo’s Souls, and Wrath of the Gods on mobile GPUs.',
            zh: '面向移动端 GPU 的可选 .tmlpatch 性能补丁集，专门针对灾厄、法狗与众神之怒的高负载 Boss 粒子与着色器场景减负。',
        },
        paths: [
            'plugins/BossEffects/Calamity.cs',
            'plugins/BossEffects/Fargo.cs',
            'plugins/BossEffects/Wrath.cs',
            'plugins/BossEffects/package.py',
        ],
        contracts: {
            en: [
                'Packaged via plugins/BossEffects/package.py into declarative .tmlpatch bundles.',
                'Loaded optionally through the launcher patch catalog without altering upstream mod files.',
            ],
            zh: [
                '由 plugins/BossEffects/package.py 打包为声明式 .tmlpatch 补丁包。',
                '由启动器补丁目录按需启用，不修改原始模组文件。',
            ],
        },
    },
    'cs-stores': {
        id: 'cs-stores',
        layer: 'managed',
        badge: 'C# · SteamKit2',
        title: { en: 'MobileLauncher.Stores', zh: 'SteamKit2 与 GOG 商店核心' },
        subtitle: { en: 'Pooled anonymous session · Workshop', zh: '匿名连接池 · 创意工坊下载与查询' },
        summary: {
            en: 'Handles SteamKit2 depot downloads, pooled anonymous Workshop queries/downloads, GOG asset transport, and streams structured JSON progress back to Kotlin.',
            zh: '负责 SteamKit2 Depot 下载、池化匿名创意工坊查询/下载与 GOG 资源传输，并向 Kotlin 实时回传结构化进度。',
        },
        paths: [
            'managed/MobileLauncher.Stores/SteamSession.cs',
            'managed/MobileLauncher.Stores/WorkshopService.cs',
            'managed/MobileLauncher.Stores/Program.cs',
        ],
        contracts: {
            en: [
                'Pools anonymous Steam sessions to eliminate repeated handshake latency across Workshop searches.',
                'Runs out-of-band from the game loop under feature/stores supervision.',
            ],
            zh: [
                '复用匿名 Steam 会话连接池，大幅降低连续搜索创意工坊时的握手延迟。',
                '在 feature/stores 托管下独立运行，与游戏主循环解耦。',
            ],
        },
    },
    'gfx-sdl': {
        id: 'gfx-sdl',
        layer: 'graphics',
        badge: 'C · SDL3 + Compat',
        title: { en: 'SDL3 & sdl2-compat', zh: 'SDL3 与 sdl2-compat 兼容层' },
        subtitle: { en: 'Window · Raw Touch · Surface Swap', zh: '窗口生命周期 · 原始触控 · 缓冲交换' },
        summary: {
            en: 'Owns the Android native window, raw multi-touch forwarding to FNA, and translates tModLoader / FNA SDL2 API calls cleanly onto modern SDL3.',
            zh: '接管 Android 原生窗口与原始多点触控转发，并通过 sdl2-compat 将 tModLoader/FNA 的 SDL2 调用平滑转译至现代 SDL3。',
        },
        paths: ['external/SDL', 'android/native/CMakeLists.txt'],
        contracts: {
            en: [
                'Forwards raw touch contacts directly to FNA; final buffer swap signals startup overlay hide.',
                'Provides unified surface creation for GLES 3, SDL3 Vulkan, Turnip, and DXVK Native.',
            ],
            zh: [
                '直接向 FNA 转发原始触控点；最终缓冲交换成功触发首帧遮罩关闭。',
                '为 GLES 3、SDL3 Vulkan、Turnip 与 DXVK Native 提供统一表面管理。',
            ],
        },
    },
    'gfx-fna': {
        id: 'gfx-fna',
        layer: 'graphics',
        badge: 'C · FNA3D / FAudio',
        title: { en: 'FNA3D, FAudio & ASTC', zh: 'FNA3D、FAudio 与 ASTC 压缩' },
        subtitle: { en: 'GLES3 · Vulkan · D3D11 · Audio', zh: '多后端渲染 · 原声音频 · 纹理压缩' },
        summary: {
            en: 'Native graphics and audio engines compiled against SDL3 for Android ARM64, enhanced with hardware ASTC texture compression to slash VRAM usage on heavy modpacks.',
            zh: '针对 Android ARM64 与 SDL3 编译的原生图形与音频引擎，并集成硬件 ASTC 纹理压缩以显著降低大型模组包显存占用。',
        },
        paths: ['external/FNA3D', 'external/FAudio', 'android/native/cmake/astc_texture.cpp'],
        contracts: {
            en: [
                'FNA.dll comes from the imported tML release; native FNA3D & FAudio are always APK-built.',
                'Selects OpenGL ES 3, SDL_GPU/Vulkan, MobileGlues, or D3D11/DXVK via launch environment.',
            ],
            zh: [
                'FNA.dll 来自用户导入的 tML 发行版，但原生 FNA3D 与 FAudio 始终由 APK 编译提供。',
                '通过启动环境变量动态切换 GLES 3、SDL_GPU/Vulkan、MobileGlues 或 D3D11/DXVK。',
            ],
        },
    },
    'gfx-turnip': {
        id: 'gfx-turnip',
        layer: 'graphics',
        badge: 'Vulkan Driver',
        title: { en: 'Turnip & External Renderer APKs', zh: 'Turnip 与外部渲染器插件 APK' },
        subtitle: { en: 'Turnip · GL4ES · ANGLE · MobileGlues · DXVK', zh: '独立插件生态 · 零侵入加载' },
        summary: {
            en: 'Optional user-installed Vulkan drivers (Mesa Turnip for Adreno) and standalone Renderer Plugin APKs (GL4ES, ANGLE, MobileGlues, DXVK Native D3D11) loaded into the game process.',
            zh: '支持加载用户自选的 Mesa Turnip Vulkan 驱动及独立安装的渲染器插件 APK（GL4ES、ANGLE、MobileGlues、DXVK Native D3D11）。',
        },
        paths: ['android/native/turnip/turnip.cpp', 'docs/renderer-plugin.md'],
        contracts: {
            en: [
                'Allowlisted backend file sets only (gl4es, angle, mobilegl, mobileglues, dxvk); arbitrary .so rejected.',
                'Vulkan driver selector applies consistently to both SDL3 GPU Vulkan and DXVK Native.',
            ],
            zh: [
                '仅允许白名单内的后端文件集合，拒绝任意未知动态库。',
                'Vulkan 驱动选择器同时作用于 SDL3 GPU Vulkan 与 DXVK Native 后端。',
            ],
        },
    },
    'store-catalog': {
        id: 'store-catalog',
        layer: 'storage',
        badge: 'JSON · Journal',
        title: { en: 'installed-packages.json & Versions', zh: '版本目录与隔离游戏安装' },
        subtitle: { en: 'games/tmodloader[-UUID]/ · games/terraria/', zh: '多版本共存 · 共享 Terraria 资源' },
        summary: {
            en: 'Atomic version catalog mapping canonical UUIDs to isolated tModLoader installations alongside a single shared Terraria asset root and CoreCLR/launcher runtime directories.',
            zh: '原子化版本清单，将规范 UUID 映射至相互隔离的多个 tModLoader 安装目录，并共享统一的 Terraria 资源与 CoreCLR 运行时。',
        },
        paths: ['docs/architecture.md'],
        contracts: {
            en: [
                'APK updates refresh launcher/ and runtime/ only—never overwriting games/.',
                'Uninstalling a tML version backs up, commits metadata, then deletes; Terraria & userdata survive.',
            ],
            zh: [
                'APK 升级仅更新 launcher/ 与 runtime/，绝不覆盖 games/ 目录。',
                '卸载某个 tML 版本时先备份再原子提交清单，共享 Terraria 与玩家存档绝对保留。',
            ],
        },
    },
    'store-userdata': {
        id: 'store-userdata',
        layer: 'storage',
        badge: 'Persistent Data',
        title: { en: 'userdata/ & Staged Renderers', zh: '玩家数据与暂存渲染库' },
        subtitle: { en: 'Saves · Mods · MobileControls.json · renderers/', zh: '存档 · 模组 · 触控布局 · 已验 .so' },
        summary: {
            en: 'Durable user data tree holding Terraria Worlds, Players, Mods, enabled.json, MobileControls.json, SHA-1 mod load cache, and verified renderer libraries.',
            zh: '持久化用户数据目录，保存世界与角色存档、已下载模组、enabled.json、触控布局 MobileControls.json、模组哈希缓存与校验后的渲染器库。',
        },
        paths: ['docs/architecture.md', 'docs/renderer-plugin.md'],
        contracts: {
            en: [
                'Shared across all installed tML versions; never wiped by version switches or launcher updates.',
                'filesDir/renderers/ holds SHA-256 verified copies staged right before GameHostActivity boots.',
            ],
            zh: [
                '所有已安装 tML 版本共用同一份 userdata/，版本切换与启动器升级均不清空。',
                'filesDir/renderers/ 存放启动前经 SHA-256 校验并复制就位的渲染器动态库。',
            ],
        },
    },
    'tool-build': {
        id: 'tool-build',
        layer: 'tooling',
        badge: 'Python · PS1 · C#',
        title: { en: 'Build & Runtime Packaging', zh: '构建与运行时打包脚本' },
        subtitle: { en: 'scripts/build · MonoModJitPatcher', zh: 'CoreCLR · UI 资源 · APK 构建流水线' },
        summary: {
            en: 'Orchestrates Android CoreCLR runtime staging, offline launcher UI builds, MonoMod JIT patching, Android crypto builds, renderer manifest hashing, and APK packaging.',
            zh: '编排 Android CoreCLR 运行时提取、离线启动器 UI 构建、MonoMod JIT 预处理、加密库编译、渲染器清单哈希生成与 APK 打包。',
        },
        paths: [
            'scripts/build/prepare-launcher-linux.py',
            'scripts/build/prepare-dotnet11-runtime.py',
            'scripts/build/monomod-jit-patcher/Program.cs',
            'scripts/build/package-renderer-manifest.ps1',
        ],
        contracts: {
            en: [
                'Compile-only references stay in ignored build/game-references; zero copyrighted game files enter the APK.',
                'Invokes tML packager with isolated build/mod-packaging-userdata.',
            ],
            zh: [
                '仅编译期引用暂存于被忽略的 build/game-references，绝不将版权游戏文件打入 APK。',
                '打包模组时使用隔离目录，不污染开发者本地存档。',
            ],
        },
    },
    'tool-checks': {
        id: 'tool-checks',
        layer: 'tooling',
        badge: 'Verification Suite',
        title: { en: 'ABI, JNI & APK Verifiers', zh: 'ABI、JNI 与 APK 校验套件' },
        subtitle: { en: 'scripts/checks · verify.ps1 · check-sdl-jni', zh: '原生符号 · 布局 · 运行时资产检查' },
        summary: {
            en: 'Automated verification scripts guarding SDL/JNI symbol parity, runtime asset integrity, native C/C++ source presence, APK contents, and UI layout invariants.',
            zh: '自动化校验脚本，守卫 SDL/JNI 符号一致性、运行时资产完整性、原生源码依赖、APK 打包内容与 UI 布局规范。',
        },
        paths: [
            'scripts/checks/verify.ps1',
            'scripts/checks/check-sdl-jni.py',
            'scripts/checks/check-runtime-assets.py',
            'scripts/checks/check-apk.ps1',
        ],
        contracts: {
            en: [
                'Catches JNI signature drift between Kotlin/Java and android/native before release.',
                'Verifies staged runtime assets match expected ARM64 architecture manifests.',
            ],
            zh: [
                '在发版前捕获 Kotlin/Java 与 android/native 之间的 JNI 签名漂移。',
                '校验暂存运行时资产与 ARM64 架构清单一致。',
            ],
        },
    },
    'tool-website': {
        id: 'tool-website',
        layer: 'tooling',
        badge: 'Pages · Liquid Glass',
        title: { en: 'GitHub Pages Site & News Feed', zh: 'GitHub Pages 官网与公告源' },
        subtitle: { en: 'website/ · scripts/website/build.mjs', zh: 'Liquid Glass 官网 · 双语发布流' },
        summary: {
            en: 'Static Liquid Glass website and architecture explorer deployed via GitHub Actions, also generating news-zh-CN.json and news-en.json consumed directly by the Android launcher home feed.',
            zh: '通过 GitHub Actions 自动构建部署的 Liquid Glass 官网与架构图谱，同时生成启动器首页公告直接读取的 news-zh-CN.json 与 news-en.json。',
        },
        paths: [
            'website/index.html',
            'website/architecture.html',
            'scripts/website/build.mjs',
            '.github/workflows/pages.yml',
        ],
        contracts: {
            en: [
                'Launcher home announcements and website updates share one single Release + announcements.json pipeline.',
                'Rebuilds automatically on website/** pushes and GitHub Release publish/edit events.',
            ],
            zh: [
                '启动器首页公告与官网更新记录共用同一份 Release + announcements.json 数据源。',
                '推送 website/** 或发布/编辑 GitHub Release 时自动触发重新部署。',
            ],
        },
    },
};

const VIEWS = {
    full: {
        id: 'full',
        title: { en: 'Full Project Map (All 28 Modules)', zh: '完整项目架构图谱（全 28 个核心模块）' },
        subtitle: {
            en: 'Every major subsystem across the repository: Launcher UI, Android Services, Native C++/JNI, Managed .NET & BossEffects, Graphics Stack, Storage, and Build/Website Tooling.',
            zh: '覆盖仓库全部核心子系统：离线启动器界面、Android 服务、原生 C++/JNI、.NET 托管与 BossEffects、图形渲染栈、设备存储及构建/官网工具链。',
        },
        width: 1720,
        height: 1300,
        swimlanes: [
            { layer: 'presentation', y: 20, h: 146 },
            { layer: 'android', y: 184, h: 150 },
            { layer: 'runtime', y: 352, h: 156 },
            { layer: 'managed', y: 526, h: 162 },
            { layer: 'graphics', y: 706, h: 154 },
            { layer: 'storage', y: 878, h: 148 },
            { layer: 'tooling', y: 1044, h: 150 },
        ],
        positions: {
            // Presentation (4)
            'ui-launcher': { x: 80, y: 60 },
            'ui-domain': { x: 470, y: 60 },
            'ui-bridge': { x: 860, y: 60 },
            'kt-launcher': { x: 1250, y: 60 },

            // Android Services (5)
            'kt-install': { x: 65, y: 226 },
            'kt-mods': { x: 380, y: 226 },
            'kt-files-patches': { x: 695, y: 226 },
            'kt-stores': { x: 1010, y: 226 },
            'kt-renderers': { x: 1325, y: 226 },

            // Runtime & Native (5)
            'native-pe': { x: 65, y: 396 },
            'kt-game': { x: 380, y: 396 },
            'java-sdl-crypto': { x: 695, y: 396 },
            'native-jni': { x: 1010, y: 396 },
            'native-perf': { x: 1325, y: 396 },

            // Managed .NET (6)
            'cs-stores': { x: 52, y: 572 },
            'cs-host': { x: 325, y: 572 },
            'cs-patches': { x: 598, y: 572 },
            'cs-gameplay': { x: 871, y: 572 },
            'cs-modload': { x: 1144, y: 572 },
            'cs-bosseffects': { x: 1417, y: 572 },

            // Graphics & Audio (3)
            'gfx-sdl': { x: 240, y: 748 },
            'gfx-fna': { x: 730, y: 748 },
            'gfx-turnip': { x: 1220, y: 748 },

            // Storage (2)
            'store-catalog': { x: 380, y: 920 },
            'store-userdata': { x: 1020, y: 920 },

            // Tooling & Website (3)
            'tool-build': { x: 240, y: 1086 },
            'tool-checks': { x: 730, y: 1086 },
            'tool-website': { x: 1220, y: 1086 },
        },
        edges: [
            { from: 'ui-launcher', to: 'ui-domain', type: 'calls' },
            { from: 'ui-launcher', to: 'ui-bridge', type: 'calls', label: { en: 'Typed IPC', zh: '类型化 IPC' } },
            { from: 'ui-bridge', to: 'kt-launcher', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-install', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-mods', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-files-patches', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-stores', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-renderers', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-game', type: 'calls', label: { en: 'Launch Intent', zh: '启动游戏进程' } },

            { from: 'kt-install', to: 'native-pe', type: 'jni', label: { en: 'PE XNB/FSB5', zh: 'PE 资源转换' } },
            { from: 'kt-install', to: 'store-catalog', type: 'data', label: { en: 'Atomic commit', zh: '原子提交' } },
            { from: 'kt-mods', to: 'store-userdata', type: 'data' },
            { from: 'kt-files-patches', to: 'cs-bosseffects', type: 'loads', label: { en: '.tmlpatch', zh: '补丁包' } },
            { from: 'kt-stores', to: 'cs-stores', type: 'loads' },
            { from: 'kt-renderers', to: 'store-userdata', type: 'loads', label: { en: 'SHA-256 stage', zh: 'SHA-256 暂存' } },
            { from: 'kt-renderers', to: 'gfx-turnip', type: 'loads' },

            { from: 'kt-game', to: 'java-sdl-crypto', type: 'calls' },
            { from: 'kt-game', to: 'native-jni', type: 'jni', label: { en: 'hostfxr init', zh: '拉起 CoreCLR' } },
            { from: 'kt-game', to: 'store-catalog', type: 'data' },
            { from: 'java-sdl-crypto', to: 'gfx-sdl', type: 'jni' },
            { from: 'native-jni', to: 'cs-host', type: 'jni', label: { en: 'CoreCLR Main', zh: '托管入口' } },
            { from: 'native-jni', to: 'native-perf', type: 'calls' },

            { from: 'cs-host', to: 'cs-patches', type: 'loads' },
            { from: 'cs-host', to: 'cs-gameplay', type: 'loads' },
            { from: 'cs-gameplay', to: 'cs-modload', type: 'patches' },
            { from: 'cs-modload', to: 'native-perf', type: 'jni', label: { en: 'Prime-core pin', zh: '超大核绑定' } },
            { from: 'cs-patches', to: 'gfx-sdl', type: 'jni' },
            { from: 'cs-gameplay', to: 'store-userdata', type: 'data' },
            { from: 'cs-modload', to: 'store-userdata', type: 'data' },
            { from: 'cs-bosseffects', to: 'gfx-fna', type: 'patches', label: { en: 'GPU relief', zh: '特效减负' } },

            { from: 'gfx-sdl', to: 'gfx-fna', type: 'calls', label: { en: 'sdl2-compat', zh: 'SDL2→SDL3' } },
            { from: 'gfx-fna', to: 'gfx-turnip', type: 'loads' },
            { from: 'gfx-fna', to: 'native-perf', type: 'calls', label: { en: 'Swappy / ADPF', zh: '帧步调/温控' } },

            { from: 'tool-build', to: 'ui-launcher', type: 'loads', label: { en: 'Bundle assets', zh: '打包离线 UI' } },
            { from: 'tool-build', to: 'cs-host', type: 'loads', label: { en: 'Stage CoreCLR', zh: '提取运行时' } },
            { from: 'tool-checks', to: 'native-jni', type: 'calls', label: { en: 'JNI parity', zh: 'JNI 校验' } },
            { from: 'tool-website', to: 'kt-mods', type: 'data', label: { en: 'news-*.json', zh: '公告数据源' } },
        ],
    },

    system: {
        id: 'system',
        title: { en: 'Runtime Core Topology', zh: '运行时核心架构拓扑' },
        subtitle: {
            en: 'Focused view of the 6 core runtime layers from offline React UI down to SDL3/FNA3D hardware drivers and atomic storage.',
            zh: '聚焦从离线 React 启动器界面到底层 SDL3/FNA3D 驱动与事务存储的 6 层核心运行时拓扑。',
        },
        width: 1460,
        height: 1120,
        swimlanes: [
            { layer: 'presentation', y: 24, h: 150 },
            { layer: 'android', y: 194, h: 155 },
            { layer: 'runtime', y: 369, h: 165 },
            { layer: 'managed', y: 554, h: 170 },
            { layer: 'graphics', y: 744, h: 160 },
            { layer: 'storage', y: 924, h: 155 },
        ],
        positions: {
            'ui-launcher': { x: 185, y: 66 },
            'ui-bridge': { x: 590, y: 66 },
            'kt-launcher': { x: 1000, y: 66 },

            'kt-install': { x: 110, y: 238 },
            'kt-mods': { x: 435, y: 238 },
            'kt-stores': { x: 760, y: 238 },
            'kt-renderers': { x: 1090, y: 238 },

            'native-pe': { x: 110, y: 416 },
            'kt-game': { x: 440, y: 416 },
            'native-jni': { x: 775, y: 416 },
            'native-perf': { x: 1100, y: 416 },

            'cs-stores': { x: 80, y: 602 },
            'cs-host': { x: 350, y: 602 },
            'cs-patches': { x: 630, y: 602 },
            'cs-gameplay': { x: 910, y: 602 },
            'cs-modload': { x: 1185, y: 602 },

            'gfx-sdl': { x: 205, y: 790 },
            'gfx-fna': { x: 600, y: 790 },
            'gfx-turnip': { x: 995, y: 790 },

            'store-catalog': { x: 320, y: 968 },
            'store-userdata': { x: 825, y: 968 },
        },
        edges: [
            { from: 'ui-launcher', to: 'ui-bridge', type: 'calls', label: { en: 'Typed actions', zh: '类型化请求' } },
            { from: 'ui-bridge', to: 'kt-launcher', type: 'calls', label: { en: 'JS ↔ Kotlin', zh: 'JS ↔ Kotlin' } },
            { from: 'kt-launcher', to: 'kt-install', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-mods', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-stores', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-renderers', type: 'calls' },
            { from: 'kt-launcher', to: 'kt-game', type: 'calls', label: { en: 'Launch Intent', zh: '启动游戏进程' } },

            { from: 'kt-install', to: 'native-pe', type: 'jni', label: { en: 'PE XNB/FSB5', zh: 'PE 资源转换' } },
            { from: 'kt-install', to: 'store-catalog', type: 'data', label: { en: 'Atomic commit', zh: '原子提交' } },
            { from: 'kt-mods', to: 'store-userdata', type: 'data', label: { en: 'enabled.json', zh: '模组清单' } },
            { from: 'kt-stores', to: 'cs-stores', type: 'loads', label: { en: 'Worker', zh: '托管工作流' } },
            { from: 'kt-renderers', to: 'store-userdata', type: 'loads', label: { en: 'SHA-256 stage', zh: 'SHA-256 暂存' } },

            { from: 'kt-game', to: 'store-catalog', type: 'data', label: { en: 'Selected tML', zh: '读取选中版本' } },
            { from: 'kt-game', to: 'native-jni', type: 'jni', label: { en: 'Boot CoreCLR', zh: '拉起 CoreCLR' } },
            { from: 'kt-game', to: 'gfx-sdl', type: 'loads', label: { en: 'SDLActivity', zh: '原生窗口' } },
            { from: 'native-jni', to: 'cs-host', type: 'jni', label: { en: 'hostfxr → Main', zh: 'hostfxr 入口' } },
            { from: 'native-jni', to: 'native-perf', type: 'calls' },

            { from: 'cs-host', to: 'cs-patches', type: 'loads', label: { en: 'Pre-load', zh: '预加载补丁' } },
            { from: 'cs-host', to: 'cs-gameplay', type: 'loads', label: { en: 'Pre-load', zh: '预加载触控' } },
            { from: 'cs-gameplay', to: 'cs-modload', type: 'patches', label: { en: 'ModLoader hooks', zh: '加载器挂钩' } },
            { from: 'cs-modload', to: 'native-perf', type: 'jni', label: { en: 'Prime-core pin', zh: '超大核绑定' } },
            { from: 'cs-patches', to: 'gfx-sdl', type: 'jni', label: { en: 'FNA / Touch', zh: '触控/指针' } },
            { from: 'cs-gameplay', to: 'store-userdata', type: 'data', label: { en: 'MobileControls', zh: '触控配置' } },
            { from: 'cs-modload', to: 'store-userdata', type: 'data', label: { en: 'SHA-1 cache', zh: 'SHA-1 缓存' } },

            { from: 'gfx-sdl', to: 'gfx-fna', type: 'calls', label: { en: 'sdl2-compat', zh: 'SDL2→SDL3' } },
            { from: 'gfx-fna', to: 'gfx-turnip', type: 'loads', label: { en: 'GPU backend', zh: '图形后端' } },
            { from: 'gfx-fna', to: 'native-perf', type: 'calls', label: { en: 'Swappy / ADPF', zh: '帧步调/温控' } },
            { from: 'kt-renderers', to: 'gfx-turnip', type: 'loads', label: { en: 'Plugin .so', zh: '插件动态库' } },
        ],
    },

    boot: {
        id: 'boot',
        title: { en: 'Boot & Launch Lifecycle', zh: '启动与首帧生命周期' },
        subtitle: {
            en: 'End-to-end execution sequence from tapping Play in the offline WebView to the first presented SDL3/FNA3D game frame.',
            zh: '从点击“启动游戏”到 SDL3/FNA3D 成功呈递首帧画面的端到端执行链路。',
        },
        width: 1420,
        height: 660,
        swimlanes: [
            { layer: 'presentation', y: 24, h: 142 },
            { layer: 'runtime', y: 186, h: 148 },
            { layer: 'managed', y: 354, h: 148 },
            { layer: 'graphics', y: 522, h: 120 },
        ],
        positions: {
            'ui-launcher': { x: 80, y: 60 },
            'ui-bridge': { x: 400, y: 60 },
            'kt-launcher': { x: 720, y: 60 },
            'kt-renderers': { x: 1060, y: 60 },

            'store-catalog': { x: 80, y: 224 },
            'kt-game': { x: 400, y: 224 },
            'native-jni': { x: 740, y: 224 },
            'native-perf': { x: 1080, y: 224 },

            'cs-host': { x: 140, y: 392 },
            'cs-patches': { x: 480, y: 392 },
            'cs-gameplay': { x: 800, y: 392 },
            'cs-modload': { x: 1110, y: 392 },

            'gfx-sdl': { x: 320, y: 546 },
            'gfx-fna': { x: 760, y: 546 },
        },
        edges: [
            { from: 'ui-launcher', to: 'ui-bridge', type: 'calls', label: { en: '1. Tap Play', zh: '1. 点击启动' } },
            { from: 'ui-bridge', to: 'kt-launcher', type: 'calls', label: { en: '2. Validate state', zh: '2. 校验状态' } },
            { from: 'kt-launcher', to: 'kt-renderers', type: 'loads', label: { en: '3. Verify & stage .so', zh: '3. 校验暂存渲染库' } },
            { from: 'kt-launcher', to: 'kt-game', type: 'calls', label: { en: '4. Start GameProcess', zh: '4. 启动独立进程' } },
            { from: 'store-catalog', to: 'kt-game', type: 'data', label: { en: '5. Selected tML root', zh: '5. 读取目标版本' } },
            { from: 'kt-game', to: 'native-jni', type: 'jni', label: { en: '6. libhostfxr init', zh: '6. 初始化 CoreCLR' } },
            { from: 'native-jni', to: 'cs-host', type: 'jni', label: { en: '7. Invoke Host Main', zh: '7. 进入托管入口' } },
            { from: 'cs-host', to: 'cs-patches', type: 'loads', label: { en: '8. Load Patches.dll', zh: '8. 加载核心补丁' } },
            { from: 'cs-patches', to: 'cs-gameplay', type: 'patches', label: { en: '9. Attach Touch/UI', zh: '9. 挂载触控与 UI' } },
            { from: 'cs-gameplay', to: 'cs-modload', type: 'patches', label: { en: '10. Fast-path mods', zh: '10. 加速模组加载' } },
            { from: 'cs-modload', to: 'native-perf', type: 'jni', label: { en: '11. Pin prime cores', zh: '11. 绑定超大核' } },
            { from: 'kt-game', to: 'gfx-sdl', type: 'loads', label: { en: '12. Native Surface', zh: '12. 创建原生表面' } },
            { from: 'gfx-sdl', to: 'gfx-fna', type: 'calls', label: { en: '13. First Frame Swap', zh: '13. 首帧交换消隐遮罩' } },
        ],
    },

    render: {
        id: 'render',
        title: { en: 'Render, GPU & Plugin Pipeline', zh: '图形渲染与外部插件管线' },
        subtitle: {
            en: 'How FNA.dll maps onto SDL3, FNA3D, ASTC compression, Swappy/ADPF pacing, Turnip Vulkan, BossEffects, and SHA-256 verified Renderer Plugin APKs.',
            zh: 'FNA.dll 如何经由 SDL3、FNA3D、ASTC 纹理压缩、Swappy/ADPF、BossEffects 与 SHA-256 校验的渲染器插件 APK 完成高效渲染。',
        },
        width: 1420,
        height: 660,
        swimlanes: [
            { layer: 'android', y: 24, h: 145 },
            { layer: 'managed', y: 189, h: 145 },
            { layer: 'graphics', y: 354, h: 155 },
            { layer: 'runtime', y: 529, h: 115 },
        ],
        positions: {
            'kt-launcher': { x: 140, y: 62 },
            'kt-renderers': { x: 560, y: 62 },
            'store-userdata': { x: 980, y: 62 },

            'cs-host': { x: 80, y: 226 },
            'cs-patches': { x: 400, y: 226 },
            'cs-gameplay': { x: 730, y: 226 },
            'cs-bosseffects': { x: 1060, y: 226 },

            'gfx-sdl': { x: 140, y: 396 },
            'gfx-fna': { x: 560, y: 396 },
            'gfx-turnip': { x: 980, y: 396 },

            'kt-game': { x: 260, y: 552 },
            'native-perf': { x: 760, y: 552 },
        },
        edges: [
            { from: 'kt-launcher', to: 'kt-renderers', type: 'calls', label: { en: 'Select backend', zh: '选择渲染后端' } },
            { from: 'kt-renderers', to: 'store-userdata', type: 'loads', label: { en: 'Stage filesDir/renderers/', zh: '校验暂存 .so' } },
            { from: 'store-userdata', to: 'gfx-turnip', type: 'loads', label: { en: 'dlopen verified .so', zh: '加载已验动态库' } },
            { from: 'cs-host', to: 'cs-patches', type: 'loads', label: { en: 'Bind FNA.dll', zh: '绑定 FNA.dll' } },
            { from: 'cs-patches', to: 'gfx-sdl', type: 'jni', label: { en: 'Raw touch + pointer', zh: '原始触控/指针' } },
            { from: 'cs-gameplay', to: 'gfx-fna', type: 'calls', label: { en: 'HUD & present stats', zh: 'HUD 与帧率统计' } },
            { from: 'cs-bosseffects', to: 'gfx-fna', type: 'patches', label: { en: 'Boss shader/particle cap', zh: 'Boss 粒子减负' } },
            { from: 'gfx-sdl', to: 'gfx-fna', type: 'calls', label: { en: 'sdl2-compat + ASTC', zh: 'SDL3 适配 + ASTC' } },
            { from: 'gfx-fna', to: 'gfx-turnip', type: 'loads', label: { en: 'GLES3 / Vulkan / DXVK', zh: 'GLES3 / Vulkan / DXVK' } },
            { from: 'kt-game', to: 'gfx-sdl', type: 'calls', label: { en: 'Surface lifecycle', zh: 'Surface 生命周期' } },
            { from: 'gfx-fna', to: 'native-perf', type: 'calls', label: { en: 'Swappy / ADPF / GPU pin', zh: 'Swappy 帧步调与温控' } },
        ],
    },

    mods: {
        id: 'mods',
        title: { en: 'Stores, Asset Import & ModLoad Pipeline', zh: '商店、资源导入与模组加速管线' },
        subtitle: {
            en: 'How Steam, GOG, and Terraria PE assets are imported transactionally, and how Workshop downloads & ModLoadAccelerator cut load times.',
            zh: 'Steam、GOG 与 Terraria PE 资源如何以事务方式安全导入，以及工坊连接池与 ModLoadAccelerator 如何显著提速模组加载。',
        },
        width: 1380,
        height: 660,
        swimlanes: [
            { layer: 'android', y: 24, h: 145 },
            { layer: 'runtime', y: 189, h: 145 },
            { layer: 'managed', y: 354, h: 145 },
            { layer: 'storage', y: 519, h: 125 },
        ],
        positions: {
            'kt-install': { x: 120, y: 62 },
            'kt-stores': { x: 540, y: 62 },
            'kt-mods': { x: 960, y: 62 },

            'native-pe': { x: 160, y: 226 },
            'native-perf': { x: 920, y: 226 },

            'cs-stores': { x: 480, y: 392 },
            'cs-modload': { x: 920, y: 392 },

            'store-catalog': { x: 240, y: 546 },
            'store-userdata': { x: 780, y: 546 },
        },
        edges: [
            { from: 'kt-install', to: 'native-pe', type: 'jni', label: { en: 'PE → XNB/FSB5', zh: 'PE 转 XNB/音频' } },
            { from: 'native-pe', to: 'store-catalog', type: 'data', label: { en: 'games/terraria/', zh: '写入共享资源' } },
            { from: 'kt-install', to: 'store-catalog', type: 'data', label: { en: 'Journaled tML install', zh: '事务日志安装' } },
            { from: 'kt-stores', to: 'cs-stores', type: 'loads', label: { en: 'Pooled SteamKit2', zh: '匿名连接池' } },
            { from: 'cs-stores', to: 'kt-install', type: 'data', label: { en: 'Steam/GOG depots', zh: 'Depot 下载包' } },
            { from: 'cs-stores', to: 'store-userdata', type: 'data', label: { en: 'Workshop .tmod', zh: '工坊 .tmod' } },
            { from: 'kt-mods', to: 'store-userdata', type: 'data', label: { en: 'enabled.json & packs', zh: '启用列表与整合包' } },
            { from: 'store-userdata', to: 'cs-modload', type: 'data', label: { en: 'SHA-1 hash cache', zh: 'SHA-1 哈希缓存' } },
            { from: 'cs-modload', to: 'native-perf', type: 'jni', label: { en: 'Prime-core + Pre-JIT', zh: '大核绑定与预 JIT' } },
        ],
    },
};

const TOUR_STEPS = [
    {
        view: 'full',
        node: 'ui-launcher',
        title: { en: '1. Offline React Launcher UI', zh: '1. 离线 React 启动器界面' },
        body: {
            en: 'Everything starts in ui/launcher — a React 19 + Animate UI workspace bundled inside the APK and hosted inside an offline Android WebView.',
            zh: '一切始于 ui/launcher：一个使用 React 19 与 Animate UI 构建、打包进 APK 并在离线 WebView 中运行的完整工作区。',
        },
    },
    {
        view: 'full',
        node: 'ui-bridge',
        title: { en: '2. Origin-Scoped Native Bridge', zh: '2. 同源受限原生桥接' },
        body: {
            en: 'The WebView never touches files directly. It sends typed commands over src/native to Kotlin LauncherController, keeping external pages completely sandboxed.',
            zh: 'WebView 不直接接触文件系统，而是经由 src/native 发送类型化请求给 Kotlin 控制器，彻底隔离外部页面。',
        },
    },
    {
        view: 'full',
        node: 'kt-install',
        title: { en: '3. Atomic Multi-Version Installer', zh: '3. 事务型多版本安装器' },
        body: {
            en: 'Steam ZIPs, GOG installers, and Terraria PE conversions are staged and committed through a durable journal into UUID-isolated tML directories.',
            zh: 'Steam 压缩包、GOG 安装包与 Terraria PE 转换资源均经过暂存与事务日志，安全提交到按 UUID 隔离的多版本目录。',
        },
    },
    {
        view: 'full',
        node: 'native-jni',
        title: { en: '4. Native CoreCLR & JNI Seam', zh: '4. 原生 CoreCLR 与 JNI 边界' },
        body: {
            en: 'GameHostActivity launches an isolated process where jni_entry.cpp initializes Android CoreCLR via libhostfxr and bridges IME, clipboard, display, and raw input.',
            zh: 'GameHostActivity 启动独立游戏进程，jni_entry.cpp 通过 libhostfxr 初始化 Android CoreCLR，并桥接输入法、剪贴板、显示与输入。',
        },
    },
    {
        view: 'full',
        node: 'cs-host',
        title: { en: '5. Managed Host, Bootstrap & Patches', zh: '5. 托管引导与核心补丁' },
        body: {
            en: 'MobileLauncher.Bootstrap loads imported tModLoader/FNA.dll while pinning Android native libraries and injecting APK-owned Patches & Gameplay assemblies first.',
            zh: 'MobileLauncher.Bootstrap 加载导入的 tML 与 FNA.dll，同时锁定 Android 原生库解析并优先注入 APK 专属补丁与触控程序集。',
        },
    },
    {
        view: 'full',
        node: 'cs-modload',
        title: { en: '6. ModLoadAccelerator Engine', zh: '6. 模组加载加速引擎' },
        body: {
            en: 'Accelerates heavy modpack startup with a cold-boot unload fast path, persistent SHA-1 hash cache, prime-core pinning, speculative pre-JIT, and concurrent GC.',
            zh: '通过冷启动卸载快速路径、持久化 SHA-1 哈希缓存、超大核绑定、推测式预 JIT 与并发 GC，显著缩短大型模组包加载耗时。',
        },
    },
    {
        view: 'render',
        node: 'gfx-fna',
        title: { en: '7. SDL3, FNA3D & Renderer Plugins', zh: '7. SDL3、FNA3D 与渲染器插件' },
        body: {
            en: 'FNA3D + SDL3/sdl2-compat drive GLES 3, Vulkan, Turnip, or SHA-256 verified external Renderer APKs (GL4ES, ANGLE, MobileGlues, DXVK) with ASTC and Swappy.',
            zh: 'FNA3D 与 SDL3/sdl2-compat 驱动 GLES 3、Vulkan、Turnip 或经 SHA-256 校验的外部渲染器插件 APK，并配合 ASTC 与 Swappy 稳帧。',
        },
    },
    {
        view: 'full',
        node: 'tool-build',
        title: { en: '8. Build, Checks & GitHub Pages', zh: '8. 构建脚本、校验与官网' },
        body: {
            en: 'scripts/build and scripts/checks automate CoreCLR/UI staging and JNI parity checks, while website/ + build.mjs publish both GitHub Pages and the in-app news feed.',
            zh: 'scripts/build 与 scripts/checks 自动化完成运行时打包和 JNI 校验，website/ 与 build.mjs 同时生成 GitHub Pages 官网与启动器内公告源。',
        },
    },
];

const NODE_W = 248;
const NODE_H = 82;

(() => {
    const svg = document.getElementById('arch-svg');
    const stage = document.getElementById('arch-stage');
    const explorerRoot = document.getElementById('arch-explorer-root');
    if (!svg || !stage || !explorerRoot) return;

    const state = {
        lang: detectInitialLang(),
        view: 'full',
        selectedNode: 'native-jni',
        search: '',
        activeLayers: new Set(Object.keys(LAYERS)),
        activeEdges: new Set(Object.keys(EDGE_TYPES)),
        tx: 0,
        ty: 0,
        scale: 1,
        dragging: false,
        movedDuringDrag: false,
        dragStart: { x: 0, y: 0, tx: 0, ty: 0 },
        tourIndex: -1,
        fullscreen: false,
        inspectorOpen: true,
        transformRaf: 0,
        needsZoomText: false,
    };

    // Cached viewport <g> ref for zero-lookup 120fps transforms
    let viewportEl = null;

    applyHashParams();

    // DOM refs
    const viewButtons = [...document.querySelectorAll('[data-arch-view]')];
    const viewLens = document.querySelector('.arch-tab-lens');
    const viewBar = document.querySelector('.arch-view-tabs');
    const searchInput = document.getElementById('arch-search');
    const layerBar = document.getElementById('arch-layer-filters');
    const edgeBar = document.getElementById('arch-edge-filters');
    const inspector = document.getElementById('arch-inspector-body');
    const inspectorHost = document.getElementById('arch-inspector-host');
    const inspectorToggleBtn = document.getElementById('arch-inspector-toggle');
    const viewHeading = document.getElementById('arch-view-heading');
    const viewSub = document.getElementById('arch-view-sub');
    const zoomReadout = document.getElementById('arch-zoom-readout');
    const hintText = document.getElementById('arch-hint-text');
    const langToggle = document.getElementById('arch-lang-toggle');
    const tourCard = document.getElementById('arch-tour-bar');
    const tourStepTitle = document.getElementById('arch-tour-title');
    const tourStepBody = document.getElementById('arch-tour-body');
    const tourCounter = document.getElementById('arch-tour-counter');
    const tourPrevBtn = document.getElementById('arch-tour-prev');
    const tourNextBtn = document.getElementById('arch-tour-next');
    const tourCloseBtn = document.getElementById('arch-tour-close');
    const startTourBtn = document.getElementById('arch-start-tour');
    const heroTourBtn = document.getElementById('hero-start-tour');
    const heroFsBtn = document.getElementById('hero-open-fullscreen');
    const fsToggleBtns = [...document.querySelectorAll('[data-toggle-fullscreen]')];
    const nativeFsBtn = document.getElementById('arch-native-fs');
    const copyLinkBtn = document.getElementById('arch-copy-link');

    function detectInitialLang() {
        const params = new URLSearchParams(location.search);
        const q = params.get('lang');
        if (q === 'zh' || q === 'zh-CN') return 'zh';
        if (q === 'en') return 'en';
        try {
            const saved = localStorage.getItem(LANG_KEY);
            if (saved?.toLowerCase().startsWith('zh')) return 'zh';
            if (saved?.toLowerCase().startsWith('en')) return 'en';
        } catch {
            // Storage unavailable
        }
        return 'en';
    }

    function applyHashParams() {
        const raw = location.hash.replace(/^#/, '');
        if (!raw || !raw.includes('=')) return;
        const params = new URLSearchParams(raw);
        const v = params.get('view');
        const n = params.get('node');
        if (v && VIEWS[v]) state.view = v;
        if (n && NODES[n]) state.selectedNode = n;
    }

    function updateHash() {
        const next = `#view=${encodeURIComponent(state.view)}${state.selectedNode ? `&node=${encodeURIComponent(state.selectedNode)}` : ''}`;
        if (location.hash !== next) {
            history.replaceState(null, '', `${location.pathname}${location.search}${next}`);
        }
    }

    function isDark() {
        return document.documentElement.getAttribute('data-theme') === 'dark';
    }

    function t(key) {
        return UI_STRINGS[state.lang][key] ?? UI_STRINGS.en[key] ?? key;
    }

    function l(obj) {
        if (!obj) return '';
        if (typeof obj === 'string') return obj;
        return obj[state.lang] ?? obj.en ?? '';
    }

    function applyTranslations() {
        document.documentElement.lang = state.lang === 'zh' ? 'zh-CN' : 'en';
        document.title = t('pageTitle');
        document.querySelectorAll('[data-i18n]').forEach(el => {
            const key = el.dataset.i18n;
            if (key && UI_STRINGS[state.lang][key]) {
                el.textContent = UI_STRINGS[state.lang][key];
            }
        });
        document.querySelectorAll('[data-i18n-placeholder]').forEach(el => {
            const key = el.dataset.i18nPlaceholder;
            if (key && UI_STRINGS[state.lang][key]) {
                el.setAttribute('placeholder', UI_STRINGS[state.lang][key]);
            }
        });
        document.querySelectorAll('[data-i18n-en][data-i18n-zh]').forEach(el => {
            el.textContent = state.lang === 'zh' ? el.dataset.i18nZh : el.dataset.i18nEn;
        });
        const homeHref = state.lang === 'zh' ? './index.html' : './en.html';
        document.querySelectorAll('[data-home-link]').forEach(a => a.setAttribute('href', homeHref));
        if (langToggle) {
            langToggle.textContent = t('langSwitch');
        }
        updateFullscreenButtons();
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        requestAnimationFrame(() => moveViewLens(getActiveViewBtn()));
    }

    function updateFullscreenButtons() {
        for (const btn of fsToggleBtns) {
            const labelEl = btn.querySelector('[data-fs-label]');
            if (labelEl) {
                labelEl.textContent = state.fullscreen ? t('btnExitFullscreen') : t('btnFullscreen');
            }
            btn.setAttribute('aria-pressed', String(state.fullscreen));
        }
        if (hintText) {
            hintText.textContent = state.fullscreen ? t('hintFs') : t('hintNav');
        }
        if (inspectorHost) {
            inspectorHost.hidden = state.fullscreen && !state.inspectorOpen;
        }
        if (inspectorToggleBtn) {
            inspectorToggleBtn.setAttribute('aria-pressed', String(state.inspectorOpen));
        }
    }

    function setFullscreen(enabled) {
        if (state.fullscreen === enabled) return;
        state.fullscreen = enabled;
        document.body.classList.toggle('arch-is-fullscreen', enabled);
        explorerRoot.classList.toggle('is-fullscreen', enabled);
        if (!enabled && document.fullscreenElement) {
            document.exitFullscreen?.().catch(() => {});
        }
        updateFullscreenButtons();
        requestAnimationFrame(() => {
            moveViewLens(getActiveViewBtn());
            fitToView();
        });
    }

    function getActiveViewBtn() {
        return viewButtons.find(b => b.dataset.archView === state.view) ?? viewButtons[0];
    }

    function moveViewLens(btn) {
        if (!viewLens || !viewBar || !btn || viewBar.offsetParent === null) return;
        const barRect = viewBar.getBoundingClientRect();
        const rect = btn.getBoundingClientRect();
        viewLens.style.width = `${rect.width}px`;
        viewLens.style.transform = `translate3d(${rect.left - barRect.left}px, 0, 0)`;
    }

    function renderLayerFilters() {
        if (!layerBar) return;
        const dark = isDark();
        const view = VIEWS[state.view];
        const presentLayers = new Set(Object.keys(view.positions).map(id => NODES[id].layer));
        const allSelected = [...presentLayers].every(id => state.activeLayers.has(id));

        const pills = [
            `<button type="button" class="arch-chip${allSelected ? ' is-on' : ''}" data-layer-all="true">${escapeHtml(t('allLayers'))}</button>`,
        ];
        for (const layerId of Object.keys(LAYERS)) {
            if (!presentLayers.has(layerId)) continue;
            const layer = LAYERS[layerId];
            const on = state.activeLayers.has(layerId);
            const dotColor = dark ? layer.color.dark : layer.color.light;
            pills.push(
                `<button type="button" class="arch-chip${on ? ' is-on' : ''}" data-layer-id="${layerId}" style="--chip-dot:${dotColor}">
                    <span class="arch-chip-dot" aria-hidden="true"></span>
                    <span>${escapeHtml(l(layer.name))}</span>
                </button>`
            );
        }
        layerBar.innerHTML = pills.join('');
    }

    function renderEdgeFilters() {
        if (!edgeBar) return;
        const dark = isDark();
        const items = [`<span class="arch-edge-heading">${escapeHtml(t('edgeLabel'))}</span>`];
        for (const et of Object.values(EDGE_TYPES)) {
            const on = state.activeEdges.has(et.id);
            const color = dark ? et.color.dark : et.color.light;
            items.push(
                `<button type="button" class="arch-edge-pill${on ? ' is-on' : ''}" data-edge-id="${et.id}" aria-pressed="${on}">
                    <svg width="22" height="10" viewBox="0 0 22 10" aria-hidden="true">
                        <line x1="1" y1="5" x2="18" y2="5" stroke="${color}" stroke-width="2.2" ${et.dash ? `stroke-dasharray="${et.dash}"` : ''} stroke-linecap="round"/>
                        <path d="M15 2 L20 5 L15 8" fill="none" stroke="${color}" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/>
                    </svg>
                    <span>${escapeHtml(l(et.label))}</span>
                </button>`
            );
        }
        edgeBar.innerHTML = items.join('');
    }

    function computeEdgePath(fromPos, toPos) {
        const fx = fromPos.x + NODE_W / 2;
        const fy = fromPos.y + NODE_H / 2;
        const tx = toPos.x + NODE_W / 2;
        const ty = toPos.y + NODE_H / 2;
        const dx = tx - fx;
        const dy = ty - fy;

        let x1, y1, x2, y2, c1x, c1y, c2x, c2y;

        if (Math.abs(dy) >= Math.abs(dx) * 0.55) {
            const down = dy >= 0;
            x1 = fx;
            y1 = down ? fromPos.y + NODE_H : fromPos.y;
            x2 = tx;
            y2 = down ? toPos.y - 6 : toPos.y + NODE_H + 6;
            const curve = Math.max(38, Math.abs(y2 - y1) * 0.46);
            c1x = x1;
            c1y = down ? y1 + curve : y1 - curve;
            c2x = x2;
            c2y = down ? y2 - curve : y2 + curve;
        } else {
            const right = dx >= 0;
            x1 = right ? fromPos.x + NODE_W : fromPos.x;
            y1 = fy;
            x2 = right ? toPos.x - 6 : toPos.x + NODE_W + 6;
            y2 = ty;
            const curve = Math.max(34, Math.abs(x2 - x1) * 0.44);
            c1x = right ? x1 + curve : x1 - curve;
            c1y = y1;
            c2x = right ? x2 - curve : x2 + curve;
            c2y = y2;
        }

        const midX = 0.125 * x1 + 0.375 * c1x + 0.375 * c2x + 0.125 * x2;
        const midY = 0.125 * y1 + 0.375 * c1y + 0.375 * c2y + 0.125 * y2;
        return {
            d: `M ${x1.toFixed(1)} ${y1.toFixed(1)} C ${c1x.toFixed(1)} ${c1y.toFixed(1)}, ${c2x.toFixed(1)} ${c2y.toFixed(1)}, ${x2.toFixed(1)} ${y2.toFixed(1)}`,
            midX,
            midY,
        };
    }

    function matchesSearch(node) {
        const q = state.search.trim().toLowerCase();
        if (!q) return true;
        const hay = [
            node.id,
            node.badge,
            node.title.en,
            node.title.zh,
            node.subtitle.en,
            node.subtitle.zh,
            node.summary.en,
            node.summary.zh,
            ...node.paths,
            ...node.contracts.en,
            ...node.contracts.zh,
        ]
            .join(' ')
            .toLowerCase();
        return hay.includes(q);
    }

    function renderGraph() {
        const view = VIEWS[state.view];
        const dark = isDark();
        if (viewHeading) viewHeading.textContent = l(view.title);
        if (viewSub) viewSub.textContent = l(view.subtitle);

        if (state.selectedNode && !view.positions[state.selectedNode]) {
            state.selectedNode = Object.keys(view.positions)[0] ?? null;
        }

        const connectedNodes = new Set();
        const connectedEdges = new Set();
        if (state.selectedNode) {
            connectedNodes.add(state.selectedNode);
            view.edges.forEach((edge, idx) => {
                if (!state.activeEdges.has(edge.type)) return;
                if (edge.from === state.selectedNode || edge.to === state.selectedNode) {
                    connectedEdges.add(idx);
                    connectedNodes.add(edge.from);
                    connectedNodes.add(edge.to);
                }
            });
        }

        const hasSearch = state.search.trim().length > 0;
        const cardFill = dark ? '#131b2c' : '#ffffff';
        const cardSelectedFill = dark ? '#19253e' : '#ffffff';
        const cardShadowFill = dark ? 'rgba(0, 0, 0, 0.34)' : 'rgba(15, 29, 54, 0.08)';
        const textPrimary = dark ? '#f1f5fb' : '#111827';
        const textMuted = dark ? '#9fb0cb' : '#52627a';
        const labelBg = dark ? '#0d1422' : '#f7faff';

        const markers = Object.values(EDGE_TYPES)
            .map(et => {
                const c = dark ? et.color.dark : et.color.light;
                return `<marker id="arrow-${et.id}" viewBox="0 0 10 10" refX="7.5" refY="5" markerWidth="6.5" markerHeight="6.5" orient="auto-start-reverse">
                    <path d="M 1 1.5 L 8.5 5 L 1 8.5 z" fill="${c}"/>
                </marker>`;
            })
            .join('');

        const lanesHtml = view.swimlanes
            .map(lane => {
                const meta = LAYERS[lane.layer];
                const visible = state.activeLayers.has(lane.layer);
                const fill = dark ? meta.bg.dark : meta.bg.light;
                const stroke = dark ? meta.border.dark : meta.border.light;
                const accent = dark ? meta.color.dark : meta.color.light;
                return `<g class="arch-lane${visible ? '' : ' is-dim'}" data-lane="${lane.layer}" pointer-events="none">
                    <rect x="20" y="${lane.y}" width="${view.width - 40}" height="${lane.h}" rx="20" fill="${fill}" stroke="${stroke}" stroke-width="1.2"/>
                    <rect x="34" y="${lane.y + 12}" width="6" height="14" rx="3" fill="${accent}"/>
                    <text x="48" y="${lane.y + 23}" fill="${accent}" font-size="11.5" font-weight="700" font-family="var(--font-mono)" letter-spacing="0.04em">${escapeHtml(l(meta.name).toUpperCase())}</text>
                </g>`;
            })
            .join('');

        const showDenseLabels = view.id !== 'system' && view.id !== 'full';

        const edgesHtml = view.edges
            .map((edge, idx) => {
                if (!state.activeEdges.has(edge.type)) return '';
                const fromPos = view.positions[edge.from];
                const toPos = view.positions[edge.to];
                if (!fromPos || !toPos) return '';
                const fromNode = NODES[edge.from];
                const toNode = NODES[edge.to];
                const layerActive = state.activeLayers.has(fromNode.layer) && state.activeLayers.has(toNode.layer);
                const et = EDGE_TYPES[edge.type];
                const color = dark ? et.color.dark : et.color.light;
                const geom = computeEdgePath(fromPos, toPos);
                const isSelectedEdge = state.selectedNode && connectedEdges.has(idx);
                const isDim = !layerActive || (state.selectedNode && !isSelectedEdge);
                const edgeLabel = edge.label ? l(edge.label) : '';
                const showLabel = edgeLabel && (isSelectedEdge || (!state.selectedNode && showDenseLabels));
                const labelW = showLabel ? Math.max(58, edgeLabel.length * 6.8 + 16) : 0;

                return `<g class="arch-edge${isSelectedEdge ? ' is-highlighted' : ''}${isDim ? ' is-dim' : ''}" data-edge-type="${edge.type}" pointer-events="none">
                    <path d="${geom.d}" fill="none" stroke="${color}" stroke-width="${isSelectedEdge ? 2.6 : 1.65}" ${et.dash ? `stroke-dasharray="${et.dash}"` : ''} marker-end="url(#arrow-${et.id})" stroke-linecap="round"/>
                    ${
                        showLabel
                            ? `<g transform="translate(${geom.midX.toFixed(1)}, ${geom.midY.toFixed(1)})">
                                <rect x="${(-labelW / 2).toFixed(1)}" y="-10" width="${labelW.toFixed(1)}" height="20" rx="10" fill="${labelBg}" stroke="${color}" stroke-opacity="0.42" stroke-width="1"/>
                                <text x="0" y="3.5" text-anchor="middle" fill="${textPrimary}" font-size="10.2" font-weight="600" font-family="var(--font-mono)">${escapeHtml(edgeLabel)}</text>
                            </g>`
                            : ''
                    }
                </g>`;
            })
            .join('');

        const nodesHtml = Object.entries(view.positions)
            .map(([id, pos]) => {
                const node = NODES[id];
                const layer = LAYERS[node.layer];
                const accent = dark ? layer.color.dark : layer.color.light;
                const border = dark ? layer.border.dark : layer.border.light;
                const isSelected = state.selectedNode === id;
                const isNeighbor = state.selectedNode && connectedNodes.has(id);
                const layerOn = state.activeLayers.has(node.layer);
                const searchHit = matchesSearch(node);
                const isDim = !layerOn || (hasSearch && !searchHit) || (state.selectedNode && !isNeighbor);
                const badgeText = node.badge;
                const badgeW = Math.max(54, badgeText.length * 6.4 + 14);

                return `<g class="arch-node${isSelected ? ' is-selected' : ''}${isDim ? ' is-dim' : ''}${hasSearch && searchHit ? ' is-match' : ''}"
                    data-node-id="${id}"
                    tabindex="0"
                    role="button"
                    aria-label="${escapeHtml(l(node.title))}"
                    transform="translate(${pos.x}, ${pos.y})">
                    <rect x="0" y="4" width="${NODE_W}" height="${NODE_H}" rx="16" fill="${cardShadowFill}" pointer-events="none"/>
                    ${
                        isSelected
                            ? `<rect x="-5" y="-5" width="${NODE_W + 10}" height="${NODE_H + 10}" rx="20" fill="none" stroke="${accent}" stroke-width="2.2" stroke-opacity="0.72" pointer-events="none"/>`
                            : ''
                    }
                    <rect class="arch-node-bg" x="0" y="0" width="${NODE_W}" height="${NODE_H}" rx="16"
                        fill="${isSelected ? cardSelectedFill : cardFill}"
                        stroke="${isSelected ? accent : border}"
                        stroke-width="${isSelected ? 2 : 1.35}"/>
                    <rect x="0" y="14" width="4.5" height="${NODE_H - 28}" rx="2.25" fill="${accent}" pointer-events="none"/>
                    <rect x="14" y="11" width="${badgeW}" height="18" rx="9" fill="${accent}" fill-opacity="${dark ? 0.20 : 0.13}" pointer-events="none"/>
                    <text x="${14 + badgeW / 2}" y="23.5" text-anchor="middle" fill="${accent}" font-size="9.8" font-weight="700" font-family="var(--font-mono)" pointer-events="none">${escapeHtml(badgeText)}</text>
                    <text x="14" y="48" fill="${textPrimary}" font-size="13.2" font-weight="720" font-family="var(--font-sans)" pointer-events="none">${escapeHtml(truncate(l(node.title), 26))}</text>
                    <text x="14" y="66.5" fill="${textMuted}" font-size="10.8" font-weight="500" font-family="var(--font-mono)" pointer-events="none">${escapeHtml(truncate(l(node.subtitle), 32))}</text>
                </g>`;
            })
            .join('');

        // Zero SVG Gaussian blur filters — crisp vector cards composite at 60/120fps!
        svg.innerHTML = `
            <defs>${markers}</defs>
            <g id="arch-viewport">
                <g class="arch-lanes">${lanesHtml}</g>
                <g class="arch-edges">${edgesHtml}</g>
                <g class="arch-nodes">${nodesHtml}</g>
            </g>
        `;

        viewportEl = svg.querySelector('#arch-viewport');
        applyTransformNow(true);
    }

    function applyTransformNow(updateZoomText = false) {
        if (viewportEl) {
            viewportEl.style.transform = `translate3d(${state.tx.toFixed(1)}px, ${state.ty.toFixed(1)}px, 0) scale(${state.scale.toFixed(4)})`;
        }
        if (updateZoomText && zoomReadout) {
            zoomReadout.textContent = `${Math.round(state.scale * 100)}%`;
        }
    }

    function scheduleTransform(updateZoomText = false) {
        if (updateZoomText) state.needsZoomText = true;
        if (state.transformRaf) return;
        state.transformRaf = requestAnimationFrame(() => {
            state.transformRaf = 0;
            applyTransformNow(state.needsZoomText);
            state.needsZoomText = false;
        });
    }

    function fitToView(padding = 28) {
        const view = VIEWS[state.view];
        const rect = stage.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        const padTop = state.fullscreen ? 84 : padding;
        const padBottom = state.fullscreen ? 68 : padding;
        const padRight = state.fullscreen && state.inspectorOpen && rect.width > 960 ? 390 : padding;
        const availW = Math.max(240, rect.width - padding - padRight);
        const availH = Math.max(200, rect.height - padTop - padBottom);
        const scaleX = availW / view.width;
        const scaleY = availH / view.height;
        state.scale = clamp(Math.min(scaleX, scaleY, 1.15), 0.30, 1.45);
        state.tx = padding + (availW - view.width * state.scale) / 2;
        state.ty = padTop + (availH - view.height * state.scale) / 2;
        applyTransformNow(true);
    }

    function centerOnNode(nodeId, targetScale) {
        const view = VIEWS[state.view];
        const pos = view.positions[nodeId];
        if (!pos) return;
        const rect = stage.getBoundingClientRect();
        if (!rect.width || !rect.height) return;
        if (targetScale) {
            state.scale = clamp(targetScale, 0.45, 1.5);
        }
        const cx = pos.x + NODE_W / 2;
        const cy = pos.y + NODE_H / 2;
        const offsetX = state.fullscreen && state.inspectorOpen && rect.width > 960 ? -170 : 0;
        state.tx = rect.width / 2 + offsetX - cx * state.scale;
        state.ty = rect.height / 2 - cy * state.scale;
        applyTransformNow(true);
    }

    function renderInspector() {
        if (!inspector) return;
        const node = state.selectedNode ? NODES[state.selectedNode] : null;
        if (!node) {
            inspector.innerHTML = `
                <div class="arch-inspector-empty">
                    <h3>${escapeHtml(t('inspectorEmptyTitle'))}</h3>
                    <p>${escapeHtml(t('inspectorEmptyDesc'))}</p>
                </div>`;
            return;
        }

        const dark = isDark();
        const layer = LAYERS[node.layer];
        const accent = dark ? layer.color.dark : layer.color.light;
        const view = VIEWS[state.view];
        const inbound = view.edges.filter(e => e.to === node.id);
        const outbound = view.edges.filter(e => e.from === node.id);

        const renderDepList = (edges, key) => {
            if (!edges.length) return `<p class="arch-empty-note">${escapeHtml(t('inspectorNone'))}</p>`;
            return `<div class="arch-dep-list">${edges
                .map(edge => {
                    const target = NODES[edge[key]];
                    const et = EDGE_TYPES[edge.type];
                    const etColor = dark ? et.color.dark : et.color.light;
                    return `<button type="button" class="arch-dep-chip" data-jump-node="${target.id}" title="${escapeHtml(t('inspectorJump'))}">
                        <span class="arch-dep-dot" style="background:${etColor}" aria-hidden="true"></span>
                        <span class="arch-dep-name">${escapeHtml(l(target.title))}</span>
                        <span class="arch-dep-rel">${escapeHtml(edge.label ? l(edge.label) : l(et.label))}</span>
                    </button>`;
                })
                .join('')}</div>`;
        };

        const pathsHtml = node.paths
            .map(p => {
                const isFile = p.includes('.');
                const url = `${REPO_BASE}/${isFile ? 'blob' : 'tree'}/main/${p}`;
                return `<a class="arch-path-link" href="${url}" target="_blank" rel="noopener noreferrer">
                    <code>${escapeHtml(p)}</code>
                    <span aria-hidden="true">↗</span>
                </a>`;
            })
            .join('');

        const contractsHtml = (node.contracts[state.lang] ?? node.contracts.en)
            .map(c => `<li>${escapeHtml(c)}</li>`)
            .join('');

        inspector.innerHTML = `
            <div class="arch-inspector-head">
                <div class="arch-inspector-badges">
                    <span class="arch-layer-pill" style="--pill-color:${accent}">
                        <span class="arch-chip-dot" aria-hidden="true"></span>
                        ${escapeHtml(l(layer.name))}
                    </span>
                    <span class="arch-tech-pill">${escapeHtml(node.badge)}</span>
                </div>
                <h3>${escapeHtml(l(node.title))}</h3>
                <p class="arch-inspector-sub">${escapeHtml(l(node.subtitle))}</p>
            </div>

            <p class="arch-inspector-summary">${escapeHtml(l(node.summary))}</p>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorContracts'))}</h4>
                <ul class="arch-contract-list">${contractsHtml}</ul>
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorPaths'))}</h4>
                <div class="arch-path-list">${pathsHtml}</div>
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorInbound'))} (${inbound.length})</h4>
                ${renderDepList(inbound, 'from')}
            </div>

            <div class="arch-inspector-section">
                <h4>${escapeHtml(t('inspectorOutbound'))} (${outbound.length})</h4>
                ${renderDepList(outbound, 'to')}
            </div>
        `;
    }

    function renderTourBar() {
        if (!tourCard) return;
        if (state.tourIndex < 0 || state.tourIndex >= TOUR_STEPS.length) {
            tourCard.hidden = true;
            return;
        }
        const step = TOUR_STEPS[state.tourIndex];
        tourCard.hidden = false;
        if (tourStepTitle) tourStepTitle.textContent = l(step.title);
        if (tourStepBody) tourStepBody.textContent = l(step.body);
        if (tourCounter) tourCounter.textContent = `${state.tourIndex + 1} / ${TOUR_STEPS.length}`;
        if (tourPrevBtn) tourPrevBtn.disabled = state.tourIndex === 0;
        if (tourNextBtn) {
            tourNextBtn.textContent =
                state.tourIndex === TOUR_STEPS.length - 1 ? t('tourFinish') : t('tourNext');
        }
    }

    function goToTourStep(index) {
        if (index < 0 || index >= TOUR_STEPS.length) {
            state.tourIndex = -1;
            renderTourBar();
            return;
        }
        state.tourIndex = index;
        const step = TOUR_STEPS[index];
        if (state.view !== step.view) {
            setView(step.view, false);
        }
        state.selectedNode = step.node;
        state.activeLayers = new Set(Object.keys(LAYERS));
        if (state.fullscreen) {
            state.inspectorOpen = true;
            updateFullscreenButtons();
        }
        renderLayerFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        centerOnNode(step.node, Math.max(state.scale, 0.92));
        updateHash();
    }

    function setView(viewId, shouldFit = true) {
        if (!VIEWS[viewId]) return;
        state.view = viewId;
        state.activeLayers = new Set(Object.keys(LAYERS));
        for (const btn of viewButtons) {
            const active = btn.dataset.archView === viewId;
            btn.setAttribute('aria-pressed', String(active));
        }
        moveViewLens(getActiveViewBtn());
        renderLayerFilters();
        renderGraph();
        if (shouldFit) fitToView();
        renderInspector();
        updateHash();
    }

    function exportCurrentSvg() {
        const view = VIEWS[state.view];
        const dark = isDark();
        const clone = svg.cloneNode(true);
        const vp = clone.querySelector('#arch-viewport');
        if (vp) {
            vp.removeAttribute('style');
            vp.setAttribute('transform', 'translate(0, 0) scale(1)');
        }
        clone.setAttribute('xmlns', 'http://www.w3.org/2000/svg');
        clone.setAttribute('viewBox', `0 0 ${view.width} ${view.height}`);
        clone.setAttribute('width', String(view.width));
        clone.setAttribute('height', String(view.height));

        const bg = document.createElementNS('http://www.w3.org/2000/svg', 'rect');
        bg.setAttribute('width', String(view.width));
        bg.setAttribute('height', String(view.height));
        bg.setAttribute('rx', '24');
        bg.setAttribute('fill', dark ? '#0a0f1a' : '#edf2f8');
        clone.insertBefore(bg, clone.firstChild);

        const styleEl = document.createElementNS('http://www.w3.org/2000/svg', 'style');
        styleEl.textContent = `
            :root {
                --font-sans: "Inter", -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", sans-serif;
                --font-mono: "JetBrains Mono", ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
            }
            .is-dim { opacity: 0.22; }
        `;
        clone.insertBefore(styleEl, clone.firstChild);

        const serialized = new XMLSerializer().serializeToString(clone);
        const blob = new Blob([serialized], { type: 'image/svg+xml;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `tml-pocket-architecture-${state.view}-${dark ? 'dark' : 'light'}.svg`;
        document.body.appendChild(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
    }

    // Event bindings
    for (const btn of viewButtons) {
        btn.addEventListener('click', () => {
            state.tourIndex = -1;
            renderTourBar();
            setView(btn.dataset.archView, true);
        });
    }

    for (const btn of fsToggleBtns) {
        btn.addEventListener('click', () => setFullscreen(!state.fullscreen));
    }

    heroFsBtn?.addEventListener('click', () => {
        setView('full', false);
        setFullscreen(true);
    });

    nativeFsBtn?.addEventListener('click', () => {
        if (!document.fullscreenElement) {
            if (!state.fullscreen) setFullscreen(true);
            document.documentElement.requestFullscreen?.().catch(() => {});
        } else {
            document.exitFullscreen?.().catch(() => {});
        }
    });

    inspectorToggleBtn?.addEventListener('click', () => {
        state.inspectorOpen = !state.inspectorOpen;
        updateFullscreenButtons();
    });

    searchInput?.addEventListener('input', () => {
        state.search = searchInput.value;
        renderGraph();
    });

    searchInput?.addEventListener('keydown', e => {
        if (e.key !== 'Enter') return;
        const view = VIEWS[state.view];
        const firstMatch = Object.keys(view.positions).find(id => matchesSearch(NODES[id]));
        if (firstMatch) {
            state.selectedNode = firstMatch;
            if (state.fullscreen) {
                state.inspectorOpen = true;
                updateFullscreenButtons();
            }
            renderGraph();
            renderInspector();
            centerOnNode(firstMatch, Math.max(state.scale, 0.95));
            updateHash();
        }
    });

    layerBar?.addEventListener('click', e => {
        const allBtn = e.target.closest('[data-layer-all]');
        if (allBtn) {
            state.activeLayers = new Set(Object.keys(LAYERS));
            renderLayerFilters();
            renderGraph();
            return;
        }
        const btn = e.target.closest('[data-layer-id]');
        if (!btn) return;
        const id = btn.dataset.layerId;
        if (state.activeLayers.has(id) && state.activeLayers.size > 1) {
            state.activeLayers.delete(id);
        } else {
            state.activeLayers.add(id);
        }
        renderLayerFilters();
        renderGraph();
    });

    edgeBar?.addEventListener('click', e => {
        const btn = e.target.closest('[data-edge-id]');
        if (!btn) return;
        const id = btn.dataset.edgeId;
        if (state.activeEdges.has(id) && state.activeEdges.size > 1) {
            state.activeEdges.delete(id);
        } else {
            state.activeEdges.add(id);
        }
        renderEdgeFilters();
        renderGraph();
    });

    svg.addEventListener('click', e => {
        const nodeEl = e.target.closest('[data-node-id]');
        if (nodeEl) {
            const id = nodeEl.dataset.nodeId;
            state.selectedNode = state.selectedNode === id ? null : id;
            if (state.fullscreen && state.selectedNode) {
                state.inspectorOpen = true;
                updateFullscreenButtons();
            }
            renderGraph();
            renderInspector();
            updateHash();
            return;
        }
        if (!state.movedDuringDrag) {
            state.selectedNode = null;
            renderGraph();
            renderInspector();
            updateHash();
        }
    });

    svg.addEventListener('keydown', e => {
        const nodeEl = e.target.closest('[data-node-id]');
        if (!nodeEl) return;
        if (e.key === 'Enter' || e.key === ' ') {
            e.preventDefault();
            state.selectedNode = nodeEl.dataset.nodeId;
            renderGraph();
            renderInspector();
            updateHash();
        }
    });

    inspector?.addEventListener('click', e => {
        const jumpBtn = e.target.closest('[data-jump-node]');
        if (!jumpBtn) return;
        const targetId = jumpBtn.dataset.jumpNode;
        if (!NODES[targetId]) return;
        state.selectedNode = targetId;
        renderGraph();
        renderInspector();
        centerOnNode(targetId);
        updateHash();
    });

    // High-FPS GPU Pan & Zoom
    stage.addEventListener('pointerdown', e => {
        if (e.target.closest('[data-node-id]') || e.target.closest('button')) return;
        state.dragging = true;
        state.movedDuringDrag = false;
        state.dragStart = { x: e.clientX, y: e.clientY, tx: state.tx, ty: state.ty };
        stage.classList.add('is-grabbing');
        stage.setPointerCapture?.(e.pointerId);
    });

    stage.addEventListener('pointermove', e => {
        if (!state.dragging) return;
        const dx = e.clientX - state.dragStart.x;
        const dy = e.clientY - state.dragStart.y;
        if (!state.movedDuringDrag && Math.hypot(dx, dy) > 4) state.movedDuringDrag = true;
        state.tx = state.dragStart.tx + dx;
        state.ty = state.dragStart.ty + dy;
        scheduleTransform(false);
    });

    const endDrag = e => {
        if (!state.dragging) return;
        state.dragging = false;
        stage.classList.remove('is-grabbing');
        stage.releasePointerCapture?.(e.pointerId);
    };
    stage.addEventListener('pointerup', endDrag);
    stage.addEventListener('pointercancel', endDrag);

    // Direct wheel zoom in Full Screen; Ctrl/Cmd + wheel zoom in inline mode
    stage.addEventListener(
        'wheel',
        e => {
            if (!state.fullscreen && !e.ctrlKey && !e.metaKey) return;
            e.preventDefault();
            const rect = stage.getBoundingClientRect();
            const mx = e.clientX - rect.left;
            const my = e.clientY - rect.top;
            const delta = clamp(-e.deltaY, -120, 120);
            const factor = Math.exp(delta * 0.0018);
            zoomAt(mx, my, state.scale * factor);
        },
        { passive: false }
    );

    function zoomAt(mx, my, nextScale) {
        const clamped = clamp(nextScale, 0.25, 2.2);
        const ratio = clamped / state.scale;
        state.tx = mx - (mx - state.tx) * ratio;
        state.ty = my - (my - state.ty) * ratio;
        state.scale = clamped;
        scheduleTransform(true);
    }

    document.getElementById('arch-zoom-in')?.addEventListener('click', () => {
        const r = stage.getBoundingClientRect();
        zoomAt(r.width / 2, r.height / 2, state.scale * 1.2);
    });
    document.getElementById('arch-zoom-out')?.addEventListener('click', () => {
        const r = stage.getBoundingClientRect();
        zoomAt(r.width / 2, r.height / 2, state.scale / 1.2);
    });
    document.getElementById('arch-zoom-fit')?.addEventListener('click', () => fitToView());
    document.getElementById('arch-reset')?.addEventListener('click', () => {
        state.search = '';
        if (searchInput) searchInput.value = '';
        state.activeLayers = new Set(Object.keys(LAYERS));
        state.activeEdges = new Set(Object.keys(EDGE_TYPES));
        state.selectedNode = null;
        state.tourIndex = -1;
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
        renderTourBar();
        fitToView();
        updateHash();
    });
    document.getElementById('arch-export-svg')?.addEventListener('click', exportCurrentSvg);

    copyLinkBtn?.addEventListener('click', async () => {
        updateHash();
        try {
            await navigator.clipboard.writeText(location.href);
            const original = copyLinkBtn.textContent;
            copyLinkBtn.textContent = t('copied');
            setTimeout(() => {
                copyLinkBtn.textContent = original;
            }, 1600);
        } catch {
            // Clipboard blocked
        }
    });

    // Keyboard shortcuts: F toggles Full Screen, Esc exits Full Screen
    window.addEventListener('keydown', e => {
        const tag = document.activeElement?.tagName;
        const typing = tag === 'INPUT' || tag === 'TEXTAREA' || document.activeElement?.isContentEditable;
        if (e.key === 'Escape' && state.fullscreen) {
            e.preventDefault();
            setFullscreen(false);
        } else if (!typing && (e.key === 'f' || e.key === 'F') && !e.ctrlKey && !e.metaKey && !e.altKey) {
            e.preventDefault();
            setFullscreen(!state.fullscreen);
        }
    });

    // Guided tour bindings
    const launchTour = () => {
        if (!state.fullscreen) {
            document.getElementById('explorer')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }
        goToTourStep(0);
    };
    startTourBtn?.addEventListener('click', launchTour);
    heroTourBtn?.addEventListener('click', launchTour);
    tourPrevBtn?.addEventListener('click', () => goToTourStep(state.tourIndex - 1));
    tourNextBtn?.addEventListener('click', () => goToTourStep(state.tourIndex + 1));
    tourCloseBtn?.addEventListener('click', () => {
        state.tourIndex = -1;
        renderTourBar();
    });

    langToggle?.addEventListener('click', () => {
        state.lang = state.lang === 'zh' ? 'en' : 'zh';
        try {
            localStorage.setItem(LANG_KEY, state.lang === 'zh' ? 'zh-CN' : 'en');
        } catch {
            // Storage unavailable
        }
        applyTranslations();
    });

    const themeObserver = new MutationObserver(() => {
        renderLayerFilters();
        renderEdgeFilters();
        renderGraph();
        renderInspector();
    });
    themeObserver.observe(document.documentElement, {
        attributes: true,
        attributeFilter: ['data-theme'],
    });

    let resizeRaf = 0;
    window.addEventListener('resize', () => {
        if (resizeRaf) return;
        resizeRaf = requestAnimationFrame(() => {
            resizeRaf = 0;
            moveViewLens(getActiveViewBtn());
            if (state.fullscreen) fitToView();
        });
    });

    // Initial render
    applyTranslations();
    setView(state.view, true);
    requestAnimationFrame(() => {
        fitToView();
        moveViewLens(getActiveViewBtn());
    });

    function clamp(v, min, max) {
        return v < min ? min : v > max ? max : v;
    }

    function truncate(str, max) {
        if (!str || str.length <= max) return str;
        return `${str.slice(0, max - 1)}…`;
    }

    function escapeHtml(value) {
        return String(value).replace(/[&<>"']/g, ch => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[ch]));
    }
})();
