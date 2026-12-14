package app.com.tmlpocket.feature.launcher.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val noticeParagraph = TextStyle(fontSize = 14.sp, lineHeight = 22.4.sp,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NoticeScreen(ui: LauncherUi, firstRun: Boolean) {
    if (!firstRun) {
        NoticeContent(ui)
        return
    }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
        if (LocalLauncherSkin.current == "liquid") LiquidBackdrop(colors.background.luminance() < .45f, FlowSettings.read(ui.preferences))
        if (LocalLauncherSkin.current == "tml") TmlBackdrop(colors.background.luminance() < .45f)
        val horizontal = (maxWidth * .03f).coerceIn(14.dp, 30.dp)
        val vertical = (maxHeight * .025f).coerceIn(10.dp, 20.dp)
        val titleSize = (maxWidth.value * .03f).coerceIn(20f, 27f)
        val outer = Modifier.fillMaxSize().padding(horizontal = (maxWidth * .04f).coerceIn(12.dp, 40.dp),
            vertical = (maxHeight * .04f).coerceIn(12.dp, 32.dp))
        Box(outer, contentAlignment = Alignment.Center) {
            LauncherPanel(Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal, vertical),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    LauncherAppIconBadge(ui, Modifier.size(44.dp))
                    Text(ui.t("使用前请阅读"), Modifier.semantics { heading() }, fontSize = titleSize.sp,
                        lineHeight = (titleSize * 1.3f).sp, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider(color = colors.outline)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = horizontal)) {
                    NoticeContent(ui)
                }
                HorizontalDivider(color = colors.outline)
                Column(Modifier.fillMaxWidth().padding(horizontal, vertical)) {
                    if (failed) Text(ui.t("无法保存同意状态，请重试。"), color = colors.error)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(enabled = !saving, onClick = {
                            scope.launch {
                                try { ui.request("finish") }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { failed = true }
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Text(ui.t("退出启动器"), color = colors.onSurfaceVariant, fontSize = 12.sp)
                        }
                        LauncherButton(enabled = !saving, highlighted = true, contentPadding = PaddingValues(horizontal = 18.dp),
                            onClick = {
                                saving = true
                                failed = false
                                scope.launch {
                                    try { ui.request("notice.accept") }
                                    catch (e: CancellationException) { throw e }
                                    catch (_: Exception) { failed = true; saving = false }
                                }
                            }) { Text(ui.t(if (saving) "正在保存…" else "同意并进入"), fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoticeContent(ui: LauncherUi) {
    val colors = MaterialTheme.colorScheme
    val style = noticeParagraph.copy(color = colors.onSurface)
    val context = LocalContext.current
    @Composable fun link(label: String, path: String) {
        BasicText(ui.t(label), Modifier.clickable {
            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(projectSite + path))) }
            catch (e: android.content.ActivityNotFoundException) { ui.notify(e.localizedMessage.orEmpty()) }
        }, style.copy(color = if (LocalLauncherSkin.current == "tml" && colors.background.luminance() > .45f)
            Color(0xff2f5da8) else colors.primary, textDecoration = TextDecoration.Underline))
    }
    @Composable fun section(label: String, body: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            BasicText(ui.t(label), Modifier.semantics { heading() }.padding(bottom = 6.dp),
                style.copy(fontSize = 16.sp, lineHeight = 25.6.sp, fontWeight = FontWeight.Bold))
            body()
        }
    }
    @Composable fun item(marker: String, label: String) {
        Row {
            BasicText(marker, Modifier.width(20.dp), style)
            BasicText(ui.t(label), style = style)
        }
    }
    section("法律声明") {
        BasicText(ui.t("该项目为社区工具，与 Re-Logic、tModLoader、Valve、GOG 无官方隶属关系。"), Modifier.padding(bottom = 8.dp), style)
        BasicText(ui.t("Terraria 及第三方素材和商标归各自权利人所有。请通过合法渠道取得游戏资源，并遵守相应的使用条款。"), Modifier.padding(bottom = 8.dp), style)
        BasicText(ui.t("启动器自有代码采用 GPL-3.0-only 许可，第三方组件适用各自的许可条款。"), Modifier.padding(bottom = 8.dp), style)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            link("开源许可证", "/blob/HEAD/LICENSE")
            link("第三方声明", "/blob/HEAD/THIRD_PARTY_NOTICES.md")
        }
    }
    HorizontalDivider(color = colors.outline)
    section("使用注意事项") {
        item("•", "导入游戏和模组前，请确认 Terraria、tModLoader 与模组的版本兼容。")
        item("•", "更新游戏、更换模组或清理应用数据前，请先备份角色和世界存档。")
        Spacer(Modifier.height(8.dp))
    }
    HorizontalDivider(color = colors.outline)
    section("如何反馈问题") {
        item("1.", "在项目的 GitHub Issues 搜索是否已有同类问题。找不到时，创建一个新 Issue。")
        item("2.", "写明手机型号、Android 版本、启动器和 tModLoader 版本，附上复现步骤、预期结果和实际结果。若问题与模组有关，请提供模组名称及版本。")
        item("3.", "可从「设置 → 关于 → 诊断日志」查看并导出日志。分享前请移除账号、令牌等个人信息，并避免上传游戏资源文件。")
        Spacer(Modifier.height(8.dp))
        link("查看 GitHub Issues", "/issues")
    }
}

