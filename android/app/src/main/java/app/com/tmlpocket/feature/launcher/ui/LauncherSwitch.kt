package app.com.tmlpocket.feature.launcher.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun LauncherSwitch(checked: Boolean, onCheckedChange: ((Boolean)->Unit)?, enabled: Boolean = true) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < .45f
    val skin = LocalLauncherSkin.current
    val liquid = skin == "liquid"
    val aero = skin == "aero"
    val abyss = skin == "abyss"
    val track = when {
        aero -> if (checked) Color(0xFF28B33C) else if (dark) Color(0xFF0B2546) else Color(0xFFC4DDF5)
        abyss -> if (checked) Color(0xFF7078EA) else if (dark) Color(0xFF0D1030) else Color(0xFFCAD0F5)
        liquid -> if (checked) scheme.primary else Color(0xff787880).copy(alpha = if (dark) .36f else .28f)
        checked && skin == "tml" && !dark -> scheme.primary
        checked -> Color(0xff779cda)
        else -> scheme.outline
    }
    val edge = when {
        aero -> if (checked) Color(0xFF88FF9C).copy(alpha = 0.80f)
            else if (dark) Color(0xFF52C4FF).copy(alpha = 0.60f)
            else Color(0xFF2870C4).copy(alpha = 0.72f)
        abyss -> if (checked) Color(0xFFC2C8FF).copy(alpha = 0.80f)
            else if (dark) Color(0xFF7882DC).copy(alpha = 0.56f)
            else Color(0xFF636BC8).copy(alpha = 0.68f)
        else -> Color.Transparent
    }
    val thumb by animateDpAsState(if (checked && liquid) 23.dp else if (checked) 27.dp else 3.dp,
        if (LocalLauncherMotion.current) tween(180, easing = FastOutSlowInEasing) else snap(),label = "switch thumb")
    val touch = if (onCheckedChange == null) Modifier else Modifier.toggleable(checked,enabled = enabled,role = Role.Switch,onValueChange = onCheckedChange)
    Box(Modifier.size(if (liquid) 56.dp else 48.dp, 48.dp).then(touch),contentAlignment = Alignment.CenterStart) {
        Spacer(Modifier.size(if (liquid) 56.dp else 48.dp, if (liquid) 28.dp else 26.dp).background(track.copy(alpha = track.alpha * if (enabled) 1f else .5f),CircleShape)
            .then(if (aero || abyss) Modifier.border(1.dp, edge, CircleShape) else Modifier))
        Spacer(Modifier.offset(x = thumb).size(if (liquid) 30.dp else 18.dp, if (liquid) 22.dp else 18.dp).background(if (liquid || aero || abyss) Color.White else Color(0xffedf4ff),CircleShape))
    }
}
