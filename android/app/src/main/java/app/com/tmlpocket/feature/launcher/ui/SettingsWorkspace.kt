package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R

private data class SettingHit(val section:String,val title:String,val description:String,val keywords:String)
private val hits = listOf(
    SettingHit("性能与运行","游戏特效与流畅度","按手机配置选择低配、中配、高配或旗舰，自定义粒子上限、光照速度与流畅度开关","game effects speed preset low mid high flagship particles dust lighting thermal cull custom perfconfig"),
    SettingHit("性能与运行","性能模式","省电、均衡、高性能、极致性能（CPU 调度、ADPF 与温控）","performance profile cpu adpf thermal power saving balanced high max fps battery heat"),
    SettingHit("性能与运行","设备与内存信息","查看机型、内存与模组负载，并提供建议内存配置","device model specs ram memory mods recommended"),
    SettingHit("性能与运行",".NET 内存回收","调整 CoreCLR 垃圾回收频率，缓解低内存设备闪退","gc memory ram oom dotnet managed"),
    SettingHit("性能与运行",".NET 堆内存上限","自定义 CoreCLR 托管堆内存上限（仅 64 位）","heap limit ram allocator memory xmx dotnet coreclr"),
    SettingHit("性能与运行","ADPF 性能提示","向系统报告帧耗时与游戏状态，关闭可恢复系统默认调度","adpf performance hint game state clock cpu throttle"),
    SettingHit("性能与运行","Swappy 帧步调控制","控制垂直同步与呈现节奏，关闭可直出渲染","swappy frame pacing vsync fps stutter"),
    SettingHit("性能与运行","后台加载模组","切到其他应用时继续加载模组。开启后，部分设备的系统帧率监测可能无法显示。下次启动游戏时生效。","background mod loading system fps monitor"),
    SettingHit("性能与运行","模组加速加载","加速模组预编译与资源加载，缩短大型模组启动时间（默认开启）","faster mod loading fast mod load parallel lazy jit preload startup boot speed"),
    SettingHit("性能与运行",".NET 运行时","按实例选择 .NET 10 / .NET 11 运行时","dotnet runtime 10 11"),
    SettingHit("性能与运行","C# 组件运行时","Steam、GOG、模组编译和 C# 分析","dotnet .net runtime 10 11 csharp"),
    SettingHit("性能与运行","停止限制子进程","Android 开发者选项子进程限制检查","child process phantom developer options"),
    SettingHit("性能与运行","Discord 游戏状态","游玩时在 Discord 显示当前生态、Boss 与联机状态","discord rpc rich presence"),
    SettingHit("性能与运行","启动参数","高级命令行启动参数","launch args arguments"),
    SettingHit("游戏渲染","渲染模式","OpenGL ES 3、SDL GPU Vulkan 或 MobileGlues 渲染插件","renderer fna3d sdl3 vulkan opengl gles mobileglues plugin"),
    SettingHit("游戏渲染","FNA3D 渲染引擎版本","按实例保存，重启游戏后生效。版本号对应启动器版本。","fna3d engine version 0.1.16 0.1.17"),
    SettingHit("游戏渲染","节省纹理内存（实验）","ASTC 纹理压缩以减少显存和内存占用","astc texture compression memory"),
    SettingHit("游戏渲染","内部渲染分辨率","独立调节渲染分辨率（25%–100% 档位滑块、2400×1080、1600×720、自定义）","resolution 1600x720 720p 1080p scale custom 25% 40% 55% 70% 85% 100% slider"),
    SettingHit("游戏渲染","解锁高刷新率","请求屏幕支持的最高刷新率","refresh rate 90hz 120hz 120fps"),
    SettingHit("游戏渲染","游戏帧率上限","按实例保存，重启游戏后生效。","fps cap frame rate 60 120 unlimited"),
    SettingHit("游戏渲染","纹理备份存到磁盘（实验）","将纹理备份写入磁盘缓存以节省常驻内存","texture originals disk cache"),
    SettingHit("游戏补丁","游戏本体 · 模组适配","内置适配随启动器更新。","patch perfconfig optimization suite"),
    SettingHit("触控与输入","单指点按映射为鼠标左键","直接触控单指轻点映射为左键点击","tap click touch mouse"),
    SettingHit("触控与输入","键鼠自动隐藏触控","使用实体键盘鼠标时自动隐藏触控并切换桌面快捷栏","kbm keyboard mouse auto hide hotbar"),
    SettingHit("触控与输入","模组快捷键轮盘","4 向模组快捷轮盘（怒气、肾上腺素、冲刺等）","hotkey wheel calamity rage adrenaline dash"),
    SettingHit("外观","界面语言","切换启动器显示语言","language locale i18n"),
    SettingHit("外观","主题模式与样式","浅色/深色、泰拉风、玻璃风与液态玻璃效果","theme dark light tml liquid glass skin"),
    SettingHit("外观","启动器进入动画","界面动效","launcher intro startup animation"),
    SettingHit("外观","游戏加载背景","PNG / JPEG / GIF / WebP / MP4","loading background wallpaper"),
    SettingHit("外观","游戏加载动画","自定义启动动画（GIF / WebP / MP4）","loading animation gif webp mp4"),
    SettingHit("外观","启动器方向","横屏或竖屏显示启动器","orientation landscape portrait"),
    SettingHit("外观","自定义背景","纯色、自定义色调、图片或本地视频背景","wallpaper background tint video image"),
    SettingHit("存储","游戏与用户数据","查看目录、存档备份、仅 Wi-Fi 下载与缓存清理","storage folder backup wifi cache downloads"),
    SettingHit("关于","关于启动器","版本检查更新、诊断日志、社区链接与开源许可","about version update logs license qq discord github"),
).filterNot { it.title == "后台加载模组" && android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q }

private val categories = linkedMapOf("性能与运行" to R.drawable.launcher_chart,"游戏渲染" to R.drawable.launcher_wallpaper,
    "游戏补丁" to R.drawable.launcher_patch,"触控与输入" to R.drawable.launcher_joystick,"外观" to R.drawable.launcher_sliders,
    "存储" to R.drawable.launcher_folder,"关于" to R.drawable.launcher_info)

@Composable
internal fun SettingsWorkspace(ui: LauncherUi) =
    BoxWithConstraints(Modifier.fillMaxSize()) {
    var query by rememberSaveable { mutableStateOf("") }
    val width = maxWidth
    val compact = width < 600.dp
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val keyword = query.trim()
    val requested = ui.settingSection.takeIf { keyword.isEmpty() }
    val motion = launcherMotionEnabled()
    val paneMotion = rememberSettingsPane(requested, motion)
    val displayed = if (motion) paneMotion.section else requested
    // Keep the last search results readable while they fade out.
    var resultsQuery by remember { mutableStateOf(keyword) }
    val bounds = remember(compact) { mutableStateMapOf<String, Rect>() }
    val inputs = remember(compact) { categories.keys.associateWith { MutableInteractionSource() } }
    val track = Modifier.selectableGroup().settingsCategoryTrack(
        bounds, inputs, ui.settingSection, keyword.isEmpty(), compact, motion, shape,
        colors.surface, colors.outline, colors.primaryContainer, colors.primary,
    )
    val rail = @Composable { modifier:Modifier ->
        Column(modifier,verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().height(36.dp).tutorialTarget(TutorialStep.SearchSettings).background(colors.surfaceVariant.copy(alpha=.5f),shape)
                .border(1.dp,colors.onSurfaceVariant,shape).padding(horizontal=10.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(7.dp)) {
                Icon(painterResource(R.drawable.launcher_search),null,Modifier.size(14.dp))
                val label = ui.t("搜索设置…")
                BasicTextField(query, { value ->
                    query = value
                    if (value.isNotBlank()) resultsQuery = value.trim()
                }, Modifier.weight(1f).semantics { contentDescription=label },singleLine=true,
                    textStyle=TextStyle(color=colors.onSurface,fontSize=14.sp),decorationBox={field->
                        Box { if(query.isEmpty()) Text(ui.t("搜索…"),fontSize=14.sp,color=colors.onSurfaceVariant); field() }
                    })
                if(query.isNotEmpty()) IconButton(onClick={query=""},modifier=Modifier.size(24.dp)) {
                    Icon(painterResource(R.drawable.launcher_close),ui.t("清空搜索"),Modifier.size(13.dp))
                }
            }
            val entries = @Composable {
                categories.forEach { (name,icon) ->
                    val selected = keyword.isEmpty() && ui.settingSection == name
                    // Until the first row measurement the moving marker has no bounds.
                    val active = selected && bounds[name] == null
                    val base=if(compact) Modifier else Modifier.fillMaxWidth()
                    val target = when (name) {
                        "性能与运行" -> base.tutorialTarget(TutorialStep.Performance)
                        "游戏渲染" -> base.tutorialTarget(TutorialStep.Rendering)
                        else -> base
                    }
                    Row(target.height(if(compact) 36.dp else 40.dp)
                        .then(if(active) Modifier.background(colors.primaryContainer,shape).border(2.dp,colors.primary,shape)
                            else Modifier)
                        .measureHighlight(name, bounds)
                        .selectable(selected, interactionSource = inputs.getValue(name), indication = null, role = Role.Tab) {
                            query = ""
                            ui.settingSection = name
                        }
                        .padding(horizontal=10.dp),
                        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        Icon(painterResource(icon),null,Modifier.size(16.dp),tint=colors.onSurfaceVariant)
                        Text(ui.t(name),fontSize=12.sp,fontWeight=if(selected) FontWeight.SemiBold else FontWeight.Medium,color=colors.onSurfaceVariant)
                        val count=ui.state.optJSONArray("patches")?.length() ?: 0
                        if(name=="游戏补丁" && count>0) Text(count.toString(),fontSize=10.sp)
                    }
                }
            }
            // An unscrolled parent keeps item bounds and track paint in the same content coordinates.
            if (compact) Box(Modifier.horizontalScroll(rememberScrollState())) {
                Row(track, horizontalArrangement = Arrangement.spacedBy(4.dp)) { entries() }
            } else Box(Modifier.verticalScroll(rememberScrollState())) {
                Column(track, verticalArrangement = Arrangement.spacedBy(4.dp)) { entries() }
            }
        }
    }
    val pane = @Composable {
        SettingsPaneViewport(paneMotion, requested, motion) { section ->
            if (section != null) SettingsPage("settings", ui, scrollWithRail = compact, section = section)
            else SettingsSearchResults(ui, resultsQuery, compact) { name ->
                query = ""
                ui.settingSection = name
            }
        }
    }
    if(compact) {
        val scroll = rememberScrollState()
        // The patch list owns its scroll. Change constraints only once the outgoing section has faded.
        val sharedScroll = displayed != "游戏补丁"
        LaunchedEffect(displayed) { scroll.scrollTo(0) }
        Column(if (sharedScroll) Modifier.fillMaxSize().verticalScroll(scroll) else Modifier.fillMaxSize(),
            verticalArrangement=Arrangement.spacedBy(12.dp)) {
            rail(Modifier.fillMaxWidth())
            Box(if (sharedScroll) Modifier.fillMaxWidth() else Modifier.weight(1f)) { pane() }
        }
    } else Row(horizontalArrangement=Arrangement.spacedBy(if(width<=840.dp) 10.dp else 14.dp)) {
        rail(Modifier.width(if(width<=840.dp) 164.dp else 184.dp));Box(Modifier.weight(1f)){ pane() }
    }
}

@Composable
private fun SettingsSearchResults(ui: LauncherUi, keyword: String, compact: Boolean, onSelect: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val results = hits.filter { hit ->
        if (hit.title == "C# 组件运行时" && (ui.state.optJSONArray("dotnetRuntimes")?.length() ?: 0) <= 1) return@filter false
        listOf(hit.title, hit.description, ui.t(hit.title), ui.t(hit.description), hit.keywords).any { it.contains(keyword, true) }
    }
    Column(if (compact) Modifier.fillMaxWidth() else Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        SettingsPanel {
            SettingsHeading(ui.t("搜索结果"))
            results.forEach { hit ->
                Row(Modifier.fillMaxWidth().clickable { onSelect(hit.section) }.padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(ui.t(hit.title), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(ui.t(hit.description), fontSize = 11.sp, color = colors.onSurfaceVariant)
                    }
                    Text(ui.t(hit.section), fontSize = 11.sp, color = colors.primary)
                }
            }
            if (results.isEmpty()) Text(ui.t("未找到匹配的设置项。"), Modifier.padding(18.dp), fontSize = 11.sp)
        }
    }
}

@Composable
internal fun SettingsPanel(content: @Composable ColumnScope.() -> Unit) {
    val inset = if (LocalLauncherSkin.current == "liquid") {
        (LocalConfiguration.current.screenWidthDp * .02f).coerceIn(14f, 24f).dp
    } else 0.dp
    LauncherPanel(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(inset), content = content)
    }
}

@Composable
internal fun SettingsHeading(label:String) {
    val liquid = LocalLauncherSkin.current == "liquid"
    Text(label,if (liquid) Modifier.padding(bottom=8.dp) else Modifier.padding(start=18.dp,end=18.dp,top=14.dp,bottom=4.dp),fontWeight=FontWeight.Bold,fontSize=if (liquid) 15.sp else 13.sp,lineHeight=20.sp)
}

private data class Profile(val id:String,val name:String,val tag:String,val summary:String,val fps:Int,val battery:Int,val heat:Int,
    val cpu:String,val adpf:String,val thermal:String,val gc:String,val warning:String="")
private val profiles=listOf(
    Profile("power-saving","省电模式","低温","更长续航，机身更凉爽",2,4,1,"系统默认调度（优先能效）","宽松目标（115% 帧预算）","较早降负载（轻度升温即触发）","温和压缩托管堆，降低功耗"),
    Profile("balanced","均衡模式","推荐","流畅游玩与温控兼顾",3,3,2,"系统默认调度","标准目标（100% 帧预算）","常规温控步进（过热时降负载）","持续低延迟 GC"),
    Profile("high","高性能","强劲","性能核绑定，适合 Boss 战与大型模组",4,2,3,"主线程绑定大核与超大核","主动目标（92% 帧预算）","延后降负载（重度升温时触发）","低延迟 GC + 更大 Gen0 预算"),
    Profile("max","极致性能","满血","最高帧率，发热与耗电更快",4,1,4,"性能核绑定 + 主线程优先级提升","激进目标（85% 帧预算）","关闭启动器侧降负载（仅保留系统保护）","最大 Gen0 裕量，减少 GC 停顿","极致性能会持续拉高 CPU 与 ADPF 目标以换取最高帧率，设备会更快发热并增加耗电。"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PerformanceSettings(ui:LauncherUi) {
    val colors=MaterialTheme.colorScheme
    val shape=MaterialTheme.shapes.small
    val profile=profiles.find { it.id==ui.preferences.optString("performanceProfile") } ?: profiles[1]
    var details by rememberSaveable { mutableStateOf(false) }
    val columns=if(LocalConfiguration.current.screenWidthDp<=840) 2 else 4
    SettingsPanel {
        SettingsHeading(ui.t("性能模式"))
        Column(Modifier.fillMaxWidth().padding(start=18.dp,end=18.dp,top=8.dp,bottom=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(ui.t(PERFORMANCE_GUIDE), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                profiles.chunked(columns).forEach { group ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        group.forEach { option ->
                            val active=option==profile
                            val lightTml = LocalLauncherSkin.current == "tml" && colors.background.luminance() > .45f
                            val fill = if (lightTml) (if (active) Color(0xffd3e0f5) else Color(0xffe3ebf9))
                                else if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha=.62f)
                            val rim = if (LocalLauncherSkin.current == "tml" && !active) Modifier.tmlRim(shape) else Modifier
                            Column(Modifier.weight(1f).fillMaxHeight().heightIn(min=62.dp).then(rim)
                                .clip(shape).background(fill)
                                .border(if(active) 2.dp else 1.dp,if(active) colors.primary else if (lightTml) Color(0xff24365c) else colors.onSurfaceVariant,shape)
                                .selectable(active,role=Role.RadioButton) { ui.save("performanceProfile",option.id) }
                                .padding(9.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment=Alignment.CenterVertically) {
                                    Text(ui.t(option.name),Modifier.weight(1f),fontSize=11.5.sp,lineHeight=16.sp,fontWeight=FontWeight.Bold)
                                    Text(ui.t(option.tag),Modifier.background(if(active) colors.primary else colors.primaryContainer,shape).padding(horizontal=4.dp),
                                        color=if(active) colors.onPrimary else colors.onSurfaceVariant,fontSize=9.5.sp,lineHeight=15.sp)
                                }
                                Text(ui.t(option.summary),fontSize=10.5.sp,lineHeight=14.sp,color=colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            val boxStyle=Modifier.fillMaxWidth().background(colors.surfaceVariant.copy(alpha=.35f),shape).border(1.dp,colors.outline,shape).padding(horizontal=10.dp,vertical=8.dp)
            FlowRow(boxStyle,horizontalArrangement=Arrangement.SpaceBetween,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Row(Modifier.height(28.dp),horizontalArrangement=Arrangement.spacedBy(14.dp),verticalAlignment=Alignment.CenterVertically) {
                    listOf("帧率" to profile.fps,"续航" to profile.battery,"发热" to profile.heat).forEach { (label,value) ->
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                            Text(ui.t(label),fontSize=11.sp,color=colors.onSurfaceVariant)
                            repeat(4) { i -> Spacer(Modifier.size(10.dp,5.dp).background(
                                if(i>=value) colors.primaryContainer else if(label=="发热" && i>=2) colors.error else colors.primary,shape)) }
                        }
                    }
                }
                Box(Modifier.height(28.dp).clickable { details=!details }.padding(horizontal=6.dp),contentAlignment=Alignment.Center) {
                    Text(ui.t(if(details) "收起策略详情" else "查看策略详情"),fontSize=11.sp,color=colors.primary,fontWeight=FontWeight.SemiBold)
                }
            }
            if(details) Column(boxStyle,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("CPU 调度" to profile.cpu,"ADPF 帧目标" to profile.adpf,"温控策略" to profile.thermal,".NET 垃圾回收" to profile.gc)
                    .chunked(if(LocalConfiguration.current.screenWidthDp<600) 1 else 2).forEach { group ->
                        Row(horizontalArrangement=Arrangement.spacedBy(14.dp)) { group.forEach { (label,value) ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(ui.t(label), Modifier.alignByBaseline(), fontSize = 11.sp)
                                Text(ui.t(value), Modifier.weight(1f).alignByBaseline(), fontSize = 11.sp,
                                    textAlign = TextAlign.End, fontWeight = FontWeight.SemiBold)
                            }
                        } }
                    }
            }
            if(profile.warning.isNotBlank()) Text(ui.t(profile.warning),boxStyle,fontSize=11.sp,color=colors.error)
            val mobilePerfEnabled = ui.state.optJSONArray("patches").objects()
                .any { it.optString("id") == "mobile-perf" && it.optBoolean("enabled") }
            if (!mobilePerfEnabled) {
                Text(ui.t("提示：未启用可选补丁「性能优化套件」时，CPU 调度、基础 GC 预算与 ADPF 帧目标始终生效；温控降负载步进与低延迟 GC 调优需要启用该补丁。"),
                    boxStyle, fontSize=11.sp, lineHeight=16.sp, color=colors.onSurfaceVariant)
            }
            Text(ui.t("性能模式仅调整 CPU 调度、ADPF 帧目标、温控策略与 GC 预算，不会改动分辨率、刷新率、ASTC 或渲染器。按实例保存，下次启动游戏生效。"),
                fontSize=11.sp,lineHeight=16.sp,color=colors.onSurfaceVariant)
        }
    }
}

