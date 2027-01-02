package app.com.tmlpocket.feature.game

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.com.tmlpocket.R
import app.com.tmlpocket.core.ui.LauncherFont
import app.com.tmlpocket.core.ui.LauncherSurfaceButton
import app.com.tmlpocket.core.ui.TmlShape
import app.com.tmlpocket.core.ui.launcherColors
import app.com.tmlpocket.core.ui.launcherTypography

internal enum class GameTool(val label: Int) {
    CONTROLS(R.string.game_tools_edit_controls),
    INVENTORY(R.string.game_tools_edit_inventory),
    HUD(R.string.game_tools_edit_hud),
    TITLE(R.string.game_tools_edit_title),
    TOGGLE_CONTROLS(R.string.game_tools_hide_controls),
    HIDE_TOOLS(R.string.game_tools_hide_tools),
    KEYBOARD(R.string.game_tools_keyboard),
    SHARE(R.string.game_tools_share),
}

/** Compose only the visible controls. The game surface keeps touches outside their bounds. */
internal class GameToolsView(
    context: Context,
    private val font: String,
    private val content: @Composable () -> Unit,
) : AbstractComposeView(context) {
    override val shouldCreateCompositionOnAttachedToWindow = false

    @Composable
    override fun Content() {
        MaterialTheme(
            colorScheme = remember { launcherColors("tml", dark = true) },
            typography = remember { launcherTypography(LauncherFont.resolve(context, font)) },
            shapes = Shapes(small = TmlShape),
            content = content,
        )
    }
}

@Composable
internal fun GameToolsHandle(
    label: String,
    expanded: Boolean,
    motion: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val face = animateColorAsState(
        if (expanded) colors.primary else colors.surface,
        tween(if (motion) 140 else 0), label = "Tools handle",
    )
    val ink = if (expanded) colors.onPrimary else colors.onSurface
    val grip = if (expanded) colors.onPrimary else colors.primary
    Box(
        modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(colors.background.copy(alpha = .8f), shape)
                .padding(bottom = 2.dp)
                .background(face.value, shape)
                .border(1.dp, colors.primary.copy(alpha = if (expanded) 1f else .55f), shape)
                .padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        repeat(2) {
                            Spacer(Modifier.size(3.dp).background(grip.copy(alpha = .8f), CircleShape))
                        }
                    }
                }
            }
            Text(label, color = ink, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
internal fun GameToolsPanel(
    strings: Context,
    motion: Boolean,
    onClose: () -> Unit,
    onAction: (GameTool) -> Unit,
    onSteam: (() -> Unit)?,
    controlsHidden: Boolean,
    virtualMouse: Boolean,
    onVirtualMouse: (Boolean) -> Unit,
    tuckEnabled: Boolean,
    onTuck: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val width = 344.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    Surface(
        modifier = Modifier.width(width).background(colors.background.copy(alpha = .8f), TmlShape)
            .padding(bottom = 2.dp),
        shape = TmlShape,
        color = colors.surface,
        border = BorderStroke(2.dp, colors.outline),
    ) {
        Column(Modifier.padding(2.dp)) {
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.horizontalGradient(listOf(colors.primaryContainer, colors.surface)))
                    .padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    strings.getString(R.string.game_tools),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                TextButton(onClick = onClose, shape = TmlShape) {
                    Text(strings.getString(R.string.close), style = MaterialTheme.typography.labelLarge)
                }
            }
            HorizontalDivider(color = colors.outline)
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    SectionTitle(strings.getString(R.string.game_tools_quick))
                    QuickRow(strings, motion, GameTool.KEYBOARD, GameTool.SHARE, onAction)
                    Spacer(Modifier.height(8.dp))
                    QuickRow(strings, motion, GameTool.TOGGLE_CONTROLS, GameTool.HIDE_TOOLS, onAction, controlsHidden)
                    Spacer(Modifier.height(8.dp))
                    SectionTitle(strings.getString(R.string.game_tools_layout))
                    Column(
                        Modifier.clip(TmlShape).background(colors.background.copy(alpha = .6f))
                            .border(1.dp, colors.outline, TmlShape),
                    ) {
                        EditorRow(strings, GameTool.CONTROLS, GameTool.INVENTORY, onAction)
                        HorizontalDivider(color = colors.outline.copy(alpha = .65f))
                        EditorRow(strings, GameTool.HUD, GameTool.TITLE, onAction)
                    }
                }
                HorizontalDivider(color = colors.outline)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        strings.getString(R.string.game_tools_virtual_mouse),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Switch(
                        checked = virtualMouse,
                        onCheckedChange = onVirtualMouse,
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
                HorizontalDivider(color = colors.outline)
                if (tuckEnabled) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button, onClick = onTuck)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            strings.getString(R.string.game_tools_tuck),
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.onSurface,
                        )
                    }
                } else {
                    Text(
                        strings.getString(R.string.game_tools_back_hint),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (onSteam != null) SteamRow(strings) {
                    onClose()
                    onSteam()
                }
            }
        }
    }
}

@Composable
private fun QuickRow(
    strings: Context,
    motion: Boolean,
    first: GameTool,
    second: GameTool,
    onAction: (GameTool) -> Unit,
    controlsHidden: Boolean = false,
) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (action in listOf(first, second)) {
            LauncherSurfaceButton(
                onClick = { onAction(action) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
                tml = true,
                motion = motion,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp),
            ) {
                val label = if (action == GameTool.TOGGLE_CONTROLS && controlsHidden) {
                    R.string.game_tools_restore_controls
                } else action.label
                Text(strings.getString(label), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EditorRow(strings: Context, first: GameTool, second: GameTool, onAction: (GameTool) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        for (action in listOf(first, second)) {
            if (action == second) {
                VerticalDivider(Modifier.height(22.dp), color = MaterialTheme.colorScheme.outline)
            }
            Box(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { onAction(action) }.padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(strings.getString(action.label), style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SteamRow(strings: Context, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    HorizontalDivider(color = colors.outline)
    Row(
        Modifier.fillMaxWidth().background(colors.background.copy(alpha = .55f))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(strings.getString(R.string.game_tools_steam_name), style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(Modifier.size(6.dp).background(Color(0xff89d7b3), CircleShape))
                Text(strings.getString(R.string.game_tools_steam_connected),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        Button(
            onClick = onClick, shape = TmlShape,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(strings.getString(R.string.game_tools_steam), style = MaterialTheme.typography.titleSmall,
                textAlign = TextAlign.Center)
        }
    }
}
