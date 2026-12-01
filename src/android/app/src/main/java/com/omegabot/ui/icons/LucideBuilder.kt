package com.omegabot.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Stroke weight of every in-app icon (Lucide draws at 2.0; 1.75 reads finer at 24dp). */
const val LX_STROKE = 1.75f

internal fun lucide(name: String, paths: Array<String>, duo: Boolean = false): ImageVector {
    val b = ImageVector.Builder(
        name = if (duo) "lx-$name-duo" else "lx-$name",
        defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    )
    for (d in paths) {
        b.addPath(
            pathData = addPathNodes(d),
            fill = if (duo) SolidColor(Color.Black.copy(alpha = 0.22f)) else null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = LX_STROKE,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }
    return b.build()
}

/**
 * Duotone variants for selected states (tab bars, chips): the same outline
 * with a soft 22 % fill in the tint colour.
 */
object LxDuo {
    val House: ImageVector by lazy { lucide("house", LucideData.L_house, duo = true) }
    val MessageCircle: ImageVector by lazy { lucide("message-circle", LucideData.L_message_circle, duo = true) }
    val Bot: ImageVector by lazy { lucide("bot", LucideData.L_bot, duo = true) }
    val User: ImageVector by lazy { lucide("user-round", LucideData.L_user_round, duo = true) }
    val Activity: ImageVector by lazy { lucide("activity", LucideData.L_activity, duo = true) }
    val Settings: ImageVector by lazy { lucide("settings", LucideData.L_settings, duo = true) }
    val Bell: ImageVector by lazy { lucide("bell", LucideData.L_bell, duo = true) }
    val Star: ImageVector by lazy { lucide("star", LucideData.L_star, duo = true) }
    val ListTodo: ImageVector by lazy { lucide("list-todo", LucideData.L_list_todo, duo = true) }
    val Monitor: ImageVector by lazy { lucide("monitor-smartphone", LucideData.L_monitor_smartphone, duo = true) }
}
