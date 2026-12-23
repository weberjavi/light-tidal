package com.sublunar.amp.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/*
 * Lobuz's own glyphs, from Material Symbols (Outlined), kept apart from
 * Amp's (SymbolGlyphs.kt). Each path is the one in the SVG Google serves for
 * it, unchanged.
 */

/** Material Symbols' `person_add` at weight 300, as HowToRegSymbol is enlarged: an artist not followed, to follow. */
val PersonAddSymbol: ImageVector by lazy { symbol960("PersonAddSymbol", PERSON_ADD_PATH, inset = 70f) }

/** Material Symbols' `favorite`, filled, at weight 300: a liked song's mark at the start of its second line, as Qobuz's app marks one. */
val HeartFilledSymbol: ImageVector by lazy { symbol960("HeartFilledSymbol", HEART_FILLED_PATH) }

/** Material Symbols' `label` at weight 300, enlarged as the star is: Labels on the library home. */
val LabelSymbol: ImageVector by lazy { symbol960("LabelSymbol", LABEL_PATH, inset = 70f) }

private fun symbol960(name: String, path: String, inset: Float = 0f): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 960f - 2 * inset,
        viewportHeight = 960f - 2 * inset,
    ).apply {
        addGroup(translationX = -inset, translationY = 960f - inset)
        addPath(pathData = PathParser().parsePathString(path).toNodes(), fill = SolidColor(Color.White))
        clearGroup()
    }.build()

private const val PERSON_ADD_PATH = "M725-410v-120H605v-60h120v-120h60v120h120v60H785v120h-60ZM261.04-533.35Q220-574.38 220-632.31q0-57.92 41.04-98.96 41.04-41.04 98.96-41.04 57.92 0 98.96 41.04Q500-690.23 500-632.31q0 57.93-41.04 98.96-41.04 41.04-98.96 41.04-57.92 0-98.96-41.04ZM60-187.69v-88.93q0-29.38 15.96-54.42 15.96-25.04 42.66-38.5 59.3-29.07 119.65-43.61 60.35-14.54 121.73-14.54t121.73 14.54q60.35 14.54 119.65 43.61 26.7 13.46 42.66 38.5Q660-306 660-276.62v88.93H60Zm60-60h480v-28.93q0-12.15-7.04-22.5-7.04-10.34-19.11-16.88-51.7-25.46-105.42-38.58Q414.7-367.69 360-367.69q-54.7 0-108.43 13.11-53.72 13.12-105.42 38.58-12.07 6.54-19.11 16.88-7.04 10.35-7.04 22.5v28.93Zm296.5-328.12q23.5-23.5 23.5-56.5t-23.5-56.5q-23.5-23.5-56.5-23.5t-56.5 23.5q-23.5 23.5-23.5 56.5t23.5 56.5q23.5 23.5 56.5 23.5t56.5-23.5Zm-56.5-56.5Zm0 384.62Z"

private const val HEART_FILLED_PATH =
    "m480-146.93-44.15-39.69q-99.46-90.23-164.5-155.07-65.04-64.85-103.08-115.43-38.04-50.57-53.15-92.27Q100-591.08 100-634" +
        "q0-85.15 57.42-142.58Q214.85-834 300-834q52.38 0 99 24.5t81 70.27q34.38-45.77 81-70.27 46.62-24.5 99-24.5" +
        " 85.15 0 142.58 57.42Q860-719.15 860-634q0 42.92-15.12 84.61-15.11 41.7-53.15 92.27-38.04 50.58-102.89 115.43" +
        "Q624-276.85 524.15-186.62L480-146.93Z"

private const val LABEL_PATH = "M172.31-180q-29.83 0-51.07-21.24Q100-222.48 100-252.31v-455.38q0-29.83 21.24-51.07Q142.48-780 172.31-780h424.23q17.17 0 32.54 7.58 15.36 7.58 25.3 20.96L860-480 654.38-208.54q-9.94 13.38-25.3 20.96-15.37 7.58-32.54 7.58H172.31Zm0-60h424.23q3.08 0 5.58-1.15 2.5-1.16 4.42-3.47L785-480 606.54-715.38q-1.92-2.31-4.42-3.47-2.5-1.15-5.58-1.15H172.31q-5.39 0-8.85 3.46t-3.46 8.85v455.38q0 5.39 3.46 8.85t8.85 3.46Zm212.31-240Z"
