package app.com.tmlpocket.feature.launcher.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.core.runtime.DotnetRuntime
import app.com.tmlpocket.feature.launcher.launcherThemeStyle
import kotlin.math.roundToInt

private data class RuntimeChoice(
    val major: String,
    val version: String,
    val sizeLabel: String,
    val recommended: Boolean,
    val description: String,
)

private val arm64RuntimeChoices = listOf(
    RuntimeChoice(
        major = "10",
        version = DotnetRuntime.NET10.version,
        sizeLabel = "~181 MiB",
        recommended = true,
        description = "长期支持版本，推荐大多数设备优先选择。",
    ),
    RuntimeChoice(
        major = "11",
        version = DotnetRuntime.NET11_ARM64.version,
        sizeLabel = "~38 MiB",
        recommended = false,
        description = "官方 Android ARM64 新一代 CoreCLR 运行时，适合尝鲜体验。",
    ),
)

@Composable
internal fun DotnetRuntimeDownloadScreen(ui: LauncherUi) {
    BackHandler { ui.action("cancel") }

    val state = ui.state
    val major = ui.runtimeDownloadingMajor
        ?: if (state.optString("operation") == "runtime.download11") "11" else "10"
    val choice = arm64RuntimeChoices.firstOrNull { it.major == major } ?: arm64RuntimeChoices.first()
    val rawProgress = state.optInt("progress", -1)
    val determinate = rawProgress in 0..100
    val animatedFraction by animateFloatAsState(
        targetValue = if (determinate) rawProgress / 100f else 0f,
        animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
        label = "dotnetDownloadProgress",
    )
    val displayPercent = if (determinate) (animatedFraction * 100f).roundToInt().coerceIn(0, 100) else 0
    val rawMessage = state.optString("message")
    val defaultStatus = if (major == "11") "正在下载 .NET 11 运行时" else "正在下载 .NET 10 运行时"
    val statusText = ui.t(
        if (rawMessage.isBlank() || rawMessage == "正在处理…") defaultStatus else rawMessage
    )

    val skin = ui.preferences.launcherThemeStyle
    val liquid = skin == "liquid"
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.45f
    val trackShape = RoundedCornerShape(if (skin == "tml") 2.dp else 999.dp)

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background),
        contentAlignment = Alignment.Center,
    ) {
        if (liquid) LiquidBackdrop(dark, FlowSettings.read(ui.preferences))
        if (skin == "tml") TmlBackdrop(dark)
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp)
                .widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = "$displayPercent%",
                fontSize = 60.sp,
                lineHeight = 66.sp,
                fontWeight = FontWeight.Bold,
                color = if (liquid && dark) Color.White else colors.primary,
                textAlign = TextAlign.Center,
            )
            if (determinate) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(trackShape)
                        .background(if (liquid) Color(0xFF232A42).copy(alpha = if (dark) 0.85f else 0.22f) else colors.surfaceVariant),
                ) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(animatedFraction.coerceAtLeast(0.02f))
                            .clip(trackShape)
                            .background(
                                Brush.horizontalGradient(
                                    colors = if (liquid) listOf(
                                        Color(0xFFFF8EC7),
                                        Color(0xFFA78BFA),
                                        Color(0xFF60D5FF),
                                    ) else listOf(colors.primary, colors.tertiary),
                                ),
                            ),
                    )
                }
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(trackShape),
                    color = colors.primary,
                    trackColor = if (liquid) Color(0xFF232A42).copy(alpha = if (dark) 0.85f else 0.22f) else colors.surfaceVariant,
                )
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = statusText,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = ".NET ${choice.major} (${choice.version}) · ${choice.sizeLabel}",
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { ui.action("cancel") }) {
                Text(
                    ui.t("取消下载"),
                    color = colors.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
internal fun DotnetRuntimeSetupDialog(ui: LauncherUi) {
    val state = ui.state
    val availableChoices = remember(
        state.optBoolean("net10DownloadSupported"),
        state.optBoolean("net11DownloadSupported"),
    ) {
        arm64RuntimeChoices.filter { choice ->
            if (choice.major == "10") state.optBoolean("net10DownloadSupported")
            else state.optBoolean("net11DownloadSupported")
        }
    }
    if (availableChoices.isEmpty()) return

    val preferred = ui.preferences.optString("dotnetRuntime", "10")
    var selectedMajor by remember {
        mutableStateOf(availableChoices.firstOrNull { it.major == preferred }?.major ?: availableChoices.first().major)
    }

    val busy = state.optBoolean("busy")
    val chosen = availableChoices.firstOrNull { it.major == selectedMajor } ?: availableChoices.first()
    val liquid = LocalLauncherSkin.current == "liquid"
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.45f

    LauncherAlertDialog(
        onDismissRequest = { ui.dismissRuntimeSetup() },
        title = { Text(ui.t("下载 .NET 运行时")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    ui.t("首次运行需要下载 .NET 运行时，以运行 tModLoader、游戏本体及商店功能。请选择要下载的版本："),
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = colors.onSurfaceVariant,
                )
                availableChoices.forEach { choice ->
                    val selected = choice.major == chosen.major
                    val installed = if (choice.major == "10") state.optBoolean("net10Installed") else state.optBoolean("net11Installed")
                    val shape = if (liquid) GlassSquircleShape(16.dp) else RoundedCornerShape(12.dp)
                    val fill = if (selected) colors.primary.copy(alpha = if (dark) 0.20f else 0.12f)
                        else colors.onSurface.copy(alpha = if (dark) 0.06f else 0.04f)
                    val stroke = if (selected) colors.primary.copy(alpha = if (dark) 0.65f else 0.55f)
                        else colors.outlineVariant.copy(alpha = 0.65f)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(fill, shape)
                            .border(if (selected) 1.5.dp else 1.dp, stroke, shape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.RadioButton,
                            ) {
                                selectedMajor = choice.major
                                ui.runtimeDownloadError = null
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(20.dp)
                                .border(2.dp, if (selected) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.55f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Box(Modifier.size(10.dp).background(colors.primary, CircleShape))
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    ".NET ${choice.major} (${choice.version})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                )
                                Box(
                                    Modifier
                                        .clip(CircleShape)
                                        .background(colors.onSurface.copy(alpha = if (dark) 0.12f else 0.08f), CircleShape)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        choice.sizeLabel,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                                if (installed) {
                                    Box(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(Color(0xFF86BC75).copy(alpha = 0.22f), CircleShape)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            ui.t("已安装"),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (dark) Color(0xFF9ED48E) else Color(0xFF2F6B22),
                                        )
                                    }
                                } else if (choice.recommended) {
                                    Box(
                                        Modifier
                                            .clip(CircleShape)
                                            .background(colors.primary.copy(alpha = if (dark) 0.24f else 0.14f), CircleShape)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    ) {
                                        Text(
                                            ui.t("推荐"),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.primary,
                                        )
                                    }
                                }
                            }
                            Text(
                                ui.t(choice.description),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                ui.runtimeDownloadError?.let { errorText ->
                    Text(
                        ui.t(errorText),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.error,
                    )
                }
            }
        },
        dismissButton = {
            LibraryButton(ui.t("稍后"), enabled = !busy) { ui.dismissRuntimeSetup() }
        },
        confirmButton = {
            LauncherButton(
                onClick = { ui.startDotnetRuntimeDownload(chosen.major) },
                enabled = !busy,
                highlighted = true,
            ) {
                Text(
                    if (ui.runtimeDownloadError != null) ui.t("重试下载")
                    else ui.t("下载 .NET {version}").replace("{version}", chosen.major),
                )
            }
        },
    )
}
