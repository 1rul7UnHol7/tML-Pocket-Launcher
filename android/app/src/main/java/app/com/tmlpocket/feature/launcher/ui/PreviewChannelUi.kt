package app.com.tmlpocket.feature.launcher.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.com.tmlpocket.BuildConfig
import app.com.tmlpocket.feature.launcher.preview.ChannelRelease
import app.com.tmlpocket.feature.launcher.preview.ChannelReleaseRepository
import app.com.tmlpocket.feature.launcher.preview.ChannelReleasesCatalog
import app.com.tmlpocket.feature.launcher.preview.PreviewCrashUploader
import app.com.tmlpocket.feature.launcher.preview.PreviewKeyManager
import app.com.tmlpocket.feature.releases.ReleaseRelation
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object PreviewGateState {
    var gateVersion by mutableIntStateOf(0)
    fun notifyChanged() { gateVersion++ }
}

private fun isPackageInstalled(context: Context, packageName: String): Boolean =
    runCatching { context.packageManager.getLaunchIntentForPackage(packageName) != null }.getOrDefault(false)

private fun openInstalledPackage(context: Context, packageName: String): Boolean {
    val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(intent); true }.getOrDefault(false)
}

private fun readClipboardText(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
}

private fun launchApkInstaller(context: Context, apkUri: Uri, onFail: (String) -> Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
        val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(permIntent) }
        onFail("Allow installing unknown apps for this launcher, then tap Install again.")
        return
    }
    val install = Intent(Intent.ACTION_VIEW)
        .setDataAndType(apkUri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(install) }
        .onFailure { onFail("Could not open installer. Use Save APK to install manually.") }
}

private fun cacheApkFileUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.controlpacks", file)

@Composable
internal fun PreviewKeyCheckingScreen(ui: LauncherUi) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            CircularProgressIndicator(Modifier.size(30.dp), strokeWidth = 2.5.dp)
            Text(
                ui.t("Verifying tester key…"),
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun PreviewKeyGateScreen(
    ui: LauncherUi,
    initialNotice: String? = null,
    onUnlocked: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val scope = rememberCoroutineScope()
    var keyDraft by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf(initialNotice ?: "") }
    var isError by remember { mutableStateOf(initialNotice != null) }
    var verifying by remember { mutableStateOf(false) }
    val stableInstalled = remember { isPackageInstalled(context, PreviewKeyManager.STABLE_PACKAGE) }

    fun submit() {
        if (verifying) return
        if (keyDraft.isBlank()) {
            isError = true
            feedback = ui.t("Enter a tester key first")
            return
        }
        verifying = true
        isError = false
        feedback = ui.t("Verifying tester key…")
        scope.launch {
            val res = PreviewKeyManager.unlock(context, keyDraft)
            verifying = false
            when (res) {
                is PreviewKeyManager.VerifyResult.Valid -> {
                    isError = false
                    feedback = ui.t("Preview unlocked") + " · ${res.key.displayLabel}"
                    onUnlocked()
                }
                is PreviewKeyManager.VerifyResult.Invalid -> {
                    isError = true
                    feedback = ui.t(res.reason)
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .imePadding()
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .background(colors.surface, shape)
                .border(1.5.dp, colors.primary, shape)
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(
                    Modifier
                        .size(44.dp)
                        .background(colors.primaryContainer, shape)
                        .border(1.dp, colors.primary, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = colors.primary, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("tML Pocket Preview", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Android · v${PreviewCrashUploader.defaultReleaseTag()} (${BuildConfig.VERSION_CODE})",
                        fontSize = 12.sp,
                        color = colors.primary,
                    )
                }
            }

            Text(
                ui.t("Preview builds are for invited testers only. Enter your tester key; first verification binds it to this device."),
                fontSize = 13.sp,
                color = colors.onSurfaceVariant,
                lineHeight = 19.sp,
            )

            OutlinedTextField(
                value = keyDraft,
                onValueChange = {
                    keyDraft = it
                    isError = false
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(ui.t("Tester Key")) },
                placeholder = { Text("TMLP-PV-...", fontFamily = FontFamily.Monospace, fontSize = 12.sp) },
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )

            Text(
                feedback,
                fontSize = 12.sp,
                color = if (isError) colors.error else colors.onSurfaceVariant,
            )

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        val clip = readClipboardText(context)
                        if (clip.isNotEmpty()) {
                            keyDraft = clip
                            isError = false
                        }
                    }) {
                        Text(ui.t("Paste key"))
                    }
                    if (stableInstalled) {
                        TextButton(onClick = { openInstalledPackage(context, PreviewKeyManager.STABLE_PACKAGE) }) {
                            Text(ui.t("Open Stable"))
                        }
                    }
                }
                LauncherButton(onClick = ::submit) {
                    Text(if (verifying) ui.t("Verifying…") else ui.t("Unlock"))
                }
            }
        }
    }
}

@Composable
internal fun UnlockPreviewDialog(
    ui: LauncherUi,
    onDismiss: () -> Unit,
    onUnlocked: (PreviewKeyManager.VerifiedKey) -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var keyDraft by rememberSaveable { mutableStateOf("") }
    var feedback by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }

    fun submit() {
        if (verifying) return
        if (keyDraft.isBlank()) {
            isError = true
            feedback = ui.t("Enter a tester key first")
            return
        }
        verifying = true
        isError = false
        feedback = ui.t("Verifying tester key…")
        scope.launch {
            val res = PreviewKeyManager.unlock(context, keyDraft)
            verifying = false
            when (res) {
                is PreviewKeyManager.VerifyResult.Valid -> {
                    isError = false
                    onUnlocked(res.key)
                }
                is PreviewKeyManager.VerifyResult.Invalid -> {
                    isError = true
                    feedback = ui.t(res.reason)
                }
            }
        }
    }

    LauncherAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(ui.t("Unlock Preview Channel")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    ui.t("Preview builds and changelogs are for testers only. Enter your tester key; first verification binds it to this device."),
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = {
                        keyDraft = it
                        isError = false
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("TMLP-PV-...", fontFamily = FontFamily.Monospace, fontSize = 11.sp) },
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        feedback,
                        Modifier.weight(1f),
                        fontSize = 11.sp,
                        color = if (isError) colors.error else colors.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        val clip = readClipboardText(context)
                        if (clip.isNotEmpty()) {
                            keyDraft = clip
                            isError = false
                        }
                    }) {
                        Text(ui.t("Paste"), fontSize = 12.sp)
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(ui.t("Cancel")) }
        },
        confirmButton = {
            LauncherButton(onClick = ::submit) { Text(if (verifying) ui.t("Verifying…") else ui.t("Unlock")) }
        },
    )
}

/**
 * Clean, human-friendly Stable vs Preview channel switcher & updater.
 * - Top status bar: clearly shows what build you're running + 1-tap Check/Update status
 * - Two clear channel cards (no raw package-ID clutter, single primary action per card)
 * - Single bottom utility bar (All Releases & Changelog · Session Logs · Lock Key)
 */
@Composable
internal fun ReleaseChannelSection(
    ui: LauncherUi,
    onRevoked: () -> Unit = {},
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val skin = LocalLauncherSkin.current
    val btnShape = if (skin == "liquid") RoundedCornerShape(999.dp) else shape

    var verifiedKey by remember { mutableStateOf(PreviewKeyManager.currentVerifiedKey(context)) }
    val unlocked = verifiedKey != null
    val inPreview = BuildConfig.PREVIEW_CHANNEL
    val stableInstalled = remember { isPackageInstalled(context, PreviewKeyManager.STABLE_PACKAGE) }
    val previewInstalled = remember { isPackageInstalled(context, PreviewKeyManager.PREVIEW_PACKAGE) }

    var showUnlockModal by rememberSaveable { mutableStateOf(false) }
    var sheetTab by rememberSaveable { mutableStateOf("") } // "", "stable", "preview", "logs"
    var latestCatalog by remember { mutableStateOf<ChannelReleasesCatalog?>(null) }
    var checkingLatest by remember { mutableStateOf(true) }

    // Online check of the saved key whenever this section appears. Revoked/invalid keys are
    // cleared and immediately lock the preview channel; temporary network errors keep the token.
    LaunchedEffect(Unit) {
        if (PreviewKeyManager.hasStoredKey(context)) {
            val result = PreviewKeyManager.validateStored(context)
            verifiedKey = PreviewKeyManager.currentVerifiedKey(context)
            if (result is PreviewKeyManager.VerifyResult.Invalid && !result.keepStoredKey) {
                PreviewGateState.notifyChanged()
                ui.notify(ui.t(if (result.revoked) "This tester key has been revoked" else result.reason))
                onRevoked()
            }
        } else {
            verifiedKey = null
        }
    }

    LaunchedEffect(Unit) {
        checkingLatest = true
        val res = withContext(Dispatchers.IO) { runCatching { ChannelReleaseRepository.fetch(context, false) } }
        checkingLatest = false
        res.onSuccess { cat ->
            latestCatalog = cat
        }
    }

    val currentChannelLatest = remember(latestCatalog, inPreview) {
        val list = if (inPreview) latestCatalog?.preview else latestCatalog?.stable
        list?.firstOrNull()
    }
    val hasNewerOnCurrent = currentChannelLatest != null &&
        ChannelReleaseRepository.relationToInstalled(currentChannelLatest) == ReleaseRelation.NEWER

    fun openReleasesSheet(tab: String) {
        if (tab == "preview" && !unlocked) {
            showUnlockModal = true
            return
        }
        sheetTab = tab
    }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. Crystal-clear "You are running" status banner + 1-tap Update button
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.primaryContainer.copy(alpha = 0.55f), shape)
                .border(1.dp, colors.primary.copy(alpha = 0.55f), shape)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        ui.t(if (inPreview) "Running: Preview" else "Running: Stable"),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface,
                    )
                    verifiedKey?.let { key ->
                        Text(
                            key.displayLabel,
                            Modifier
                                .background(colors.primary.copy(alpha = 0.16f), btnShape)
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                        )
                    }
                }
                val latestTag = currentChannelLatest?.tag
                Text(
                    "v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})" +
                        when {
                            checkingLatest -> " · ${ui.t("Checking updates…")}"
                            hasNewerOnCurrent && latestTag != null -> " · ${ui.t("Update available")} $latestTag"
                            latestTag != null -> " · ${ui.t("Latest")} $latestTag"
                            else -> ""
                        },
                    fontSize = 11.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LauncherButton(
                onClick = { openReleasesSheet(if (inPreview && unlocked) "preview" else "stable") },
            ) {
                Text(
                    ui.t(if (hasNewerOnCurrent) "Update Now" else "Check Updates"),
                    fontSize = 11.sp,
                )
            }
        }

        // 2. Simple 2-Channel Cards (Stable vs Preview — one clear button per card, zero jargon)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 420.dp
            val stableLatestTag = latestCatalog?.stable?.firstOrNull()?.tag.orEmpty()
            val previewLatestTag = latestCatalog?.preview?.firstOrNull()?.tag.orEmpty()

            val stableCard: @Composable (Modifier) -> Unit = { mod ->
                SimpleChannelCard(
                    modifier = mod,
                    title = ui.t("Stable"),
                    subtitle = stableLatestTag.ifBlank { ui.t("Official Channel") },
                    badge = ui.t(if (!inPreview) "Active" else if (stableInstalled) "Installed" else "Not installed"),
                    active = !inPreview,
                    locked = false,
                    description = ui.t("Official releases for everyday play."),
                    actionLabel = ui.t(
                        when {
                            !inPreview -> "Releases & Notes"
                            stableInstalled -> "Open Stable"
                            else -> "Get Stable"
                        },
                    ),
                    actionPrimary = inPreview,
                    onAction = {
                        when {
                            !inPreview -> openReleasesSheet("stable")
                            stableInstalled -> {
                                if (!openInstalledPackage(context, PreviewKeyManager.STABLE_PACKAGE)) {
                                    ui.notify(ui.t("Could not launch Stable app"))
                                }
                            }
                            else -> openReleasesSheet("stable")
                        }
                    },
                    btnShape = btnShape,
                )
            }

            val previewCard: @Composable (Modifier) -> Unit = { mod ->
                SimpleChannelCard(
                    modifier = mod,
                    title = ui.t("Preview"),
                    subtitle = if (unlocked) previewLatestTag.ifBlank { ui.t("Preview Channel") } else ui.t("Key Required"),
                    badge = ui.t(
                        when {
                            !unlocked -> "Locked"
                            inPreview -> "Active"
                            previewInstalled -> "Installed"
                            else -> "Not installed"
                        },
                    ),
                    active = inPreview && unlocked,
                    locked = !unlocked,
                    description = ui.t(
                        if (unlocked) "Early builds installed alongside Stable. Never overwrites Stable."
                        else "Invite-only early test builds. Enter your tester key to unlock.",
                    ),
                    actionLabel = ui.t(
                        when {
                            !unlocked -> "Unlock with Key"
                            inPreview -> "Update & Changelog"
                            previewInstalled -> "Open Preview"
                            else -> "Get Preview"
                        },
                    ),
                    actionPrimary = !unlocked || !inPreview,
                    onAction = {
                        when {
                            !unlocked -> showUnlockModal = true
                            inPreview -> openReleasesSheet("preview")
                            previewInstalled -> {
                                if (!openInstalledPackage(context, PreviewKeyManager.PREVIEW_PACKAGE)) {
                                    ui.notify(ui.t("Could not launch Preview app"))
                                }
                            }
                            else -> openReleasesSheet("preview")
                        }
                    },
                    btnShape = btnShape,
                )
            }

            if (sideBySide) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    stableCard(Modifier.weight(1f).fillMaxHeight())
                    previewCard(Modifier.weight(1f).fillMaxHeight())
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    stableCard(Modifier.fillMaxWidth())
                    previewCard(Modifier.fillMaxWidth())
                }
            }
        }

        // 3. Single Clean Footer Bar: Shared saves note + History / Logs / Lock Key
        Row(
            Modifier
                .fillMaxWidth()
                .background(colors.surfaceVariant.copy(alpha = 0.35f), shape)
                .border(1.dp, colors.outline, shape)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                ui.t("Worlds, players & mods are shared between Stable and Preview."),
                Modifier.weight(1f).padding(end = 8.dp),
                fontSize = 11.sp,
                color = colors.onSurfaceVariant,
                lineHeight = 15.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = { openReleasesSheet("logs") },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(ui.t("Logs"), fontSize = 11.sp)
                }
                if (unlocked) {
                    TextButton(
                        onClick = {
                            PreviewKeyManager.lock(context)
                            verifiedKey = null
                            PreviewGateState.notifyChanged()
                            ui.notify(ui.t("Preview channel locked"))
                            if (BuildConfig.IS_PREVIEW) onRevoked()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(ui.t("Lock Key"), fontSize = 11.sp, color = colors.error)
                    }
                }
            }
        }
    }

    if (showUnlockModal) {
        UnlockPreviewDialog(
            ui = ui,
            onDismiss = { showUnlockModal = false },
            onUnlocked = { key ->
                verifiedKey = key
                showUnlockModal = false
                ui.notify("${ui.t("Unlocked Preview Channel")} · ${key.displayLabel}")
            },
        )
    }

    if (sheetTab.isNotEmpty()) {
        ReleasesAndLogsSheet(
            ui = ui,
            initialTab = sheetTab,
            previewUnlocked = unlocked,
            onRequestUnlock = { showUnlockModal = true },
            onClose = { sheetTab = "" },
        )
    }
}

@Composable
private fun SimpleChannelCard(
    modifier: Modifier,
    title: String,
    subtitle: String,
    badge: String,
    active: Boolean,
    locked: Boolean,
    description: String,
    actionLabel: String,
    actionPrimary: Boolean,
    onAction: () -> Unit,
    btnShape: Shape,
) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Column(
        modifier
            .background(if (active) colors.primaryContainer.copy(alpha = 0.65f) else colors.surfaceVariant.copy(alpha = 0.42f), shape)
            .border(if (active) 2.dp else 1.dp, if (active) colors.primary else colors.outline, shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (locked) Icon(Icons.Rounded.Lock, null, Modifier.size(14.dp), tint = colors.primary)
                    Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    badge,
                    Modifier
                        .background(if (active) colors.primary else colors.surface, btnShape)
                        .border(1.dp, if (active) colors.primary else colors.outline, btnShape)
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (active) colors.onPrimary else colors.onSurfaceVariant,
                )
            }
            Text(subtitle, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = colors.primary)
            Text(description, fontSize = 12.sp, color = colors.onSurfaceVariant, lineHeight = 16.sp)
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(btnShape)
                .background(if (actionPrimary) colors.primary else colors.surface)
                .border(1.dp, if (actionPrimary) colors.primary else colors.outline, btnShape)
                .clickable(onClick = onAction)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                actionLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (actionPrimary) colors.onPrimary else colors.onSurface,
            )
        }
    }
}

@Composable
internal fun ReleasesAndLogsSheet(
    ui: LauncherUi,
    initialTab: String,
    previewUnlocked: Boolean,
    onRequestUnlock: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    val skin = LocalLauncherSkin.current
    val btnShape = if (skin == "liquid") RoundedCornerShape(999.dp) else shape

    var activeTab by rememberSaveable { mutableStateOf(initialTab) }
    var catalog by remember { mutableStateOf<ChannelReleasesCatalog?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf("") }
    var selectedIdx by remember { mutableIntStateOf(0) }

    // Download state (Direct 1-tap Install OR Save-As export)
    var pendingSaveRelease by remember { mutableStateOf<ChannelRelease?>(null) }
    var downgradeConfirmRelease by remember { mutableStateOf<ChannelRelease?>(null) }
    var downloadingTag by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    var readyApkUri by remember { mutableStateOf<Uri?>(null) }
    var readyApkTag by remember { mutableStateOf<String?>(null) }

    val saveApkPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
    ) { uri ->
        val rel = pendingSaveRelease
        pendingSaveRelease = null
        if (uri == null || rel == null || rel.apkUrl.isNullOrBlank()) return@rememberLauncherForActivityResult
        downloadingTag = rel.tag
        downloadProgress = 0L to rel.apkSizeBytes
        readyApkUri = null
        readyApkTag = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ChannelReleaseRepository.downloadApkToUri(context, rel.apkUrl, uri) { done, total ->
                        downloadProgress = done to total
                    }
                }
            }
            downloadingTag = null
            result.onSuccess {
                readyApkUri = uri
                readyApkTag = rel.tag
                ui.notify("${ui.t("APK saved")} (${rel.tag})")
            }.onFailure { err ->
                ui.notify("${ui.t("Download failed")}: ${err.message ?: "Error"}")
            }
        }
    }

    fun startDirectInstall(release: ChannelRelease) {
        if (release.apkUrl.isNullOrBlank()) {
            ui.open(release.htmlUrl)
            return
        }
        downloadingTag = release.tag
        downloadProgress = 0L to release.apkSizeBytes
        readyApkUri = null
        readyApkTag = null
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    ChannelReleaseRepository.downloadApkToCacheFile(
                        context,
                        release.apkUrl,
                        release.apkName ?: "tML-Pocket-${release.tag}.apk",
                    ) { done, total ->
                        downloadProgress = done to total
                    }
                }
            }
            downloadingTag = null
            result.onSuccess { file ->
                val uri = runCatching { cacheApkFileUri(context, file) }.getOrNull()
                if (uri != null) {
                    readyApkUri = uri
                    readyApkTag = release.tag
                    launchApkInstaller(context, uri) { msg -> ui.notify(ui.t(msg)) }
                } else {
                    ui.notify(ui.t("Downloaded; use Save APK to install manually."))
                }
            }.onFailure { err ->
                ui.notify("${ui.t("Download failed")}: ${err.message ?: "Error"}")
            }
        }
    }

    fun startSaveAsDownload(release: ChannelRelease) {
        if (release.apkUrl.isNullOrBlank()) {
            ui.open(release.htmlUrl)
            return
        }
        pendingSaveRelease = release
        saveApkPicker.launch(release.apkName ?: "tML-Pocket-${release.tag}.apk")
    }

    fun loadCatalog(force: Boolean) {
        scope.launch {
            loading = true
            errorMsg = ""
            val res = withContext(Dispatchers.IO) { runCatching { ChannelReleaseRepository.fetch(context, force) } }
            loading = false
            res.onSuccess { cat ->
                catalog = cat
            }.onFailure { err ->
                errorMsg = err.message ?: ui.t("Could not fetch releases")
            }
        }
    }

    LaunchedEffect(Unit) { loadCatalog(false) }

    LauncherPopup(onClose, LauncherPopupKind.Sheet) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Sheet Header
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(ui.t("Versions & Notes"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(4.dp))
                    SheetTabPill(ui.t("Stable"), activeTab == "stable", btnShape) { activeTab = "stable"; selectedIdx = 0 }
                    SheetTabPill(
                        if (previewUnlocked) ui.t("Preview") else ui.t("Preview (Locked)"),
                        activeTab == "preview",
                        btnShape,
                    ) {
                        if (!previewUnlocked) onRequestUnlock()
                        else { activeTab = "preview"; selectedIdx = 0 }
                    }
                    SheetTabPill(ui.t("Session Logs"), false, btnShape) {
                        onClose()
                        ui.navigate("logs")
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (activeTab != "logs") {
                        TextButton(onClick = { loadCatalog(true) }, enabled = !loading) {
                            Text(ui.t("Refresh"), fontSize = 12.sp)
                        }
                    }
                    PackButton("×", accessibility = ui.t("Close"), click = onClose)
                }
            }

            HorizontalDivider(color = colors.outline)

            run {
                val items = when (activeTab) {
                    "preview" -> catalog?.preview.orEmpty()
                    else -> catalog?.stable.orEmpty()
                }
                when {
                    loading && catalog == null -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.5.dp)
                                Text(ui.t("Loading releases…"), fontSize = 12.sp, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                    errorMsg.isNotEmpty() && items.isEmpty() -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(errorMsg, fontSize = 13.sp, color = colors.error)
                                LauncherButton(onClick = { loadCatalog(true) }) { Text(ui.t("Retry")) }
                            }
                        }
                    }
                    items.isEmpty() -> {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(ui.t("No releases published in this channel yet."), fontSize = 13.sp, color = colors.onSurfaceVariant)
                        }
                    }
                    else -> {
                        val safeIdx = selectedIdx.coerceIn(0, items.lastIndex)
                        val selected = items[safeIdx]
                        val relation = ChannelReleaseRepository.relationToInstalled(selected)

                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val wide = maxWidth >= 520.dp
                            val listPane: @Composable (Modifier) -> Unit = { mod ->
                                Column(
                                    mod.verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items.forEachIndexed { idx, rel ->
                                        val relState = ChannelReleaseRepository.relationToInstalled(rel)
                                        val isSel = idx == safeIdx
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .clip(shape)
                                                .background(if (isSel) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.4f))
                                                .border(if (isSel) 2.dp else 1.dp, if (isSel) colors.primary else colors.outline, shape)
                                                .clickable { selectedIdx = idx }
                                                .padding(10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(rel.tag, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val sizeTxt = if (rel.apkSizeBytes > 0) " · ${librarySize(rel.apkSizeBytes)}" else ""
                                                Text("${rel.shortDate}$sizeTxt", fontSize = 11.sp, color = colors.onSurfaceVariant)
                                            }
                                            val badgeTxt = when {
                                                idx == 0 && relState == ReleaseRelation.CURRENT -> ui.t("Latest")
                                                relState == ReleaseRelation.CURRENT -> ui.t("Current version")
                                                relState == ReleaseRelation.NEWER -> ui.t("Update")
                                                else -> ui.t("Past")
                                            }
                                            Text(
                                                badgeTxt,
                                                Modifier
                                                    .background(if (idx == 0) colors.primary else colors.surface, shape)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                fontSize = 10.sp,
                                                color = if (idx == 0) colors.onPrimary else colors.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }

                            val detailPane: @Composable (Modifier) -> Unit = { mod ->
                                Column(mod, verticalArrangement = Arrangement.SpaceBetween) {
                                    Column(
                                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(selected.tag, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                                SettingsBadge(if (selected.isPrerelease) ui.t("Preview") else ui.t("Stable"))
                                            }
                                            val sizeTxt = if (selected.apkSizeBytes > 0) " · ${librarySize(selected.apkSizeBytes)}" else ""
                                            Text("${selected.shortDate}$sizeTxt", fontSize = 11.sp, color = colors.onSurfaceVariant)
                                        }
                                        if (selected.notes.isEmpty()) {
                                            Text(ui.t("No release notes available."), fontSize = 12.sp, color = colors.onSurfaceVariant)
                                        } else {
                                            selected.notes.forEach { line ->
                                                Text("• $line", fontSize = 12.sp, color = colors.onSurfaceVariant, lineHeight = 18.sp)
                                            }
                                        }
                                    }

                                    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        HorizontalDivider(color = colors.outline)
                                        if (downloadingTag == selected.tag) {
                                            val (done, total) = downloadProgress ?: (0L to 0L)
                                            val progress = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                                            if (progress != null) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                            else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                            Text(
                                                "${ui.t("Downloading APK…")} ${librarySize(done)}${if (total > 0) " / ${librarySize(total)}" else ""}",
                                                fontSize = 11.sp,
                                                color = colors.primary,
                                            )
                                        }
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            val hintText = when {
                                                readyApkTag == selected.tag && readyApkUri != null -> ui.t("Downloaded. Tap Install APK to update.")
                                                relation == ReleaseRelation.OLDER -> ui.t("Older build: uninstall current app first (saves stay safe).")
                                                else -> ui.t("Downloads and launches Android's installer directly.")
                                            }
                                            Text(hintText, Modifier.weight(1f).padding(end = 8.dp), fontSize = 11.sp, color = colors.onSurfaceVariant)
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                TextButton(
                                                    onClick = {
                                                        if (relation == ReleaseRelation.OLDER) downgradeConfirmRelease = selected
                                                        else startSaveAsDownload(selected)
                                                    },
                                                    enabled = downloadingTag == null,
                                                ) {
                                                    Text(ui.t("Save APK"), fontSize = 12.sp)
                                                }
                                                if (readyApkTag == selected.tag && readyApkUri != null) {
                                                    LauncherButton(onClick = {
                                                        launchApkInstaller(context, readyApkUri!!) { msg -> ui.notify(ui.t(msg)) }
                                                    }) { Text(ui.t("Install APK"), fontSize = 12.sp) }
                                                } else {
                                                    LauncherButton(
                                                        onClick = {
                                                            if (relation == ReleaseRelation.OLDER) downgradeConfirmRelease = selected
                                                            else startDirectInstall(selected)
                                                        },
                                                        enabled = downloadingTag == null,
                                                    ) {
                                                        Text(
                                                            ui.t(if (relation == ReleaseRelation.OLDER) "Downgrade…" else "Download and install"),
                                                            fontSize = 12.sp,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (wide) {
                                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    listPane(Modifier.weight(0.42f).fillMaxHeight())
                                    detailPane(Modifier.weight(0.58f).fillMaxHeight())
                                }
                            } else {
                                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    listPane(Modifier.heightIn(max = 150.dp).fillMaxWidth())
                                    HorizontalDivider(color = colors.outline)
                                    detailPane(Modifier.weight(1f).fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    downgradeConfirmRelease?.let { rel ->
        val sharedActive = ui.state.optBoolean("storageGranted")
        LauncherAlertDialog(
            onDismissRequest = { downgradeConfirmRelease = null },
            title = { Text(ui.t("Downgrade Warning")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        ui.t("Android blocks in-place downgrades. Save the target APK first, then uninstall the current app and install the saved APK."),
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                    Text(
                        ui.t(
                            if (sharedActive) "Shared Storage (/sdcard/tML Pocket Launcher) is active: uninstalling will keep your worlds, players, and mods safe."
                            else "Warning: Shared Storage is not active! Uninstalling may remove app-private saves. Enable Shared Storage or back up saves first.",
                        ),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (sharedActive) colors.primary else colors.error,
                    )
                }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { downgradeConfirmRelease = null }) { Text(ui.t("Cancel")) }
                    TextButton(onClick = {
                        downgradeConfirmRelease = null
                        val uninstall = Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { context.startActivity(uninstall) }
                    }) { Text(ui.t("Uninstall App")) }
                }
            },
            confirmButton = {
                LauncherButton(onClick = {
                    downgradeConfirmRelease = null
                    startSaveAsDownload(rel)
                }) { Text(ui.t("Save APK First")) }
            },
        )
    }
}

@Composable
internal fun PreviewCrashUploadSheet(
    ui: LauncherUi,
    zipFile: File,
    onShareFile: (File) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var note by rememberSaveable(zipFile.absolutePath) { mutableStateOf("") }
    var uploading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<PreviewCrashUploader.UploadResult?>(null) }

    val sizeKb = (zipFile.length() / 1024L).coerceAtLeast(1L)
    val sizeLabel = if (sizeKb >= 1024L) {
        String.format(java.util.Locale.US, "%.2f MB", zipFile.length() / (1024.0 * 1024.0))
    } else {
        "$sizeKb KB"
    }

    LauncherAlertDialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        title = { Text(ui.t("Share or Upload Diagnostic Bundle")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "${zipFile.name} · $sizeLabel",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (result !is PreviewCrashUploader.UploadResult.Success) {
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it.take(300) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !uploading,
                        singleLine = true,
                        label = { Text(ui.t("Additional notes (optional)")) },
                        placeholder = { Text(ui.t("e.g. Crashed while loading a Calamity world")) },
                    )
                }
                if (uploading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(ui.t("Uploading to tML Bot for automatic analysis…"), fontSize = 12.sp, color = colors.onSurfaceVariant)
                    }
                }
                when (val r = result) {
                    is PreviewCrashUploader.UploadResult.Success -> {
                        val idLine = listOfNotNull(
                            r.reportNo?.let { "Report #$it" },
                            r.caseCode?.let { "Vault $it" },
                        ).joinToString(" · ")
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .background(colors.primaryContainer.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .border(1.dp, colors.primary, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                ui.t("Uploaded to tML Bot") + if (idLine.isNotEmpty()) " ($idLine)" else "",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primary,
                            )
                            Text(ui.t(r.verdict), fontSize = 12.sp, color = colors.onSurface)
                            if (r.suggestion.isNotBlank()) {
                                Text(
                                    r.suggestion.take(260),
                                    fontSize = 11.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    is PreviewCrashUploader.UploadResult.Failure -> {
                        Text(ui.t(r.reason), fontSize = 12.sp, color = colors.error)
                    }
                    null -> Unit
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(enabled = !uploading, onClick = onDismiss) { Text(ui.t("Close")) }
                TextButton(
                    enabled = !uploading,
                    onClick = {
                        onDismiss()
                        onShareFile(zipFile)
                    },
                ) { Text(ui.t("Share ZIP File")) }
            }
        },
        confirmButton = {
            if (result !is PreviewCrashUploader.UploadResult.Success) {
                LauncherButton(
                    enabled = !uploading,
                    highlighted = true,
                    onClick = {
                        uploading = true
                        result = null
                        scope.launch {
                            val res = PreviewCrashUploader.upload(
                                context = context,
                                zipFile = zipFile,
                                note = note,
                            )
                            uploading = false
                            result = res
                        }
                    },
                ) { Text(ui.t("Upload to tML Bot")) }
            }
        },
    )
}

@Composable
private fun SheetTabPill(
    label: String,
    active: Boolean,
    shape: Shape,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Text(
        label,
        Modifier
            .clip(shape)
            .background(if (active) colors.primaryContainer else colors.surface)
            .border(1.dp, if (active) colors.primary else colors.outline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = if (active) colors.primary else colors.onSurface,
    )
}
