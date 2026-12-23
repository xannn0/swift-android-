package dev.swift.android.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Icons that material-icons-core does not ship, built from standard 24x24 Material path data. */
object SwiftIcons {
    private fun icon(name: String, path: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = PathParser().parsePathString(path).toNodes(),
            fill = SolidColor(Color.Black),
        ).build()

    val Download by lazy { icon("Download", "M5,20h14v-2H5V20z M19,9h-4V3H9v6H5l7,7L19,9z") }
    val Display by lazy {
        icon("Display", "M21,3H3C1.9,3 1,3.9 1,5v12c0,1.1 0.9,2 2,2h5v2h8v-2h5c1.1,0 2,-0.9 2,-2V5C23,3.9 22.1,3 21,3z M21,17H3V5h18V17z")
    }
    val Mouse by lazy {
        icon("Mouse", "M13,1.07V9h7c0,-4.08 -3.05,-7.44 -7,-7.93z M4,15c0,4.42 3.58,8 8,8s8,-3.58 8,-8v-4H4V15z M11,1.07C7.05,1.56 4,4.92 4,9h7V1.07z")
    }
    val Gamepad by lazy {
        icon(
            "Gamepad",
            "M21,6H3c-1.1,0 -2,0.9 -2,2v8c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V8C23,6.9 22.1,6 21,6z " +
                "M11,13H9v2H7v-2H5v-2h2V9h2v2h2V13z M15.5,15c-0.83,0 -1.5,-0.67 -1.5,-1.5s0.67,-1.5 1.5,-1.5s1.5,0.67 1.5,1.5S16.33,15 15.5,15z " +
                "M18.5,12c-0.83,0 -1.5,-0.67 -1.5,-1.5S17.67,9 18.5,9S20,9.67 20,10.5S19.33,12 18.5,12z",
        )
    }
}
