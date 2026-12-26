package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.com.tmlpocket.feature.mods.TmodArchiveInfo
import app.com.tmlpocket.feature.mods.TmodExtractResult
import app.com.tmlpocket.feature.mods.TmodExtractSelection

internal data class TmodExtractOptionsState(
    val info: TmodArchiveInfo,
    val onConfirm: (TmodExtractSelection) -> Unit,
    val onCancel: () -> Unit,
)

internal data class TmodExtractResultState(
    val fileName: String,
    val result: TmodExtractResult,
    val onShare: () -> Unit,
    val onDismiss: () -> Unit,
)

internal fun formatByteSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = -1
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return String.format(java.util.Locale.ROOT, "%.1f %s", value, units[unit])
}

@Composable
internal fun TmodExtractOptionsDialog(ui: LauncherUi, state: TmodExtractOptionsState) {
    val info = state.info
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    var code by remember(info) { mutableStateOf(true) }
    var symbols by remember(info) { mutableStateOf(true) }
    var sources by remember(info) { mutableStateOf(true) }
    var resources by remember(info) { mutableStateOf(true) }
    var metadata by remember(info) { mutableStateOf(true) }
    var report by remember(info) { mutableStateOf(false) }
    var emptySelection by remember(info) { mutableStateOf(false) }

    val selection = TmodExtractSelection(
        code = info.codeCount > 0 && code,
        symbols = info.symbolCount > 0 && symbols,
        sources = info.sourceCount > 0 && sources,
        resources = info.resourceCount > 0 && resources,
        metadata = info.metadataCount > 0 && metadata,
        report = report,
    )

    LauncherAlertDialog(
        onDismissRequest = state.onCancel,
        title = { Text(ui.t("提取 .tmod")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceVariant.copy(alpha = 0.32f), shape)
                        .border(1.dp, colors.outline, shape)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TmodSummaryLine(
                        ui.t("模组：{name}").replace("{name}", info.name.ifBlank { "mod" }),
                        fontWeight = FontWeight.SemiBold,
                    )
                    TmodSummaryLine(ui.t("版本：{version}").replace("{version}", info.version.ifBlank { "-" }))
                    TmodSummaryLine(ui.t("tModLoader：{version}").replace("{version}", info.loaderVersion))
                    TmodSummaryLine(
                        ui.t("条目：{count} 个 · 解压后 {unpacked} · 压缩后 {packed}")
                            .replace("{count}", info.entryCount.toString())
                            .replace("{unpacked}", formatByteSize(info.unpackedBytes))
                            .replace("{packed}", formatByteSize(info.packedBytes)),
                    )
                    TmodSummaryLine(
                        ui.t("内容：代码 {dll} · 符号 {pdb} · 源码 {cs} · 资源 {resources} · 元数据 {info}")
                            .replace("{dll}", info.codeCount.toString())
                            .replace("{pdb}", info.symbolCount.toString())
                            .replace("{cs}", info.sourceCount.toString())
                            .replace("{resources}", info.resourceCount.toString())
                            .replace("{info}", info.metadataCount.toString()),
                    )
                    if (info.sourceCount == 0) {
                        Text(
                            ui.t("此模组不含 C# 源码；提取无法还原原始 .cs 文件。"),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.primary,
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (info.codeCount > 0) {
                        TmodCheckRow(ui.t("代码（.dll）"), code) { code = it }
                    }
                    if (info.symbolCount > 0) {
                        TmodCheckRow(ui.t("调试符号（.pdb）"), symbols) { symbols = it }
                    }
                    if (info.sourceCount > 0) {
                        TmodCheckRow(ui.t("C# 源码（.cs）"), sources) { sources = it }
                    }
                    if (info.resourceCount > 0) {
                        TmodCheckRow(ui.t("资源文件"), resources) { resources = it }
                    }
                    if (info.metadataCount > 0) {
                        TmodCheckRow(ui.t("模组信息（Info）"), metadata) { metadata = it }
                    }
                    TmodCheckRow(ui.t("文件大小报告（_file_sizes.txt）"), report) { report = it }
                }

                if (emptySelection) {
                    Text(
                        ui.t("请至少选择一种要提取的内容"),
                        fontSize = 12.sp,
                        color = colors.error,
                    )
                }
            }
        },
        dismissButton = {
            LauncherButton(onClick = state.onCancel) { Text(ui.t("取消")) }
        },
        confirmButton = {
            LauncherButton(
                highlighted = true,
                onClick = {
                    if (!selection.hasEntries) {
                        emptySelection = true
                        ui.notify(ui.t("请至少选择一种要提取的内容"))
                    } else {
                        emptySelection = false
                        state.onConfirm(selection)
                    }
                },
            ) { Text(ui.t("确定")) }
        },
    )
}

@Composable
internal fun TmodExtractResultDialog(ui: LauncherUi, state: TmodExtractResultState) {
    val info = state.result.info
    val result = state.result
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small

    LauncherAlertDialog(
        onDismissRequest = state.onDismiss,
        title = { Text(ui.t("提取完成")) },
        text = {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceVariant.copy(alpha = 0.32f), shape)
                    .border(1.dp, colors.outline, shape)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TmodSummaryLine(
                    ui.t("已提取 .tmod：{name}").replace("{name}", info.name.ifBlank { "mod" }),
                    fontWeight = FontWeight.SemiBold,
                )
                TmodSummaryLine(
                    ui.t("已提取 {count} 个条目（{size}）")
                        .replace("{count}", result.extractedCount.toString())
                        .replace("{size}", formatByteSize(result.extractedBytes)),
                )
                TmodSummaryLine(ui.t("保存为：{file}").replace("{file}", state.fileName))
                if (result.reportAdded) {
                    TmodSummaryLine(ui.t("已附加文件大小报告：_file_sizes.txt"), color = colors.primary)
                }
            }
        },
        dismissButton = {
            LauncherButton(onClick = {
                state.onDismiss()
                state.onShare()
            }) { Text(ui.t("分享")) }
        },
        confirmButton = {
            LauncherButton(highlighted = true, onClick = state.onDismiss) { Text(ui.t("完成")) }
        },
    )
}

@Composable
private fun TmodSummaryLine(
    text: String,
    fontWeight: FontWeight = FontWeight.Normal,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
) {
    Text(
        text,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = fontWeight,
        color = color,
    )
}

@Composable
private fun TmodCheckRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, fontSize = 13.sp, color = colors.onSurface)
    }
}
