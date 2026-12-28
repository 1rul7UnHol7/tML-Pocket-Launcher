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
                    Text(ui.t("Before you use the launcher"), Modifier.semantics { heading() }, fontSize = titleSize.sp,
                        lineHeight = (titleSize * 1.3f).sp, fontWeight = FontWeight.Bold)
                }
                HorizontalDivider(color = colors.outline)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = horizontal)) {
                    NoticeContent(ui)
                }
                HorizontalDivider(color = colors.outline)
                Column(Modifier.fillMaxWidth().padding(horizontal, vertical)) {
                    if (failed) Text(ui.t("Could not save your choice. Try again."), color = colors.error)
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.End),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(enabled = !saving, onClick = {
                            scope.launch {
                                try { ui.request("finish") }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { failed = true }
                            }
                        }, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Text(ui.t("Exit launcher"), color = colors.onSurfaceVariant, fontSize = 12.sp)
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
                            }) { Text(ui.t(if (saving) "Saving changes…" else "Agree and continue"), fontSize = 12.sp) }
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
    section("Legal notice") {
        BasicText(ui.t("This project is a community tool with no official affiliation with Re-Logic, tModLoader, Valve, or GOG."), Modifier.padding(bottom = 8.dp), style)
        BasicText(ui.t("Terraria and third-party assets and trademarks belong to their respective owners. Obtain game assets through authorized channels and follow their terms of use."), Modifier.padding(bottom = 8.dp), style)
        BasicText(ui.t("The original launcher code is licensed under GPL-3.0-only. Third-party components follow their own license terms."), Modifier.padding(bottom = 8.dp), style)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            link("Open-source license", "/blob/HEAD/LICENSE")
            link("Third-party notices", "/blob/HEAD/THIRD_PARTY_NOTICES.md")
        }
    }
    HorizontalDivider(color = colors.outline)
    section("Usage notes") {
        item("•", "Check that your Terraria, tModLoader, and mod versions are compatible before importing them.")
        item("•", "Export backups outside the launcher folder before reinstalling or clearing app data. Shared storage keeps saves, mods and mod settings.")
        Spacer(Modifier.height(8.dp))
    }
    HorizontalDivider(color = colors.outline)
    section("How to report an issue") {
        item("1.", "Search the project’s GitHub Issues for an existing report. If you cannot find one, open a new issue.")
        item("2.", "Include your phone model, Android version, launcher and tModLoader versions, steps to reproduce, and what you expected and observed. For mod-related issues, include the mod name and version.")
        item("3.", "View and export logs under Settings → About → Diagnostic logs. Before sharing, remove account details, tokens and other personal information. Share logs without including game assets.")
        Spacer(Modifier.height(8.dp))
        link("View GitHub Issues", "/issues")
    }
}
