package app.com.tmlpocket.feature.launcher

import android.content.res.Resources
import java.io.BufferedInputStream
import org.json.JSONObject
import org.tukaani.xz.XZInputStream

internal class LauncherStrings(private val resources: Resources) {
    private val bundle: Bundle by lazy { loadBundle(resources) }
    private val fields = Regex("\\{\\w+\\}")

    private class Bundle(
        val english: Map<String, String>,
        val russian: Map<String, String>,
        val spanish: Map<String, String>,
        val portuguese: Map<String, String>,
    )

    private class MessageTemplate(val key: String, fields: Regex) {
        val names = fields.findAll(key).map { it.value }.toList()
        val prefix = key.substringBefore('{')
        val pattern = Regex(fields.split(key).joinToString("(.+?)") { Regex.escape(it) })
    }

    private val nativeMessages by lazy {
        val progressMessages = setOf(
            "{source} 请求失败（HTTP {code}），请重试", "正在从 {source} 下载 {release}…",
            "正在下载工坊内容 · {size}", "正在下载 {release} · {size}", "正在读取文件 {current} / {total}…",
            "正在准备字体和音效（{current}/{total}）…", "正在准备音乐（{current}/{total}）…",
            "正在转换音乐（{current}/{total}）…", "正在转换贴图、字体和音效（{current}/{total}）…",
            "无法读取所选文件：{detail}", "已登录：{detail}", "无法清理 {detail}",
            "未知启动器操作：{detail}", "操作失败（{detail}）", "正在解压：{detail}",
            "跳过无效文件名：{detail}", "不支持的设置项：{detail}",
        )
        (bundle.english.keys.asSequence() + extraEnglish.keys.asSequence())
            .distinct()
            .filter { "{detail}" in it || it in progressMessages }
            .map { MessageTemplate(it, fields) }.sortedByDescending { it.prefix.length }.toList()
    }

    fun translate(language: String, source: String): String {
        if (language == "zh") return source
        val b = bundle
        val catalog = when (language) {
            "ru" -> b.russian
            "es" -> b.spanish
            "pt" -> b.portuguese
            else -> b.english
        }
        catalog[source]?.let { return it }
        if (language == "ru") extraRussian[source]?.let { return it }
        b.english[source]?.let { return it }
        extraEnglish[source]?.let { return it }
        if (source.any { it in '\u3400'..'\u9fff' }) {
            for (template in nativeMessages) {
                if (!source.startsWith(template.prefix)) continue
                val match = template.pattern.matchEntire(source) ?: continue
                val translated = catalog[template.key]
                    ?: (if (language == "ru") extraRussian[template.key] else null)
                    ?: b.english[template.key]
                    ?: extraEnglish[template.key]
                    ?: continue
                return fields.replace(translated) { match.groupValues[template.names.indexOf(it.value) + 1] }
            }
        }
        return source
    }

    companion object {
        @Volatile private var cached: Bundle? = null

        private val extraEnglish: Map<String, String> = mapOf(
            // Manage section (Mods, Packs, Players, Worlds, Textures, Files)
            "角色管理" to "Players",
            "世界管理" to "Worlds",
            "未匹配到唯一工坊项目" to "No unique Workshop match",
            "工坊查询失败" to "Workshop query failed",
            "无兼容版本" to "No compatible version",
            "本地模组已更改，请重新检查更新" to "The local mod has changed. Check for updates again.",
            "工坊匹配已更改，请重新检查更新" to "The Workshop match has changed. Check for updates again.",
            "已安装模组的工坊来源不同或未知，请通过模组管理检查更新" to "The installed mod has a different or unknown Workshop source. Check for updates in Mods.",
            "重复模组" to "Duplicate mods",
            "请先关闭游戏和服务器，再管理存档。" to "Close the game and server before managing saves.",
            "存档已损坏或版本不受支持" to "Corrupt or unsupported save",
            "地图预览" to "Map preview",
            "查看物品" to "View items",
            "收起" to "Collapse",
            "地图管理" to "Worlds",
            "角色存档" to "Players",
            "世界存档" to "Worlds",
            "搜索已安装模组" to "Search installed mods",
            "体积" to "Size",
            "最近更新" to "Recently Updated",
            "全部禁用" to "Disable All",
            "卡片视图" to "Card View",
            "紧凑视图" to "Compact View",
            "还没有本地模组" to "No local mods yet",
            "可在模组浏览器下载，或点击右上角导入本地 .tmod 文件。" to "Download from the Mod Browser or tap Import in the top-right to add local .tmod files.",
            "将启用当前实例中的所有本地模组。" to "All local mods in the current instance will be enabled.",
            "将禁用当前实例中的所有本地模组。" to "All local mods in the current instance will be disabled.",
            "正在读取存档…" to "Loading saves…",
            "当前实例没有角色存档。" to "No player saves in the current instance.",
            "当前实例没有世界存档。" to "No world saves in the current instance.",
            "将永久删除以下存档及其关联文件。" to "The following saves and their associated files will be permanently deleted.",
            "无法读取当前实例。" to "Cannot read current instance.",
            "正在删除…" to "Deleting…",
            "已删除存档数" to "Saves deleted",
            "已导入存档数" to "Saves imported",
            "导入存档" to "Import Saves",
            "角色、地图、ZIP 或文件夹" to "Players, worlds, ZIP, or folder",
            "存档已导入。" to "Saves imported.",
            "无法读取 favorites.json，存档暂时只读。修复文件后请刷新。" to "Cannot read favorites.json. Saves are read-only. Repair the file and refresh.",
            "Vulkan 驱动已导入并设为当前驱动。" to "Vulkan driver imported and selected.",
            "最多可选择 100 项" to "You can select up to 100 items",
            "导入存档 · ZIP 或文件夹" to "Import Saves · ZIP or folder",
            "可多选 .plr、.wld 和配套文件。ZIP 或文件夹请另行导入，会覆盖同名存档。" to "Select multiple .plr, .wld, and companion files. Import ZIPs or folders separately; matching names will be overwritten.",
            "仅导入 Players 和 Worlds 中的存档，同名文件会被覆盖。" to "Only saves in Players and Worlds will be imported; matching filenames will be overwritten.",
            "缺失" to "Missing",
            "版本不足" to "Outdated",
            "未启用" to "Disabled",
            "可选" to "Optional",
            "必需" to "Required",
            "工坊项目读取失败，请重试。" to "Failed to load Workshop item. Please retry.",
            "已有下载任务" to "Already in downloads",
            "读取评论失败" to "Failed to load comments",
            "再次点击确认删除" to "Tap again to delete",

            // Players / Worlds preview & map cards
            "背包" to "Inventory",
            "猪猪存钱罐" to "Piggy Bank",
            "保险箱" to "Safe",
            "虚空袋" to "Void Vault",
            "护卫熔炉" to "Defender's Forge",
            "无法读取角色存档" to "Cannot read player save",
            "角色名称" to "Player Name",
            "确认删除角色？" to "Delete this player?",
            "查看装备" to "View Equipment",
            "游戏时间" to "Play Time",
            "经典" to "Classic",
            "中核" to "Mediumcore",
            "硬核" to "Hardcore",
            "旅行" to "Journey",
            "专家" to "Expert",
            "大师" to "Master",
            "复仇" to "Revengeance",
            "死亡" to "Death",
            "模组数据不完整" to "Incomplete mod data",
            "离线预览" to "Offline Preview",
            "使用该角色进入游戏，保存并退出后同步角色数据" to "Enter the game with this player, save, and exit to sync full data",
            "已收藏" to "Favorited",
            "穿戴装备" to "Equipped Gear",
            "只读" to "Read-only",
            "未能生成翅膀预览" to "Could not generate wing preview",
            "正在试穿…" to "Trying on…",
            "试穿中，不改存档" to "Previewing (save untouched)",
            "翅膀已显示" to "Wings visible",
            "翅膀已隐藏" to "Wings hidden",
            "已装备，翅膀未显示" to "Equipped, wings not shown",
            "尚无模组索引" to "No mod index yet",
            "未识别到翅膀" to "No wings detected",
            "试穿预览" to "Try-on Preview",
            "游戏快照" to "In-game Snapshot",
            "恢复原样" to "Restore",
            "试穿翅膀" to "Try Wings",
            "仅预览，不改存档" to "Preview only, does not modify save",
            "读取物品失败" to "Failed to load items",
            "未读取到穿戴装备" to "No equipped gear found",
            "翅膀" to "Wings",
            "已隐藏" to "Hidden",
            "物品详情" to "Item Details",
            "暂无物品" to "No item selected",
            "物品说明" to "Description",
            "头部" to "Head",
            "上身" to "Body",
            "腿部" to "Legs",
            "头部装备" to "Head Gear",
            "身体装备" to "Body Gear",
            "腿部装备" to "Leg Gear",
            "该物品暂无额外说明。" to "No additional description for this item.",
            "该物品没有额外说明。" to "No additional description for this item.",
            "套装奖励预览" to "Set Bonus Preview",
            "套装奖励" to "Set Bonus",
            "部分效果待同步。用此角色进入世界并保存退出后可更新。" to "Some effects need syncing. Enter a world with this player, save, and exit to update.",
            "世界名称" to "World Name",
            "确认删除世界？" to "Delete this world?",
            "小" to "Small",
            "中" to "Medium",
            "大" to "Large",
            "世界预览" to "World Preview",
            "世界存档已损坏或格式不受支持。" to "World save is corrupted or unsupported.",
            "复制种子" to "Copy Seed",
            "已复制种子" to "Seed copied",
            "游戏全图配色" to "In-game Map Palette",
            "离线估色 · 进入世界并保存退出后同步游戏配色" to "Offline colors · Enter the world, save, and exit to sync in-game colors",
            "全图" to "Full Map",
            "出生点" to "Spawn",
            "无法读取地图，请检查存档。" to "Cannot read map; check the save file.",
            "正在读取地图…" to "Loading map…",
            "单指拖动 · 双指缩放 · 双击放大" to "Drag to pan · Pinch to zoom · Double-tap to zoom in",

            // Settings, Controls, Logs, Crash & Flow Background
            "存档备份、仅 Wi-Fi 下载与缓存清理" to "Save backups, Wi-Fi-only downloads, and cache cleanup",
            "清空" to "Clear",
            "基础提速开关" to "Core Speed Boosts",
            "收起液态玻璃设置" to "Hide Liquid Glass Settings",
            "液态玻璃质感" to "Liquid Glass Feel",
            "高光强度" to "Highlight Intensity",
            "调整渐变背景" to "Customize Gradient",
            "渐变频率" to "Flow Speed",
            "淡化程度" to "Fade Amount",
            "渐变颜色" to "Gradient Colors",
            "背景操作" to "Background Actions",
            "存储模式" to "Storage Mode",
            "打开" to "Open",
            "控件纹理" to "Control Textures",
            "默认纹理" to "Default Textures",
            "错误" to "Error",
            "信息" to "Info",
            "暂无日志内容。" to "No log entries yet.",
            "游戏上次异常退出" to "Game Crashed Last Time",
            "已复制诊断报告" to "Diagnostic report copied",
            "已复制日志" to "Logs copied",
            "缓存已清理" to "Cache cleared",
            "启动器图形引擎 (libtml_ui.so) 未加载。" to "Launcher graphics engine (libtml_ui.so) failed to load.",
            "渲染器插件" to "Renderer Plugins",
            "调整液态玻璃" to "Customize Liquid Glass",
            "保持画面比例" to "Keep Aspect Ratio",
            "保持画面比例（防拉伸）" to "Keep aspect ratio (no stretch)",
            "自定义分辨率与屏幕比例不同时居中加黑边防拉伸（如 800×600、1280×720）" to "Center non-native custom resolutions (e.g. 800×600, 1280×720) with black bars instead of stretching",
            "使用非屏幕比例的自定义分辨率（如 800×600、1280×720）时居中显示黑边，避免画面拉伸；百分比缩放和 UI 独立缩放模式下不生效。" to "Letterbox/pillarbox non-native custom resolutions (e.g. 800×600, 1280×720) with black bars instead of stretching. Inactive in percentage or Decoupled UI modes.",

            // Store / Workshop / Prompts
            "类型" to "Genre",
            "正在检查 Steam 连接状态…" to "Checking Steam connection…",
            "输入验证码" to "Enter Guard Code",
            "验证码" to "Verification Code",
            "密码" to "Password",
            "已保存加密会话令牌，可直接恢复连接。" to "Encrypted session token saved; you can resume directly.",
            "输入 Steam 账户名与密码以验证 Terraria 所有权并下载游戏资源。" to "Sign in with your Steam account and password to verify Terraria ownership and download game assets.",
            "收起" to "Collapse",
            "展开" to "Expand",
            "下载游戏资源" to "Download Game Assets",
            "正在读取可下载版本…" to "Loading downloadable versions…",
            "时间范围" to "Time Range",
            "资源类型" to "Resource Type",
            "分类" to "Category",
            "资源包" to "Resource Packs",

            // Controller errors / status
            "没有可取消的操作" to "No operation to cancel",
            "所有渲染器插件均已下载" to "All renderer plugins are already downloaded",
            "未找到对应的渲染器插件" to "Matching renderer plugin not found",
            "已取消" to "Cancelled",
            "插件包名为空" to "Plugin package name is empty",
            "当前实例已更改，请重新选择存档。" to "Active instance changed. Please select the save again.",
            "游戏正在运行，请先关闭游戏再保存模组配置" to "Close the game before saving mod config",
            "游戏正在运行，请先关闭游戏再重置模组配置" to "Close the game before resetting mod config",
            "游戏正在运行，请先关闭游戏再导入 Steam 云存档" to "Close the game before importing Steam Cloud saves",
            "下载任务已存在" to "Download task already exists",
            "下载已完成，等待安装…" to "Download finished, waiting to install…",
            "下载失败，请重试" to "Download failed, please retry",
            "导入的模组包" to "Imported Mod Pack",

            // In-app Launcher Updater
            "发现新版本" to "Update Available",
            "立即更新" to "Update Now",
            "稍后再说" to "Later",
            "前往 GitHub" to "View on GitHub",
            "正在下载更新" to "Downloading Update",
            "正在连接 GitHub 下载安装包…" to "Connecting to GitHub to download APK…",
            "更新下载失败" to "Update Download Failed",
            "安装包已就绪" to "Update Ready to Install",
            "请允许安装来自此启动器的应用，授予权限后将自动继续安装。" to "Please allow installing apps from this launcher; installation will continue automatically once granted.",
            "打开安装权限" to "Grant Install Permission",
            "开始安装" to "Install Now",
            "未在 GitHub Release 中找到适配当前架构的 APK，请前往网页下载。" to "No matching APK found in this GitHub release. Open the release page to download manually.",
            "安装包校验失败，请重试下载。" to "Downloaded APK failed verification. Please retry.",
            "安装失败，请重试。" to "Installation failed. Please retry.",
            "已取消更新下载" to "Update download cancelled",
            "当前版本：{current}  →  最新版本：{latest}" to "Current: {current}  →  Latest: {latest}",

            // Dynamic templates
            "无法读取所选文件：{detail}" to "Cannot read selected file: {detail}",
            "已登录：{detail}" to "Signed in: {detail}",
            "无法清理 {detail}" to "Failed to clean up {detail}",
            "未知启动器操作：{detail}" to "Unknown launcher action: {detail}",
            "操作失败（{detail}）" to "Operation failed ({detail})",
            "正在解压：{detail}" to "Extracting: {detail}",
            "跳过无效文件名：{detail}" to "Skipped invalid filename: {detail}",
            "不支持的设置项：{detail}" to "Unsupported setting: {detail}",
            "配置预设" to "Settings Preset",
            "导出或导入性能与游戏渲染设置" to "Export or import performance and rendering settings",
            "导出或导入性能与游戏渲染设置。" to "Export or import performance and rendering settings.",
            "导出" to "Export",
            "导入" to "Import",
            "设置配置已导出。" to "Settings preset exported.",
            "导出配置失败" to "Failed to export settings preset.",
            "导入配置失败" to "Failed to import settings preset.",
            "无法写入所选文件" to "Could not write to the selected file.",
            "无法读取所选文件" to "Could not read the selected file.",
            "配置文件过大" to "Settings file is too large.",
            "配置文件格式无效" to "Invalid settings JSON file.",
            "不支持的配置文件格式" to "Unsupported settings file format.",
            "配置文件中未包含可导入的设置项" to "No importable settings found in this file.",
            "已导入配置（{tier}），下次启动游戏生效。" to "Imported {tier} preset. Takes effect on next game launch.",
            "已导入配置（{tier}），部分不兼容项已自动适配本机。" to "Imported {tier} preset; unsupported options were adapted for this device.",
            "已导入配置（{tier}），正在自动下载缺失组件…" to "Imported {tier} preset; auto-downloading missing components…",
            "已自动下载并启用渲染器：{name}" to "Downloaded and enabled renderer: {name}",
            "渲染器 {name} 自动下载失败：{detail}" to "Failed to auto-download renderer {name}: {detail}",
            "正在自动下载 .NET {version} 运行时…" to "Auto-downloading .NET {version} runtime…",

            // Preview Crash Uploader
            "分享或上传诊断包" to "Share or Upload Diagnostic Bundle",
            "补充说明（可选）" to "Additional notes (optional)",
            "例如：加载灾厄世界时闪退" to "e.g. Crashed while loading a Calamity world",
            "正在上传到 tML Bot 并自动分析…" to "Uploading to tML Bot for automatic analysis…",
            "已上传到 tML Bot" to "Uploaded to tML Bot",
            "分享 ZIP 文件" to "Share ZIP File",
            "上传到 tML Bot" to "Upload to tML Bot",
            "已上传崩溃诊断包" to "Crash diagnostic bundle uploaded",
            "诊断包超过 12 MB 上传限制，请改用「分享 ZIP 文件」。" to "Diagnostic bundle exceeds the 12 MB upload limit. Please use Share ZIP File instead.",
            "上传过于频繁，请稍后再试。" to "Too many uploads. Please try again later.",
            "测试密钥或设备验证失败，请检查预览版密钥状态。" to "Tester key or device verification failed. Check your Preview key status.",
            "仅预览版支持一键上传到 tML Bot。" to "One-tap upload to tML Bot is only available in Preview builds.",
            "未找到已验证的预览版测试密钥。" to "No verified Preview tester key found.",
            "无法读取设备标识。" to "Unable to read device identifier.",
            "诊断压缩包不存在或为空。" to "Diagnostic archive is missing or empty.",
            "上传地址无效。" to "Invalid upload URL.",
            "仅允许 HTTPS 安全上传。" to "Only HTTPS uploads are allowed.",
            "无法连接上传服务器。" to "Unable to connect to the upload server.",
            "网络异常，无法上传到 tML Bot，请重试或改用「分享 ZIP 文件」。" to "Network error while uploading to tML Bot. Retry or use Share ZIP File.",
            ".NET {version} 自动下载失败：{detail}" to "Failed to auto-download .NET {version} runtime: {detail}",

            // Ultra & custom performance profiles / Ultra effects preset
            "超极限" to "Ultra",
            "极限" to "Extreme",
            "超极限性能" to "Ultra Performance",
            "自定义性能" to "Custom Performance",
            "收起自定义" to "Hide Custom",
            "推荐模式：均衡模式" to "Recommended: Balanced",
            "高帧率与大核提权，发热与耗电更快" to "High FPS and big-core boost; more heat and battery use",
            "78% ADPF 目标 + 极限 Gen0 + GPU 高频 + MAILBOX" to "78% ADPF target + max Gen0 + high GPU clocks + MAILBOX",
            "超极限性能会拉满 CPU 提权、ADPF 帧目标、GPU 高频与 GC 裕量，建议配合散热背夹使用。" to "Ultra mode maximizes CPU priority, ADPF target, GPU clocks, and GC headroom. External cooling is recommended.",
            "当前自定义性能包含极致/超极限激进项，设备可能更快发热并增加耗电。" to "Custom performance includes aggressive Max/Ultra options; the device may heat up faster and use more battery.",
            "性能模式仅调整 CPU 调度、ADPF 帧目标、温控策略与 GC 预算，不会改动分辨率、刷新率、ASTC 或渲染器。按实例保存，下次启动游戏生效。" to "Performance mode only tunes CPU scheduling, ADPF frame target, thermal policy, and GC budget; resolution, refresh rate, ASTC, and renderer stay unchanged. Saved per instance for next launch.",
            "全大核+极限提权" to "Big Cores + Ultra",
            "大核+提权" to "Big Cores + Boost",
            "大核绑定" to "Big Cores",
            "大核 + 提权" to "Big Cores + Boost",
            "极限提权" to "Ultra Boost",
            "系统默认" to "System Default",
            "较早" to "Early",
            "常规" to "Normal",
            "延后" to "Delayed",
            "仅系统" to "System Only",
            "极限保护" to "Emergency Only",
            "温和压缩" to "Gentle Compact",
            "低延迟" to "Low Latency",
            "大 Gen0" to "Large Gen0",
            "最大 Gen0" to "Max Gen0",
            "极限 Gen0" to "Ultra Gen0",
            "控制游戏主线程的核心绑定与调度优先级。" to "Controls game main-thread core affinity and scheduling priority.",
            "向系统电源管理器报告的帧耗时预算，比例越低越激进。" to "Frame-time budget reported to Android ADPF; lower percentages push clocks harder.",
            "控制设备升温时启动器侧触发降负载的阈值。" to "Controls when the launcher steps down workload as the device warms up.",
            "调整 CoreCLR 托管堆压缩策略与 Gen0 内存预算。" to "Tunes CoreCLR managed heap compaction and Gen0 allocation budget.",
            "115% 宽松" to "115% Relaxed",
            "100% 标准" to "100% Standard",
            "92% 主动" to "92% Active",
            "85% 激进" to "85% Aggressive",
            "78% 超极限" to "78% Ultra",
            "较早降负载" to "Early Step-Down",
            "常规步进" to "Standard",
            "延后降负载" to "Delayed",
            "仅系统保护" to "System Only",
            "性能核绑定 + 主线程极限提权（nice=-6）" to "Performance cores + ultra thread boost (nice=-6)",
            "性能核绑定 + 主线程优先级提升（nice=-4）" to "Performance cores + high thread boost (nice=-4)",
            "主线程绑定大核与超大核（nice=-2）" to "Big/prime core pinning (nice=-2)",
            "已关闭（恢复系统默认调度）" to "Off (system default scheduling)",
            "超极限目标（78% 帧预算）" to "Ultra target (78% frame budget)",
            "关闭启动器侧降负载（仅保留系统紧急保护）" to "Launcher throttling off (system emergency only)",
            "极限温控（仅系统硬件紧急保护）" to "Emergency thermal protection only",
            "超极限 Gen0 裕量 + 99% 高内存阈值" to "Ultra Gen0 headroom + 99% high-memory threshold",
            "粒子 250 · 4x 极限缓存 · 温控关 · 全开提速" to "250 dust · 4x RT cache · thermal off · all speedups",
            "面向极限帧率与大型模组压测：粒子降至 250、光照更快、4x 极限图层缓存、关闭温控降负载并启用全部 24 项提速开关。" to "For extreme FPS and heavy modpacks: 250 dust cap, faster lighting, 4x world layer cache, thermal step-down off, and all speedup switches enabled.",
            "无限制 FPS" to "Uncapped FPS",
            "全开提速" to "All Speedups",
            "省电、均衡、高性能、极致性能、超极限性能与自定义性能（CPU 调度、ADPF、温控与 GC）" to "Power Saving, Balanced, High, Max, Ultra, and Custom profiles (CPU, ADPF, thermal, GC)",
            "按手机配置选择低配、中配、高配、旗舰或超极限，自定义粒子上限、光照速度、4x 极限缓存与流畅度开关" to "Choose Low, Mid, High, Flagship, or Ultra, or customize dust cap, lighting speed, 4x cache, and speedups",

            // Control Mode (Mobile / RAL / PC) & bundled RAL starter pack
            "控制模式" to "Control Mode",
            "移动版" to "Mobile",
            "RAL / 直触" to "RAL / Direct",
            "移动界面与 PE 触控按键。" to "Mobile UI & PE touch controls.",
            "PC 界面 + 虚拟按键与 RAL 布局包。" to "PC UI + virtual buttons & RAL packs.",
            "纯 PC 界面，无屏幕触控按键。" to "PC UI only, no on-screen controls.",
            "切换移动版、RAL / 直触与 PC 模式" to "Switch between Mobile, RAL / Direct, and PC modes",
            "移动界面与 PE 触控按键 / PC 界面 + 虚拟按键与 RAL 布局包 / 纯 PC 界面" to "Mobile UI & PE touch / PC UI + virtual buttons & RAL packs / PC UI only",
            "PC 模式不显示屏幕触控按键" to "No on-screen touch controls in PC mode",
            "RAL 布局" to "RAL layout",
            "适配 RAL / 直触模式的起始键鼠虚拟布局：含移动与鼠标摇杆、Shift/Alt/Ctrl、触控板与右键。" to "Starter RAL / Direct virtual layout with WASD & mouse sticks, Shift/Alt/Ctrl, touchpad, and right-click.",

            // Renderer modes, GPU recommendations, Turnip catalog & shader cache
            "OpenGL ES 3、SDL GPU Vulkan、DXVK 或 ANGLE 渲染插件" to "OpenGL ES 3, SDL GPU Vulkan, DXVK, or ANGLE renderer plugins",
            "推荐：Vulkan + Turnip（重度着色器模组包可选 DXVK + Turnip）" to "Recommended: Vulkan + Turnip (or DXVK + Turnip for heavy shaders)",
            "推荐：系统原生 OpenGL ES 3" to "Recommended: Native OpenGL ES 3",
            "GLES 模式" to "GLES Mode",
            "Vulkan 模式" to "Vulkan Mode",
            "极速（默认）" to "Fast (Default)",
            "兼容安全模式" to "Compatible (Safe)",
            "在极速优化与兼容安全模式（GLES 3.0）之间切换" to "Switch between Fast optimizations and Compatible Safe Mode (GLES 3.0)",
            "在极速优化与兼容安全模式（严格 FIFO）之间切换" to "Switch between Fast optimizations and Compatible Safe Mode (strict FIFO)",
            "极速模式开启无错误上下文、纹理存储与 TBDR 优化；若遇 Mali / PowerVR / 老 Adreno 花屏或闪退请切到兼容安全模式（GLES 3.0）。" to "Fast mode enables no-error context, texture storage, and TBDR optimizations. Switch to Compatible (GLES 3.0) if Mali, PowerVR, or older Adreno drivers glitch or crash.",
            "兼容安全模式关闭 UMA 直写、批量初始化屏障、单次提交、预旋转与 MAILBOX（强制严格 FIFO），可缓解闪烁、贴图异常或设备丢失。" to "Compatible mode disables UMA direct writes, batched init barriers, single-submit, pre-rotation, and MAILBOX (forces strict FIFO) to fix flicker, corrupted textures, or device-lost hangs.",
            "开启 mediump 半精度（FP16），在 Mali 及中低端 GPU 上可提升最高约 2 倍着色器吞吐；若模组着色器出现色带或异常请关闭。" to "Enables mediump (FP16) shader math for up to 2× ALU throughput on Mali and low-end GPUs. Disable if mod shaders show banding or artifacts.",
            "下载驱动" to "Download Driver",
            "开源 Turnip 驱动库" to "Open-Source Turnip Drivers",
            "一键下载经 16 KiB 与 SHA-256 校验的开源 Mesa Turnip 驱动" to "One-tap download of 16 KiB aligned, SHA-256 verified open-source Mesa Turnip drivers",
            "精选开源 Mesa Turnip（MIT）驱动，全部通过 16 KiB 页对齐与 SHA-256 校验，直连上游 GitHub Release。" to "Curated 100% open-source Mesa Turnip (MIT) builds — all 16 KiB page-aligned and SHA-256 verified, downloaded directly from upstream GitHub releases.",
            "暂无可用 Turnip 驱动，点击刷新列表重试。" to "No Turnip drivers available. Tap Refresh to retry.",
            "已下载并启用 Turnip 驱动" to "Downloaded and enabled Turnip driver",
            "未找到对应的 Turnip 驱动" to "Matching Turnip driver not found",
            "通用整合版（Adreno 6xx / 7xx / 8xx）" to "All-in-One Adreno (6xx / 7xx / 8xx)",
            "旗舰/中高端 Adreno 7xx（A725–A750）" to "Flagship / High-end Adreno 7xx (A725–A750)",
            "三星骁龙 8 Gen 2 / One UI 专用（修复 S23 / A740 UBWC）" to "Samsung SD 8 Gen 2 / One UI (S23 / A740 UBWC fix)",
            "旗舰 Adreno 8xx（骁龙 8 至尊版 / 8s Gen 4，A810–A840）" to "Flagship Adreno 8xx (SD 8 Elite / 8s Gen 4, A810–A840)",
            "中低端 Adreno 6xx 稳定版（A610–A660）" to "Budget / Mid Adreno 6xx stable (A610–A660)",
            "Adreno 710 / 720 兼容版（GMEM 模式）" to "Budget / Mid Adreno 710 / 720 (GMEM compat)",
            "备用整合版（Adreno 6xx / 7xx / 8xx，Android 11+）" to "Alternate Unified (Adreno 6xx / 7xx / 8xx, Android 11+)",
            "着色器缓存" to "Shader Cache",
            "清理着色器缓存" to "Clear Shader Cache",
            "清理 GLES / ANGLE / Turnip / DXVK / Vulkan 着色器与管线缓存" to "Clear GLES, ANGLE, Turnip, DXVK, and Vulkan shader & pipeline caches",
            "清理 GLES / ANGLE / Turnip / DXVK / Vulkan 管线与着色器缓存，不影响存档、模组或已安装驱动。" to "Wipes GLES, ANGLE, Turnip, DXVK, and Vulkan shader & pipeline caches without touching saves, mods, or installed drivers.",
            "着色器缓存已清理。" to "Shader cache cleared.",
            "游戏正在运行，请先关闭游戏再清理着色器缓存" to "Close the game before clearing shader cache",
            "需要" to "Requires",
            "此渲染器插件需要 Android API {detail}+" to "This renderer plugin requires Android API {detail}+",
            "此 Vulkan 驱动需要 Android API {detail}+" to "This Vulkan driver requires Android API {detail}+",
        )

        private val extraRussian: Map<String, String> = mapOf(
            "控制模式" to "Режим управления",
            "移动版" to "Мобильный",
            "RAL / 直触" to "RAL / Прямой",
            "移动界面与 PE 触控按键。" to "Мобильный интерфейс и сенсорное управление PE.",
            "PC 界面 + 虚拟按键与 RAL 布局包。" to "ПК-интерфейс + виртуальные кнопки и паки RAL.",
            "纯 PC 界面，无屏幕触控按键。" to "Только ПК-интерфейс, без экранных кнопок.",
            "切换移动版、RAL / 直触与 PC 模式" to "Переключение между Мобильным, RAL и ПК режимами",
            "移动界面与 PE 触控按键 / PC 界面 + 虚拟按键与 RAL 布局包 / 纯 PC 界面" to "Мобильный UI / ПК UI + кнопки RAL / Только ПК UI",
            "PC 模式不显示屏幕触控按键" to "В режиме ПК экранные кнопки не отображаются",
            "RAL 布局" to "Раскладка RAL",
            "适配 RAL / 直触模式的起始键鼠虚拟布局：含移动与鼠标摇杆、Shift/Alt/Ctrl、触控板与右键。" to "Стартовая раскладка RAL: стики WASD и мыши, Shift/Alt/Ctrl, тачпад и ПКМ.",

            // Renderer modes, GPU recommendations, Turnip catalog & shader cache
            "OpenGL ES 3、SDL GPU Vulkan、DXVK 或 ANGLE 渲染插件" to "Плагины OpenGL ES 3, SDL GPU Vulkan, DXVK или ANGLE",
            "推荐：Vulkan + Turnip（重度着色器模组包可选 DXVK + Turnip）" to "Рекомендуется: Vulkan + Turnip (или DXVK + Turnip для тяжёлых шейдеров)",
            "推荐：系统原生 OpenGL ES 3" to "Рекомендуется: встроенный OpenGL ES 3",
            "GLES 模式" to "Режим GLES",
            "Vulkan 模式" to "Режим Vulkan",
            "极速（默认）" to "Быстрый (по умолчанию)",
            "兼容安全模式" to "Совместимый (безопасный)",
            "在极速优化与兼容安全模式（GLES 3.0）之间切换" to "Переключение между быстрым и совместимым режимом (GLES 3.0)",
            "在极速优化与兼容安全模式（严格 FIFO）之间切换" to "Переключение между быстрым и совместимым режимом Vulkan (строгий FIFO)",
            "极速模式开启无错误上下文、纹理存储与 TBDR 优化；若遇 Mali / PowerVR / 老 Adreno 花屏或闪退请切到兼容安全模式（GLES 3.0）。" to "Быстрый режим включает контекст без проверок, хранение текстур и оптимизации TBDR. При артефактах или вылетах на Mali / PowerVR / старых Adreno выберите совместимый режим (GLES 3.0).",
            "兼容安全模式关闭 UMA 直写、批量初始化屏障、单次提交、预旋转与 MAILBOX（强制严格 FIFO），可缓解闪烁、贴图异常或设备丢失。" to "Совместимый режим отключает прямую запись UMA, пакетные барьеры, single-submit, пре-ротацию и MAILBOX (строгий FIFO) — помогает от мерцания, артефактов и зависаний.",
            "开启 mediump 半精度（FP16），在 Mali 及中低端 GPU 上可提升最高约 2 倍着色器吞吐；若模组着色器出现色带或异常请关闭。" to "Включает полуточность mediump (FP16) — до 2× выше скорость шейдеров на Mali и бюджетных GPU. Отключите при артефактах в модах.",
            "下载驱动" to "Скачать драйвер",
            "开源 Turnip 驱动库" to "Открытые драйверы Turnip",
            "一键下载经 16 KiB 与 SHA-256 校验的开源 Mesa Turnip 驱动" to "Загрузка проверенных драйверов Mesa Turnip (16 KiB, SHA-256)",
            "精选开源 Mesa Turnip（MIT）驱动，全部通过 16 KiB 页对齐与 SHA-256 校验，直连上游 GitHub Release。" to "Проверенные открытые сборки Mesa Turnip (MIT) с выравниванием 16 KiB и проверкой SHA-256 напрямую из GitHub Releases.",
            "暂无可用 Turnip 驱动，点击刷新列表重试。" to "Нет доступных драйверов Turnip. Нажмите «Обновить».",
            "已下载并启用 Turnip 驱动" to "Драйвер Turnip загружен и выбран",
            "未找到对应的 Turnip 驱动" to "Подходящий драйвер Turnip не найден",
            "通用整合版（Adreno 6xx / 7xx / 8xx）" to "Универсальный для Adreno (6xx / 7xx / 8xx)",
            "旗舰/中高端 Adreno 7xx（A725–A750）" to "Флагманские Adreno 7xx (A725–A750)",
            "三星骁龙 8 Gen 2 / One UI 专用（修复 S23 / A740 UBWC）" to "Samsung SD 8 Gen 2 / One UI (исправление UBWC для S23 / A740)",
            "旗舰 Adreno 8xx（骁龙 8 至尊版 / 8s Gen 4，A810–A840）" to "Флагманские Adreno 8xx (SD 8 Elite / 8s Gen 4, A810–A840)",
            "中低端 Adreno 6xx 稳定版（A610–A660）" to "Стабильный для Adreno 6xx (A610–A660)",
            "Adreno 710 / 720 兼容版（GMEM 模式）" to "Совместимый для Adreno 710 / 720 (режим GMEM)",
            "备用整合版（Adreno 6xx / 7xx / 8xx，Android 11+）" to "Альтернативный универсальный (Adreno 6xx / 7xx / 8xx, Android 11+)",
            "着色器缓存" to "Кэш шейдеров",
            "清理着色器缓存" to "Очистить кэш шейдеров",
            "清理 GLES / ANGLE / Turnip / DXVK / Vulkan 着色器与管线缓存" to "Очистка кэша шейдеров и конвейеров GLES / ANGLE / Turnip / DXVK / Vulkan",
            "清理 GLES / ANGLE / Turnip / DXVK / Vulkan 管线与着色器缓存，不影响存档、模组或已安装驱动。" to "Удаляет кэш шейдеров и конвейеров GLES / ANGLE / Turnip / DXVK / Vulkan, не затрагивая сохранения, моды и драйверы.",
            "着色器缓存已清理。" to "Кэш шейдеров очищен.",
            "游戏正在运行，请先关闭游戏再清理着色器缓存" to "Закройте игру перед очисткой кэша шейдеров",
            "需要" to "Требуется",
            "此渲染器插件需要 Android API {detail}+" to "Для этого плагина рендерера требуется Android API {detail}+",
            "此 Vulkan 驱动需要 Android API {detail}+" to "Для этого драйвера Vulkan требуется Android API {detail}+",
        )

        private fun loadBundle(resources: Resources): Bundle {
            cached?.let { return it }
            synchronized(this) {
                cached?.let { return it }
                val text = XZInputStream(BufferedInputStream(resources.assets.open("launcher-strings.xz")))
                    .bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(text)
                val keys = root.getJSONArray("k")
                val count = keys.length()
                fun buildMap(lang: String): Map<String, String> {
                    val values = root.getJSONArray(lang)
                    val map = HashMap<String, String>(count * 4 / 3 + 1)
                    for (i in 0 until count) {
                        val value = values.optString(i)
                        if (value.isNotEmpty()) map[keys.getString(i)] = value
                    }
                    return map
                }
                return Bundle(
                    english = buildMap("en"),
                    russian = buildMap("ru"),
                    spanish = buildMap("es"),
                    portuguese = buildMap("pt"),
                ).also { cached = it }
            }
        }
    }
}
