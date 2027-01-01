package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Quelques icônes au trait (24 × 24) absentes du jeu d'icônes de base, pour
 * éviter la dépendance « material-icons-extended » (plusieurs Mo).
 */
object CarboIcons {
    private fun stroke(name: String, vararg paths: String, filled: Boolean = false): ImageVector {
        val b = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (d in paths) {
            b.addPath(
                pathData = addPathNodes(d),
                fill = if (filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    private const val STAR = "M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z"

    val StarOutline: ImageVector by lazy { stroke("StarOutline", STAR) }
    val Locate: ImageVector by lazy {
        stroke("Locate", "M12 5a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M12 2v3M12 19v3M2 12h3M19 12h3", "M12 10.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z")
    }
    val Swap: ImageVector by lazy { stroke("Swap", "M7 4v16M7 4L3 8M7 4l4 4M17 20V4M17 20l-4-4M17 20l4-4") }
    val Walk: ImageVector by lazy {
        stroke("Walk", "M13 2.5a1.5 1.5 0 1 0 0 3a1.5 1.5 0 1 0 0-3z", "M10 21l2-6 3 3v3M8 12l3-4 4 3 3 1")
    }
    val Tune: ImageVector by lazy {
        stroke("Tune", "M4 7h10M18 7h2M4 17h4M12 17h8", "M16 5a2 2 0 1 0 0 4a2 2 0 1 0 0-4z", "M10 15a2 2 0 1 0 0 4a2 2 0 1 0 0-4z")
    }
    private const val BELL = "M6 17V11a6 6 0 0 1 12 0v6l1.5 1.5h-15z"
    val Bell: ImageVector by lazy { stroke("Bell", BELL, "M10.5 21.5h3") }
    val BellOn: ImageVector by lazy { stroke("BellOn", BELL, "M10.5 21.5h3", filled = true) }
    val Leaf: ImageVector by lazy { stroke("Leaf", "M5 19c8 0 14-6 14-14-8 0-14 6-14 14z", "M5 19l7-7") }
    val Trophy: ImageVector by lazy {
        stroke("Trophy", "M8 4h8v5a4 4 0 0 1-8 0z", "M8 6H5a3 3 0 0 0 3 4M16 6h3a3 3 0 0 1-3 4", "M12 13v4M8 20h8")
    }
    val Timer: ImageVector by lazy { stroke("Timer", "M12 7a7 7 0 1 0 0 14a7 7 0 1 0 0-14z", "M12 11v3l2 1", "M10 3h4") }
    val Clock: ImageVector by lazy { stroke("Clock", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M12 7v5l3 2") }
    val Share: ImageVector by lazy {
        stroke("Share", "M18 3a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M6 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M18 15a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M8.6 13.5l6.8 4M15.4 6.5l-6.8 4")
    }
    val Clear: ImageVector by lazy { stroke("Clear", "M6 6l12 12M18 6L6 18") }
    val Edit: ImageVector by lazy { stroke("Edit", "M4 20l4-1 11-11-3-3L5 16l-1 4z") }
    val Flag: ImageVector by lazy { stroke("Flag", "M6 21V4M6 5h11l-2.5 4L17 13H6") }
    val Exit: ImageVector by lazy { stroke("Exit", "M13 4H5v16h8", "M10 12h11M17 8l4 4-4 4") }
    val Bus: ImageVector by lazy { stroke("Bus", "M5 6a2 2 0 0 1 2-2h10a2 2 0 0 1 2 2v11H5z", "M5 12h14M8 17v3M16 17v3") }
    val Train: ImageVector by lazy { stroke("Train", "M7 3h10a2 2 0 0 1 2 2v10a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3V5a2 2 0 0 1 2-2z", "M5 11h14M8.5 14.5h.01M15.5 14.5h.01M9 18l-2 3M15 18l2 3") }
    val Bike: ImageVector by lazy {
        stroke("Bike", "M6 13a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M18 13a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M6 17l4-8h6l2 8M10 9l3 8h-7M16 9l-1-4h3M8 6h3")
    }
    val Rain: ImageVector by lazy { stroke("Rain", "M7 15a4 4 0 0 1-.5-8 5.5 5.5 0 0 1 10.6-.6A4.3 4.3 0 0 1 17 15z", "M8 18l-1 3M12.5 18l-1 3M17 18l-1 3") }
    val Globe: ImageVector by lazy { stroke("Globe", "M12 3a9 9 0 1 0 0 18a9 9 0 1 0 0-18z", "M3 12h18", "M12 3c5 5 5 13 0 18c-5-5-5-13 0-18z") }
    val Map: ImageVector by lazy { stroke("Map", "M3 6l6-2 6 2 6-2v14l-6 2-6-2-6 2z", "M9 4v14M15 6v14") }
    val Code: ImageVector by lazy { stroke("Code", "M8 7l-5 5 5 5M16 7l5 5-5 5") }
}
