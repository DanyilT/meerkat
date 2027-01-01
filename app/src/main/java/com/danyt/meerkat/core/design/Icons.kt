package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Line icons drawn on a 24x24 grid with rounded strokes.
 *
 * They are built in code so the app does not need an icon library. Tint them with `Icon(tint = ...)`.
 */
object AppIcons {
    /** Every icon with its name, in display order. Used by the preview below. */
    val all: List<Pair<String, ImageVector>> by lazy {
        listOf(
            ChevronRight, ChevronLeft, ChevronUp, ChevronDown, Check, Close, Search, Clock, Info, Plus,
            Edit, Grid, Bullets,
            Lan, Ports, Terminal, Traffic, Tools, Reports, Settings, Hotspot, Export, Trash, Wifi, Ethernet,
            Pin, Help, Shield, Nearby, Bluetooth, Cell, Nfc, Phone, Speed, Ping, Route, Dns, Power, IdCard,
            Plug, Send, Key, Eye, EyeOff, Copy, Prompt, Bookmark, SizeSmall, SizeWide, SizeLarge,
            Router, Computer, Server, Printer, Screen, Camera, Speaker, Gadget, Linux,
            Sheet, Stop, ServerAdd, ServerSaved, Mail, Chat, Folder, Database, Lock, House,
            Chip, Memory, Battery, Sim, Vibration, Compass,
        ).map { it.name to it }
    }

    val ChevronRight by lazy { icon("ChevronRight", 2.2f) { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) } }
    val ChevronLeft by lazy { icon("ChevronLeft", 2.2f) { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) } }
    val ChevronUp by lazy { icon("ChevronUp", 2.2f) { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) } }
    val ChevronDown by lazy { icon("ChevronDown", 2.2f) { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) } }
    /** The three sizes of a dashboard tile, at the same scale. */
    val SizeSmall by lazy { icon("SizeSmall") { roundRect(8f, 8f, 8f, 8f, 2.5f) } }
    val SizeWide by lazy { icon("SizeWide") { roundRect(3.5f, 8f, 17f, 8f, 2.5f) } }
    val SizeLarge by lazy { icon("SizeLarge") { roundRect(3.5f, 3.5f, 17f, 17f, 4f) } }

    /** Two sheets, one behind the other. */
    val Copy by lazy {
        icon("Copy") {
            roundRect(8.5f, 8.5f, 12f, 12f, 2.5f)
            moveTo(15.5f, 5f); arcTo(1.5f, 1.5f, 0f, false, false, 14f, 3.5f)
            lineTo(5.5f, 3.5f); arcTo(2f, 2f, 0f, false, false, 3.5f, 5.5f); lineTo(3.5f, 14f)
            arcTo(1.5f, 1.5f, 0f, false, false, 5f, 15.5f)
        }
    }
    val Check by lazy { icon("Check", 2.2f) { moveTo(5f, 12.5f); lineTo(9.5f, 17f); lineTo(19f, 7f) } }
    val Close by lazy {
        icon("Close", 2.2f) { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    }
    val Search by lazy { icon("Search", 2f) { circle(10.5f, 10.5f, 6.5f); moveTo(15.5f, 15.5f); lineTo(20f, 20f) } }
    val Clock by lazy {
        icon("Clock") { circle(12f, 12f, 9f); moveTo(12f, 7f); lineTo(12f, 12f); lineTo(15f, 14f) }
    }
    val Info by lazy {
        icon("Info", 2f) {
            circle(12f, 12f, 9f)
            moveTo(12f, 11f); lineTo(12f, 16.5f)
            moveTo(12f, 7.6f); lineTo(12f, 7.7f)
        }
    }
    val Hotspot by lazy {
        icon("Hotspot") {
            circle(12f, 13f, 1.6f)
            moveTo(7.8f, 17.2f); arcTo(6f, 6f, 0f, true, true, 16.2f, 17.2f)
            moveTo(5.3f, 19.7f); arcTo(9.5f, 9.5f, 0f, true, true, 18.7f, 19.7f)
        }
    }
    val Wifi by lazy {
        icon("Wifi") {
            circle(12f, 18.2f, 0.9f)
            moveTo(8.6f, 14.8f); arcTo(4.8f, 4.8f, 0f, false, true, 15.4f, 14.8f)
            moveTo(5.6f, 11.6f); arcTo(9f, 9f, 0f, false, true, 18.4f, 11.6f)
            moveTo(2.8f, 8.4f); arcTo(13f, 13f, 0f, false, true, 21.2f, 8.4f)
        }
    }
    val Ethernet by lazy {
        icon("Ethernet") {
            moveTo(4f, 5f); lineTo(20f, 5f); lineTo(20f, 15f); lineTo(16.5f, 15f); lineTo(16.5f, 19f)
            lineTo(7.5f, 19f); lineTo(7.5f, 15f); lineTo(4f, 15f); close()
            moveTo(8.5f, 8.5f); lineTo(8.5f, 11f)
            moveTo(12f, 8.5f); lineTo(12f, 11f)
            moveTo(15.5f, 8.5f); lineTo(15.5f, 11f)
        }
    }
    /** A pin with a round head, standing straight up: "here", this device. */
    val Pin by lazy {
        icon("Pin") {
            // A solid ball, so it does not read as a magnifying glass: rings close enough to fill it.
            circle(12f, 7f, 0.9f)
            circle(12f, 7f, 1.9f)
            circle(12f, 7f, 2.8f)
            moveTo(12f, 10.5f); lineTo(12f, 21f)
        }
    }
    val Help by lazy {
        icon("Help") {
            circle(12f, 12f, 9f)
            moveTo(9.4f, 9.6f); arcTo(2.7f, 2.7f, 0f, true, true, 12f, 12.9f); lineTo(12f, 13.8f)
            moveTo(12f, 16.6f); lineTo(12f, 16.7f)
        }
    }
    val Shield by lazy {
        icon("Shield") {
            moveTo(12f, 3f); lineTo(19f, 6f); lineTo(19f, 11f); arcTo(9.5f, 9.5f, 0f, false, true, 12f, 21f)
            arcTo(9.5f, 9.5f, 0f, false, true, 5f, 11f); lineTo(5f, 6f); close()
        }
    }

    /** Signals spreading out on both sides of a point: things in range. */
    val Nearby by lazy {
        icon("Nearby") {
            circle(12f, 12f, 1.6f)
            moveTo(8.5f, 8.5f); arcTo(5f, 5f, 0f, false, false, 8.5f, 15.5f)
            moveTo(15.5f, 8.5f); arcTo(5f, 5f, 0f, false, true, 15.5f, 15.5f)
            moveTo(5.6f, 5.6f); arcTo(9f, 9f, 0f, false, false, 5.6f, 18.4f)
            moveTo(18.4f, 5.6f); arcTo(9f, 9f, 0f, false, true, 18.4f, 18.4f)
        }
    }
    val Bluetooth by lazy {
        icon("Bluetooth") {
            moveTo(7f, 7.5f); lineTo(16.5f, 16f); lineTo(12f, 20.5f); lineTo(12f, 3.5f); lineTo(16.5f, 8f)
            lineTo(7f, 16.5f)
        }
    }

    /** A mast with signal on both sides, for mobile network cells. */
    val Cell by lazy {
        icon("Cell") {
            circle(12f, 8.5f, 1.4f)
            moveTo(12f, 10f); lineTo(8f, 21f)
            moveTo(12f, 10f); lineTo(16f, 21f)
            moveTo(9.4f, 17f); lineTo(14.6f, 17f)
            moveTo(8.2f, 5f); arcTo(5f, 5f, 0f, false, false, 8.2f, 12f)
            moveTo(15.8f, 5f); arcTo(5f, 5f, 0f, false, true, 15.8f, 12f)
        }
    }

    /** Four arcs of growing size bulging to the right, like the contactless symbol. */
    val Nfc by lazy {
        icon("Nfc") {
            moveTo(3.7f, 9.5f); arcTo(3.2f, 3.2f, 0f, false, true, 3.7f, 14.5f)
            moveTo(7.7f, 7f); arcTo(6.5f, 6.5f, 0f, false, true, 7.7f, 17f)
            moveTo(11.7f, 4.5f); arcTo(9.8f, 9.8f, 0f, false, true, 11.7f, 19.5f)
            moveTo(15.7f, 2.5f); arcTo(13f, 13f, 0f, false, true, 15.7f, 21.5f)
        }
    }
    val Export by lazy {
        icon("Export") {
            moveTo(12f, 15f); lineTo(12f, 4f)
            moveTo(8f, 8f); lineTo(12f, 4f); lineTo(16f, 8f)
            moveTo(5f, 13f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 13f)
        }
    }

    /** An arrow that leaves its box, for what opens in another app. */
    val Outside by lazy {
        icon("Outside") {
            moveTo(10.5f, 5f); lineTo(5f, 5f); lineTo(5f, 19f); lineTo(19f, 19f); lineTo(19f, 13.5f)
            moveTo(11f, 13f); lineTo(19f, 5f)
            moveTo(14f, 5f); lineTo(19f, 5f); lineTo(19f, 10f)
        }
    }
    val Trash by lazy {
        icon("Trash") {
            moveTo(5f, 7f); lineTo(19f, 7f)
            moveTo(10f, 7f); lineTo(10f, 4.5f); lineTo(14f, 4.5f); lineTo(14f, 7f)
            moveTo(7f, 7f); lineTo(8f, 20f); lineTo(16f, 20f); lineTo(17f, 7f)
        }
    }
    val Plus by lazy { icon("Plus", 2.2f) { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) } }
    val Edit by lazy {
        icon("Edit") {
            moveTo(4f, 20f); lineTo(5f, 16f); lineTo(16f, 5f); lineTo(19f, 8f); lineTo(8f, 19f); close()
            moveTo(13.5f, 7.5f); lineTo(16.5f, 10.5f)
        }
    }
    /** A list: three lines with a dot in front of each. */
    val Bullets by lazy {
        icon("Bullets", 2f) {
            for (y in listOf(6f, 12f, 18f)) {
                moveTo(4.5f, y); lineTo(4.6f, y)
                moveTo(9f, y); lineTo(20f, y)
            }
        }
    }

    /** Tiles: the dashboard. */
    val Grid by lazy {
        icon("Grid") {
            roundRect(4f, 4f, 6.5f, 6.5f, 1.6f)
            roundRect(13.5f, 4f, 6.5f, 6.5f, 1.6f)
            roundRect(4f, 13.5f, 6.5f, 6.5f, 1.6f)
            roundRect(13.5f, 13.5f, 6.5f, 6.5f, 1.6f)
        }
    }
    val Lan by lazy {
        icon("Lan") {
            roundRect(9f, 3f, 6f, 5f, 1.2f)
            roundRect(3f, 16f, 6f, 5f, 1.2f)
            roundRect(15f, 16f, 6f, 5f, 1.2f)
            moveTo(12f, 8f); lineTo(12f, 12f)
            moveTo(6f, 16f); lineTo(6f, 12f); lineTo(18f, 12f); lineTo(18f, 16f)
        }
    }
    val Ports by lazy {
        icon("Ports") {
            roundRect(3f, 6f, 18f, 12f, 2.5f)
            moveTo(7.5f, 10f); lineTo(7.5f, 14f)
            moveTo(12f, 10f); lineTo(12f, 14f)
            moveTo(16.5f, 10f); lineTo(16.5f, 14f)
        }
    }
    val Terminal by lazy {
        icon("Terminal") {
            roundRect(3f, 4f, 18f, 16f, 3f)
            moveTo(7f, 9f); lineTo(10f, 12f); lineTo(7f, 15f)
            moveTo(13f, 15f); lineTo(17f, 15f)
        }
    }
    val Bookmark by lazy {
        icon("Bookmark") {
            moveTo(7f, 4f); lineTo(17f, 4f); lineTo(17f, 20f); lineTo(12f, 15.5f); lineTo(7f, 20f); close()
        }
    }
    /** Ends something that runs. */
    val Stop by lazy { icon("Stop", 2f) { roundRect(6.5f, 6.5f, 11f, 11f, 2.5f) } }

    /** A command line: the sign a line begins with, and the cursor. */
    val Prompt by lazy {
        icon("Prompt", 2f) {
            moveTo(4.5f, 6f)
            lineTo(10.5f, 12f)
            lineTo(4.5f, 18f)
            moveTo(12.5f, 18f)
            lineTo(19.5f, 18f)
        }
    }
    val Traffic by lazy {
        icon("Traffic") {
            moveTo(8f, 20f); lineTo(8f, 5f)
            moveTo(4f, 9f); lineTo(8f, 5f); lineTo(12f, 9f)
            moveTo(16f, 4f); lineTo(16f, 19f)
            moveTo(12f, 15f); lineTo(16f, 19f); lineTo(20f, 15f)
        }
    }
    /** A screen with a sheet that has come up from below. */
    val Sheet by lazy {
        icon("Sheet") {
            roundRect(5f, 3f, 14f, 18f, 3f)
            moveTo(5f, 11.5f); lineTo(19f, 11.5f)
            moveTo(10.5f, 15f); lineTo(13.5f, 15f)
        }
    }
    /** A penguin, seen from the front: its back around its belly, with eyes and a beak. */
    val Linux by lazy {
        icon("Linux") {
            moveTo(12f, 2.5f)
            curveTo(8.6f, 2.5f, 7f, 5f, 7f, 8f)
            curveTo(7f, 11f, 4.5f, 12.8f, 4.5f, 16.6f)
            curveTo(4.5f, 19.8f, 7.8f, 21.5f, 12f, 21.5f)
            curveTo(16.2f, 21.5f, 19.5f, 19.8f, 19.5f, 16.6f)
            curveTo(19.5f, 12.8f, 17f, 11f, 17f, 8f)
            curveTo(17f, 5f, 15.4f, 2.5f, 12f, 2.5f)
            close()
            moveTo(9.9f, 7f); lineTo(9.9f, 7.1f)
            moveTo(14.1f, 7f); lineTo(14.1f, 7.1f)
            moveTo(10.8f, 10f); lineTo(12f, 11.1f); lineTo(13.2f, 10f)
            moveTo(8.9f, 21f); curveTo(7.4f, 18f, 8.6f, 14.6f, 12f, 14.6f)
            curveTo(15.4f, 14.6f, 16.6f, 18f, 15.1f, 21f)
        }
    }
    val Tools by lazy {
        icon("Tools") {
            moveTo(4f, 7f); lineTo(13f, 7f)
            circle(16f, 7f, 2.5f)
            moveTo(19f, 7f); lineTo(20f, 7f)
            moveTo(4f, 17f); lineTo(5f, 17f)
            circle(8f, 17f, 2.5f)
            moveTo(11f, 17f); lineTo(20f, 17f)
        }
    }
    /** A phone, for Device info. */
    val Phone by lazy {
        icon("Phone") {
            roundRect(6.5f, 2.5f, 11f, 19f, 2.5f)
            moveTo(10.5f, 18.5f); lineTo(13.5f, 18.5f)
        }
    }

    /** A box with an antenna. */
    val Router by lazy {
        icon("Router") {
            roundRect(3f, 13f, 18f, 7f, 2f)
            moveTo(7f, 16.5f); lineTo(7f, 16.6f)
            moveTo(11f, 16.5f); lineTo(11f, 16.6f)
            moveTo(17f, 13f); lineTo(17f, 8f)
            moveTo(14f, 6f); arcTo(4.2f, 4.2f, 0f, false, true, 20f, 6f)
        }
    }

    /** An open laptop. */
    val Computer by lazy {
        icon("Computer") {
            moveTo(5f, 15f); lineTo(5f, 6.5f); arcTo(1.5f, 1.5f, 0f, false, true, 6.5f, 5f); lineTo(17.5f, 5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 19f, 6.5f); lineTo(19f, 15f); close()
            moveTo(2.5f, 18.5f); lineTo(21.5f, 18.5f)
        }
    }

    /** A stack of three drives. */
    val Server by lazy {
        icon("Server") {
            roundRect(4f, 3.5f, 16f, 17f, 2f)
            moveTo(4f, 9.2f); lineTo(20f, 9.2f)
            moveTo(4f, 14.8f); lineTo(20f, 14.8f)
            moveTo(7.5f, 6.3f); lineTo(7.5f, 6.4f)
            moveTo(7.5f, 12f); lineTo(7.5f, 12.1f)
            moveTo(7.5f, 17.6f); lineTo(7.5f, 17.7f)
        }
    }

    /** A server that goes into a list, and one that is in there. */
    val ServerAdd by lazy {
        icon("ServerAdd") {
            twoServers()
            moveTo(18f, 13.6f); lineTo(18f, 20.6f)
            moveTo(14.5f, 17.1f); lineTo(21.5f, 17.1f)
        }
    }
    val ServerSaved by lazy {
        icon("ServerSaved") {
            twoServers()
            moveTo(14.4f, 17.4f); lineTo(16.9f, 19.9f); lineTo(21.4f, 14.6f)
        }
    }
    val Printer by lazy {
        icon("Printer") {
            moveTo(7f, 9f); lineTo(7f, 3.5f); lineTo(17f, 3.5f); lineTo(17f, 9f)
            moveTo(7f, 17f); lineTo(5f, 17f); arcTo(2f, 2f, 0f, false, true, 3f, 15f); lineTo(3f, 11f)
            arcTo(2f, 2f, 0f, false, true, 5f, 9f); lineTo(19f, 9f); arcTo(2f, 2f, 0f, false, true, 21f, 11f)
            lineTo(21f, 15f); arcTo(2f, 2f, 0f, false, true, 19f, 17f); lineTo(17f, 17f)
            moveTo(7f, 14f); lineTo(17f, 14f); lineTo(17f, 20.5f); lineTo(7f, 20.5f); close()
        }
    }

    /** A television, or the screen of a computer. */
    val Screen by lazy {
        icon("Screen") {
            roundRect(3f, 5f, 18f, 12f, 2f)
            moveTo(8f, 20.5f); lineTo(16f, 20.5f)
        }
    }
    val Camera by lazy {
        icon("Camera") {
            moveTo(4f, 7f); lineTo(8f, 7f); lineTo(9.5f, 5f); lineTo(14.5f, 5f); lineTo(16f, 7f); lineTo(20f, 7f)
            arcTo(1.5f, 1.5f, 0f, false, true, 21.5f, 8.5f); lineTo(21.5f, 17.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 20f, 19f); lineTo(4f, 19f)
            arcTo(1.5f, 1.5f, 0f, false, true, 2.5f, 17.5f); lineTo(2.5f, 8.5f)
            arcTo(1.5f, 1.5f, 0f, false, true, 4f, 7f); close()
            circle(12f, 13f, 3.4f)
        }
    }
    val Speaker by lazy {
        icon("Speaker") {
            roundRect(6f, 3f, 12f, 18f, 2.5f)
            circle(12f, 14.5f, 3f)
            moveTo(12f, 7.2f); lineTo(12f, 7.3f)
        }
    }

    val Mail by lazy {
        icon("Mail") {
            roundRect(3f, 5.5f, 18f, 13f, 2.5f)
            moveTo(4.2f, 7.6f); lineTo(12f, 13f); lineTo(19.8f, 7.6f)
        }
    }

    /** What somebody says. */
    val Chat by lazy {
        icon("Chat") {
            moveTo(6f, 4.5f); lineTo(18f, 4.5f); arcTo(2.5f, 2.5f, 0f, false, true, 20.5f, 7f); lineTo(20.5f, 14f)
            arcTo(2.5f, 2.5f, 0f, false, true, 18f, 16.5f); lineTo(11.5f, 16.5f); lineTo(7.5f, 20f)
            lineTo(7.5f, 16.5f); lineTo(6f, 16.5f); arcTo(2.5f, 2.5f, 0f, false, true, 3.5f, 14f); lineTo(3.5f, 7f)
            arcTo(2.5f, 2.5f, 0f, false, true, 6f, 4.5f); close()
            moveTo(8f, 10.5f); lineTo(16f, 10.5f)
        }
    }
    val Folder by lazy {
        icon("Folder") {
            moveTo(3.5f, 7.5f); arcTo(2f, 2f, 0f, false, true, 5.5f, 5.5f); lineTo(9.2f, 5.5f); lineTo(11.7f, 8f)
            lineTo(18.5f, 8f); arcTo(2f, 2f, 0f, false, true, 20.5f, 10f); lineTo(20.5f, 16.5f)
            arcTo(2f, 2f, 0f, false, true, 18.5f, 18.5f); lineTo(5.5f, 18.5f)
            arcTo(2f, 2f, 0f, false, true, 3.5f, 16.5f); close()
        }
    }

    /** The cylinder that databases are drawn as. */
    val Database by lazy {
        icon("Database") {
            moveTo(4.5f, 6.5f); arcTo(7.5f, 3f, 0f, false, true, 19.5f, 6.5f)
            arcTo(7.5f, 3f, 0f, false, true, 4.5f, 6.5f)
            lineTo(4.5f, 17.5f); arcTo(7.5f, 3f, 0f, false, false, 19.5f, 17.5f); lineTo(19.5f, 6.5f)
            moveTo(4.5f, 12f); arcTo(7.5f, 3f, 0f, false, false, 19.5f, 12f)
        }
    }
    val Lock by lazy {
        icon("Lock") {
            roundRect(5f, 10.5f, 14f, 10f, 2.5f)
            moveTo(8f, 10.5f); lineTo(8f, 7.5f); arcTo(4f, 4f, 0f, false, true, 16f, 7.5f); lineTo(16f, 10.5f)
            moveTo(12f, 14.6f); lineTo(12f, 16.4f)
        }
    }
    val House by lazy {
        icon("House") {
            moveTo(3.5f, 11.5f); lineTo(12f, 4f); lineTo(20.5f, 11.5f)
            moveTo(6f, 9.6f); lineTo(6f, 20f); lineTo(18f, 20f); lineTo(18f, 9.6f)
            moveTo(10f, 20f); lineTo(10f, 14.5f); lineTo(14f, 14.5f); lineTo(14f, 20f)
        }
    }

    /** What is inside of a device: its processor, the stick with its memory, and so on. */
    val Chip by lazy {
        icon("Chip") {
            roundRect(6.5f, 6.5f, 11f, 11f, 2.2f)
            roundRect(10f, 10f, 4f, 4f, 1f)
            listOf(9.5f, 14.5f).forEach {
                moveTo(it, 6.5f); lineTo(it, 3.5f)
                moveTo(it, 17.5f); lineTo(it, 20.5f)
                moveTo(6.5f, it); lineTo(3.5f, it)
                moveTo(17.5f, it); lineTo(20.5f, it)
            }
        }
    }
    val Memory by lazy {
        icon("Memory") {
            roundRect(3f, 6.5f, 18f, 9.5f, 1.8f)
            listOf(7.5f, 12f, 16.5f).forEach { moveTo(it, 9.6f); lineTo(it, 12.9f) }
            listOf(6f, 10f, 14f, 18f).forEach { moveTo(it, 16f); lineTo(it, 18.5f) }
        }
    }
    val Battery by lazy {
        icon("Battery") {
            roundRect(2.5f, 7f, 16.5f, 10f, 2.6f)
            moveTo(21.8f, 10.6f); lineTo(21.8f, 13.4f)
            listOf(6.4f, 9.6f, 12.8f).forEach { moveTo(it, 10.4f); lineTo(it, 13.6f) }
        }
    }
    val Sim by lazy {
        icon("Sim") {
            moveTo(10.5f, 3f); lineTo(16f, 3f); arcTo(2f, 2f, 0f, false, true, 18f, 5f); lineTo(18f, 19f)
            arcTo(2f, 2f, 0f, false, true, 16f, 21f); lineTo(8f, 21f); arcTo(2f, 2f, 0f, false, true, 6f, 19f)
            lineTo(6f, 7.5f); close()
            roundRect(9.2f, 11.5f, 5.6f, 6f, 1.2f)
        }
    }
    val Vibration by lazy {
        icon("Vibration") {
            roundRect(8.2f, 4f, 7.6f, 16f, 2f)
            moveTo(5.2f, 8f); lineTo(5.2f, 16f)
            moveTo(2.4f, 10.4f); lineTo(2.4f, 13.6f)
            moveTo(18.8f, 8f); lineTo(18.8f, 16f)
            moveTo(21.6f, 10.4f); lineTo(21.6f, 13.6f)
        }
    }
    val Compass by lazy {
        icon("Compass") {
            circle(12f, 12f, 9f)
            moveTo(15.8f, 8.2f); lineTo(13.6f, 13.6f); lineTo(8.2f, 15.8f); lineTo(10.4f, 10.4f); close()
        }
    }

    /** Some device or other. */
    val Gadget by lazy {
        icon("Gadget") {
            roundRect(4.5f, 4.5f, 15f, 15f, 4f)
            circle(12f, 12f, 2.4f)
        }
    }

    /** A gauge, for the speed test. */
    val Speed by lazy {
        icon("Speed") {
            moveTo(4.2f, 17f); arcTo(8.5f, 8.5f, 0f, true, true, 19.8f, 17f)
            moveTo(12f, 14f); lineTo(16f, 9f)
            circle(12f, 14f, 1.2f)
        }
    }

    /** A pulse line, for ping. */
    val Ping by lazy {
        icon("Ping") {
            moveTo(3f, 12f); lineTo(7.5f, 12f); lineTo(9.5f, 6f); lineTo(13.5f, 18f); lineTo(15.5f, 12f)
            lineTo(21f, 12f)
        }
    }

    /** Hops along a path, for traceroute. */
    val Route by lazy {
        icon("Route") {
            circle(6f, 18f, 2f)
            circle(18f, 6f, 2f)
            moveTo(8f, 18f); lineTo(15f, 18f); arcTo(3f, 3f, 0f, false, false, 15f, 12f)
            lineTo(9f, 12f); arcTo(3f, 3f, 0f, false, true, 9f, 6f); lineTo(16f, 6f)
        }
    }

    /** A globe, for DNS lookup. */
    val Dns by lazy {
        icon("Dns") {
            circle(12f, 12f, 9f)
            moveTo(3f, 12f); lineTo(21f, 12f)
            moveTo(12f, 3f); arcTo(14f, 14f, 0f, false, true, 12f, 21f)
            moveTo(12f, 3f); arcTo(14f, 14f, 0f, false, false, 12f, 21f)
        }
    }

    /** An ID card, for Whois. */
    val IdCard by lazy {
        icon("IdCard") {
            roundRect(3f, 5f, 18f, 14f, 2.5f)
            circle(8.5f, 11f, 2f)
            moveTo(5.5f, 16f); arcTo(3.2f, 3.2f, 0f, false, true, 11.5f, 16f)
            moveTo(14f, 10f); lineTo(18f, 10f)
            moveTo(14f, 13.5f); lineTo(17f, 13.5f)
        }
    }

    /** A plug with its cable, for netcat: a bare connection to anything. */
    val Plug by lazy {
        icon("Plug") {
            moveTo(9f, 3f); lineTo(9f, 8f)
            moveTo(15f, 3f); lineTo(15f, 8f)
            moveTo(6f, 8f); lineTo(18f, 8f); lineTo(18f, 11f)
            arcTo(6f, 6f, 0f, false, true, 6f, 11f); close()
            moveTo(12f, 17f); lineTo(12f, 21f)
        }
    }

    val Key by lazy {
        icon("Key") {
            circle(7.5f, 16.5f, 4f)
            moveTo(10.4f, 13.6f); lineTo(20f, 4f)
            moveTo(15.5f, 8.5f); lineTo(18.5f, 11.5f)
            moveTo(18f, 6f); lineTo(20f, 8f)
        }
    }

    /** For showing what is hidden, such as a password, and [EyeOff] for hiding it again. */
    val Eye by lazy { icon("Eye") { eye() } }
    val EyeOff by lazy { icon("EyeOff") { eye(); moveTo(4f, 20f); lineTo(20f, 4f) } }

    private fun PathBuilder.eye() {
        moveTo(2.5f, 12f)
        quadTo(6.5f, 5.5f, 12f, 5.5f)
        quadTo(17.5f, 5.5f, 21.5f, 12f)
        quadTo(17.5f, 18.5f, 12f, 18.5f)
        quadTo(6.5f, 18.5f, 2.5f, 12f)
        close()
        circle(12f, 12f, 3f)
    }

    /** An arrow pointing up, for sending what was typed. */
    val Send by lazy {
        icon("Send", 2.2f) {
            moveTo(12f, 20f); lineTo(12f, 5f)
            moveTo(5.5f, 11.5f); lineTo(12f, 5f); lineTo(18.5f, 11.5f)
        }
    }

    /** A power symbol, for Wake-on-LAN. */
    val Power by lazy {
        icon("Power", 2f) {
            moveTo(12f, 3f); lineTo(12f, 11f)
            moveTo(7.2f, 6.2f); arcTo(7.5f, 7.5f, 0f, true, false, 16.8f, 6.2f)
        }
    }

    val Reports by lazy {
        icon("Reports") {
            moveTo(7f, 3f); lineTo(14f, 3f); lineTo(19f, 8f); lineTo(19f, 21f); lineTo(7f, 21f); close()
            moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
            moveTo(10f, 13f); lineTo(16f, 13f)
            moveTo(10f, 17f); lineTo(16f, 17f)
        }
    }
    val Settings by lazy {
        icon("Settings") {
            moveTo(12f, 3f); lineTo(19.8f, 7.5f); lineTo(19.8f, 16.5f); lineTo(12f, 21f); lineTo(4.2f, 16.5f)
            lineTo(4.2f, 7.5f); close()
            circle(12f, 12f, 3f)
        }
    }
}

private fun icon(name: String, strokeWidth: Float = 1.8f, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        )
        .build()

/** Two of them, one above the other, with room for a sign in the lower right corner. */
private fun PathBuilder.twoServers() {
    roundRect(3.5f, 3.8f, 17f, 6.4f, 2f)
    moveTo(11.6f, 20.2f)
    lineTo(5.5f, 20.2f)
    arcTo(2f, 2f, 0f, false, true, 3.5f, 18.2f)
    lineTo(3.5f, 15.8f)
    arcTo(2f, 2f, 0f, false, true, 5.5f, 13.8f)
    lineTo(12.6f, 13.8f)
    moveTo(7.2f, 7f); lineTo(7.2f, 7.1f)
    moveTo(7.2f, 17f); lineTo(7.2f, 17.1f)
}

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcToRelative(r, r, 0f, true, true, 2 * r, 0f)
    arcToRelative(r, r, 0f, true, true, -2 * r, 0f)
    close()
}

private fun PathBuilder.roundRect(x: Float, y: Float, w: Float, h: Float, r: Float) {
    moveTo(x + r, y)
    horizontalLineToRelative(w - 2 * r)
    arcToRelative(r, r, 0f, false, true, r, r)
    verticalLineToRelative(h - 2 * r)
    arcToRelative(r, r, 0f, false, true, -r, r)
    horizontalLineToRelative(-(w - 2 * r))
    arcToRelative(r, r, 0f, false, true, -r, -r)
    verticalLineToRelative(-(h - 2 * r))
    arcToRelative(r, r, 0f, false, true, r, -r)
    close()
}

@Preview(name = "Icons, light", widthDp = 400)
@Composable
private fun AppIconsPreview() {
    AppTheme { IconGrid() }
}

@Preview(name = "Icons, dark", widthDp = 400)
@Composable
private fun AppIconsDarkPreview() {
    AppTheme(darkTheme = true) { IconGrid() }
}

/** Every icon on a tile with its name underneath, four to a row. */
@Composable
private fun IconGrid() {
    val colors = AppTheme.colors
    Column(Modifier.background(colors.background).padding(12.dp)) {
        AppIcons.all.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (name, icon) ->
                    Column(
                        modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .background(colors.card, RoundedCornerShape(Corners.Menu))
                                .border(1.dp, colors.outline, RoundedCornerShape(Corners.Menu)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(icon, contentDescription = name, tint = colors.label, modifier = Modifier.size(30.dp))
                        }
                        Text(
                            text = name,
                            style = AppTheme.typography.caption,
                            color = colors.secondaryLabel,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                repeat(4 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}
