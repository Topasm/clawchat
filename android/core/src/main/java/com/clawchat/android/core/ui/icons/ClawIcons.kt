package com.clawchat.android.core.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The app's icons: thin round-ended lines on a 24-unit grid, so they sit quietly
 * beside text. Material's filled icons look heavy next to them.
 */
object ClawIcons {

    val Terminal: ImageVector by lazy { strokes("Terminal", "M5 17l5-5-5-5", "M13 18h6") }

    val Computer: ImageVector by lazy {
        strokes(
            "Computer",
            "M6 5h12a1.5 1.5 0 0 1 1.5 1.5V15h-15V6.5a1.5 1.5 0 0 1 1.5-1.5z",
            "M2.5 19h19",
        )
    }

    val Search: ImageVector by lazy { strokes("Search", "M18 11a7 7 0 1 1-14 0a7 7 0 1 1 14 0z", "M20.5 20.5l-4.5-4.5") }
    val Close: ImageVector by lazy { strokes("Close", "M5 5l14 14", "M19 5L5 19") }
    val Check: ImageVector by lazy { strokes("Check", "M4.5 12.5l5 5L19.5 7") }
    val Refresh: ImageVector by lazy { strokes("Refresh", "M20 12a8 8 0 1 1-2.5-5.8L20 8.5", "M20 3.5v5h-5") }
    val Delete: ImageVector by lazy {
        strokes("Delete", "M4 7h16", "M9 7V4.5h6V7", "M6 7l1 12a1.5 1.5 0 0 0 1.5 1.5h7A1.5 1.5 0 0 0 17 19l1-12")
    }
    val Calendar: ImageVector by lazy {
        strokes("Calendar", "M6 5h12a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z", "M16 3v4M8 3v4M4 10.5h16")
    }
    val Add: ImageVector by lazy { strokes("Add", "M12 5v14", "M5 12h14") }
    val Back: ImageVector by lazy { strokes("Back", "M19 12H5", "M11 6l-6 6 6 6") }
    val More: ImageVector by lazy { strokes("More", "M12 5.5h.01", "M12 12h.01", "M12 18.5h.01", width = 2.5f) }
    val Send: ImageVector by lazy { strokes("Send", "M12 19V5", "M6 11l6-6 6 6") }
    val Play: ImageVector by lazy { strokes("Play", "M8 5.5v13l10.5-6.5z") }
    val Bell: ImageVector by lazy {
        strokes("Bell", "M6 16.5V11a6 6 0 0 1 12 0v5.5l1.5 1.5h-15z", "M10 21h4")
    }
    val ChevronLeft: ImageVector by lazy { strokes("ChevronLeft", "M14.5 6l-6 6 6 6") }
    val ChevronRight: ImageVector by lazy { strokes("ChevronRight", "M9.5 6l6 6-6 6") }
    val ChevronDown: ImageVector by lazy { strokes("ChevronDown", "M6 9.5l6 6 6-6") }
    val ChevronUp: ImageVector by lazy { strokes("ChevronUp", "M6 14.5l6-6 6 6") }

    /** Thin round-ended lines on the 24-unit grid, like the menu's icons. */
    private fun strokes(name: String, vararg paths: String, width: Float = 1.75f): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            paths.forEach { path ->
                addPath(
                    pathData = addPathNodes(path),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Folder: ImageVector by lazy {
        strokes(
            "Folder",
            "M4 19.5a1.5 1.5 0 0 1-1.5-1.5V6A1.5 1.5 0 0 1 4 4.5h5l2.5 3H20A1.5 1.5 0 0 1 21.5 9v9a1.5 1.5 0 0 1-1.5 1.5z",
        )
    }

    val Chat: ImageVector by lazy {
        ImageVector.Builder(
            name = "Chat",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(20f, 2f)
                horizontalLineTo(4f)
                curveTo(2.9f, 2f, 2.01f, 2.9f, 2.01f, 4f)
                lineTo(2f, 22f)
                lineTo(6f, 18f)
                horizontalLineTo(20f)
                curveTo(21.1f, 18f, 22f, 17.1f, 22f, 16f)
                verticalLineTo(4f)
                curveTo(22f, 2.9f, 21.1f, 2f, 20f, 2f)
                close()
            }
        }.build()
    }

    val Cloud: ImageVector by lazy {
        strokes(
            "Cloud",
            "M7 18.5a4.5 4.5 0 0 1-.5-8.97A6 6 0 0 1 18 10.5a4 4 0 0 1-.5 8z",
        )
    }

    val Logout: ImageVector by lazy {
        strokes(
            "Logout",
            "M10 4H5.5A1.5 1.5 0 0 0 4 5.5v13A1.5 1.5 0 0 0 5.5 20H10",
            "M15.5 8l4 4-4 4",
            "M19.5 12H9.5",
        )
    }

    val PhoneAndroid: ImageVector by lazy {
        strokes(
            "PhoneAndroid",
            "M8 2.5h8A1.5 1.5 0 0 1 17.5 4v16a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 20V4A1.5 1.5 0 0 1 8 2.5z",
            "M11 18.5h2",
        )
    }

    val Stop: ImageVector by lazy {
        ImageVector.Builder(
            name = "Stop",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(18f)
                horizontalLineTo(6f)
                close()
            }
        }.build()
    }

    val Inbox: ImageVector by lazy {
        strokes(
            "Inbox",
            "M21 12h-5.5l-2 3h-3l-2-3H3",
            "M5.5 5.5L3 12v5.5A1.5 1.5 0 0 0 4.5 19h15a1.5 1.5 0 0 0 1.5-1.5V12l-2.5-6.5z",
        )
    }

    val Checklist: ImageVector by lazy {
        strokes(
            "Checklist",
            "M8.5 6h12",
            "M8.5 12h12",
            "M8.5 18h12",
            "M3.5 6h.01",
            "M3.5 12h.01",
            "M3.5 18h.01",
        )
    }

    val Schedule: ImageVector by lazy {
        strokes(
            "Schedule",
            "M20.5 12a8.5 8.5 0 1 1-17 0a8.5 8.5 0 1 1 17 0z",
            "M12 7v5l3 2",
        )
    }

}
