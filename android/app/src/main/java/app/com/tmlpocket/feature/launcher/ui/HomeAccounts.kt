package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.com.tmlpocket.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

internal data class HomeAccount(
    val platform: String,
    val phase: String,
    val id: String = "",
    val name: String = "",
    val avatar: String = "",
) {
    val label get() = if (platform == "steam") "Steam" else "GOG"
    val ready get() = phase == "ready"
    val status get() = when (phase) {
        "external" -> LAUNCH_STEAM_CLIENT
        "ready" -> "Signed in"
        "signedOut", "disconnected", "error" -> "Signed out"
        "unknown" -> "Unknown"
        else -> "Checking"
    }
}

internal fun List<HomeAccount>.primaryAccount(source: String): HomeAccount? =
    firstOrNull { it.ready && it.platform == source } ?: firstOrNull { it.ready }

private fun profiles(status: JSONObject?, fallback: String) = listOf("steam", "gog").map { platform ->
    if (platform == "steam") return@map HomeAccount(platform, "external")
    val data = status?.optJSONObject(platform)
    val phase = data?.optString("phase", fallback) ?: fallback
    if (data == null || phase != "ready") HomeAccount(platform, phase)
    else HomeAccount(platform, phase, data.optString("id"), data.optString("name"), data.optString("avatarUrl"))
}

@Composable
internal fun HomeAccounts(ui: LauncherUi, compact: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    var accounts by remember(ui) { mutableStateOf(profiles(null, "loading")) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(ui, lifecycle, expanded) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                accounts = try {
                    profiles(ui.request("store.profiles") as JSONObject, "unknown")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    profiles(null, "unknown")
                }
                // Sign-ins and persona callbacks are asynchronous. Guests need no polling.
                if (accounts.all { it.phase == "signedOut" || it.phase == "external" }) break
                delay(when {
                    accounts.any { it.status == "Checking" } -> 1_800L
                    expanded -> 5_000L
                    else -> 15_000L
                })
            }
        }
    }
    val primary = accounts.primaryAccount(ui.state.libraryString("terrariaSource"))
    val status = ui.t(accounts.firstOrNull { it.phase != "external" && it.status != "Signed out" }?.status ?: "Signed out")
    val both = accounts.all { it.ready }
    fun accountTitle(account: HomeAccount) = if (account.phase == "external") ui.t(account.status)
        else "${account.label} · ${ui.t(account.status)}"
    val description = ui.t("Store accounts") + ", " + accounts.joinToString(", ") {
        "${accountTitle(it)} ${it.id}".trimEnd()
    }
    Row(
        Modifier.height(40.dp).clip(CircleShape).clickable(role = Role.Button) { expanded = true }
            .semantics { contentDescription = description }.padding(horizontal = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ProfileAvatar(primary, small = true)
        if (!compact) {
            Column(Modifier.widthIn(max = 124.dp).padding(end = 3.dp)) {
                Text(if (primary == null) status else primary.label + if (both) " +1" else "",
                    fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 15.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (primary != null) Text(primary.id.ifBlank { primary.name.ifBlank { ui.t("Signed in") } },
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp, lineHeight = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (expanded) LauncherAlertDialog(
        onDismissRequest = { expanded = false },
        title = { Text(ui.t("Store accounts")) },
        text = {
            Column {
                accounts.forEach { account ->
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) {
                        expanded = false
                        ui.navigate(account.platform)
                    }.padding(horizontal = 8.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ProfileAvatar(account, small = false)
                        Column(Modifier.weight(1f)) {
                            Text(accountTitle(account), style = MaterialTheme.typography.titleSmall)
                            if (account.name.isNotBlank()) Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (account.id.isNotBlank()) Text("ID  ${account.id}", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(painterResource(R.drawable.launcher_chevron), null, Modifier.size(14.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { expanded = false }) { Text(ui.t("Close")) } },
    )
}

@Composable
private fun ProfileAvatar(account: HomeAccount?, small: Boolean) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.size(if (small) 28.dp else 42.dp)) {
        Box(Modifier.fillMaxSize().clip(CircleShape).background(colors.primaryContainer), contentAlignment = Alignment.Center) {
            StoreImage(account?.avatar.orEmpty(), null, Modifier.fillMaxSize()) {
                val icon = when (account?.platform) {
                    "steam" -> R.drawable.library_steam_brand
                    "gog" -> R.drawable.library_gog_brand
                    else -> R.drawable.launcher_user
                }
                Icon(painterResource(icon), null, Modifier.fillMaxSize(.65f), tint = colors.onPrimaryContainer)
            }
        }
        if (account?.ready == true) Box(Modifier.align(Alignment.BottomEnd).size(10.dp)
            .background(Color(0xff28b978), CircleShape).border(1.5.dp, colors.surface, CircleShape))
    }
}
