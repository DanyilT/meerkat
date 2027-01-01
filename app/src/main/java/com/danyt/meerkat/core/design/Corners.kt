package com.danyt.meerkat.core.design

import androidx.compose.ui.unit.dp

/**
 * How round the corners of things are: the larger a surface, the rounder. What is not here, such as buttons, chips, and
 * the search bar, is round at its ends as a whole (CircleShape).
 */
object Corners {
    /** What lies over a whole screen: sheets, the side panel, and dialogs. */
    val Window = 28.dp

    /** The tiles of the dashboard. */
    val Tile = 26.dp
    val SmallTile = 20.dp

    /** Cards: sections, tables, and what floats over a screen like one. */
    val Card = 22.dp

    /** Smaller surfaces of their own: menus, hints, and notes. */
    val Menu = 18.dp

    /** Text fields, and pictures on a card. */
    val Field = 16.dp

    /** What stands on a card, such as a figure. */
    val Figure = 14.dp

    /** What lights up under a finger, around a few words. */
    val Touch = 10.dp

    /** The smallest: tags. */
    val Tag = 8.dp
}
