package com.danyt.meerkat.core.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The shape of a [Tile], shared with things laid over one, such as a covering [HoldMenu]. */
internal val TileShape = RoundedCornerShape(Corners.Tile)
private val SmallTileShape = RoundedCornerShape(Corners.SmallTile)
private val CompactTileWidth = 160.dp

/**
 * How much of the dashboard grid a [Tile] takes, in grid units: the grid is twice as many units wide as it has
 * large tiles.
 */
enum class TileSize(val columns: Int, val rows: Int) {
    /** 2x2: icon, title, and subtitle. */
    Large(2, 2),

    /** 2x1: icon and title in a row. */
    Wide(2, 1),

    /** 1x1: the icon alone. */
    Small(1, 1),
}

/**
 * A dashboard tile. A [TileSize.Large] tile has the icon at the top and the title and optional subtitle at the
 * bottom; a [TileSize.Wide] one has the icon and title in a row; a [TileSize.Small] one shows the icon alone and
 * gives its title to accessibility services.
 *
 * Large and small tiles are square: give one a width (for example a weight in a row) and it sizes its height to
 * match. A wide tile takes the size it is given.
 *
 * @param onClick makes the tile tappable when not null.
 * @param badge optional small label in the top right corner, for example "Soon". A small tile shows a dot.
 * @param badgeEmphasized fills the badge with the accent color, for something that wants attention, like "New".
 * @param action optional slot in the top right corner, shown instead of [badge], for example a remove button.
 * @param onLongClick called on a long press, when [onClick] is set too.
 * @param onClickLabel what a tap does and [onLongClickLabel] what a long press does, for accessibility services.
 * @param actions what else accessibility services offer for the tile.
 * @param selected outlines the tile in the accent color, for the tile being changed in edit mode.
 * @param cornerIcon optional small icon in the bottom right corner, such as the tool a tab tile belongs to.
 */
@Composable
fun Tile(
    title: String,
    icon: ImageVector,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badge: String? = null,
    badgeEmphasized: Boolean = false,
    action: (@Composable () -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    actions: List<CustomAccessibilityAction> = emptyList(),
    size: TileSize = TileSize.Large,
    selected: Boolean = false,
    cornerIcon: ImageVector? = null,
) {
    val colors = AppTheme.colors
    val click = when {
        onClick == null -> Modifier
        onLongClick != null -> Modifier.combinedClickable(
            role = Role.Button,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick,
        )
        else -> Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
    }
    val shape = if (size == TileSize.Small) SmallTileShape else TileShape
    Box(modifier.then(if (size == TileSize.Wide) Modifier else Modifier.aspectRatio(1f))) {
        BoxWithConstraints(
            modifier = Modifier
                .matchParentSize()
                .clip(shape)
                .background(colors.card)
                .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.outline, shape)
                // A small tile shows no text, so its name is given to accessibility services instead.
                .then(if (size == TileSize.Small) Modifier.semantics { contentDescription = title } else Modifier)
                .then(if (actions.isEmpty()) Modifier else Modifier.semantics { customActions = actions })
                .then(click),
        ) {
            val boxWidth = maxWidth
            val boxHeight = maxHeight
            when (size) {
                TileSize.Large -> LargeTileContent(title, icon, subtitle, boxWidth < CompactTileWidth, cornerIcon)
                TileSize.Wide -> Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TileIcon(icon, (boxHeight * 0.5f).coerceIn(28.dp, 40.dp), cornerIcon)
                    Text(
                        text = title,
                        style = AppTheme.typography.subhead,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.label,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(start = 10.dp, end = 4.dp),
                    )
                    if (action == null && badge != null) Badge(badge, emphasized = badgeEmphasized)
                }
                TileSize.Small -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TileIcon(icon, (boxWidth * 0.5f).coerceIn(28.dp, 44.dp), cornerIcon)
                }
            }
            val inset = if (size == TileSize.Large) 12.dp else 6.dp
            if (action != null && size != TileSize.Small) {
                Box(Modifier.align(Alignment.TopEnd).padding(top = inset, end = inset)) { action() }
            } else if (action == null && badge != null) {
                when (size) {
                    TileSize.Large -> Badge(
                        text = badge,
                        modifier = Modifier.align(Alignment.TopEnd).padding(top = 16.dp, end = 16.dp),
                        emphasized = badgeEmphasized,
                    )
                    // A wide tile shows its badge after the title.
                    TileSize.Wide -> Unit
                    // No room for a word on a small tile: a dot, accent-filled for "New", outlined for "Soon".
                    TileSize.Small -> Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .size(9.dp)
                            .background(if (badgeEmphasized) colors.accent else colors.card, CircleShape)
                            .border(1.dp, if (badgeEmphasized) colors.accent else colors.secondaryLabel, CircleShape),
                    )
                }
            }
        }
        // A small tile has no room inside for its action: it sits on the tile's corner instead.
        if (action != null && size == TileSize.Small) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = 12.dp, y = (-12).dp)) { action() }
        }
    }
}

/** The round accent icon of a tile, with an optional small [corner] icon on it, such as the tool it belongs to. */
@Composable
private fun TileIcon(icon: ImageVector, size: Dp, corner: ImageVector? = null) {
    val colors = AppTheme.colors
    Box(Modifier.size(size)) {
        Box(Modifier.matchParentSize().background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(size * 0.58f),
            )
        }
        if (corner != null) {
            val badge = (size * 0.48f).coerceIn(16.dp, 22.dp)
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = badge / 3, y = badge / 3)
                    .size(badge)
                    .background(colors.card, CircleShape)
                    .border(1.dp, colors.outline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = corner,
                    contentDescription = null,
                    tint = colors.secondaryLabel,
                    modifier = Modifier.size(badge * 0.6f),
                )
            }
        }
    }
}

/** A large tile's content: icon at the top, title and subtitle at the bottom. Smaller on narrow screens. */
@Composable
private fun LargeTileContent(
    title: String,
    icon: ImageVector,
    subtitle: String?,
    compact: Boolean,
    corner: ImageVector?,
) {
    val colors = AppTheme.colors
    Box(Modifier.fillMaxSize().padding(if (compact) 12.dp else 16.dp)) {
        TileIcon(icon, if (compact) 36.dp else 46.dp, corner)
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(
                text = title,
                style = if (compact) AppTheme.typography.subhead else AppTheme.typography.headline,
                fontWeight = FontWeight.SemiBold,
                color = colors.label,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = if (compact) AppTheme.typography.caption else AppTheme.typography.subhead,
                    color = colors.secondaryLabel,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Preview(widthDp = 380)
@Composable
private fun TilePreview() {
    AppTheme {
        Row(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Tile("LAN Scanner", AppIcons.Lan, onClick = {}, modifier = Modifier.weight(1f), subtitle = "Find devices.")
            Tile("SSH", AppIcons.Terminal, onClick = {}, modifier = Modifier.weight(1f), badge = "Soon")
            Tile(
                title = "Hotspot",
                icon = AppIcons.Hotspot,
                onClick = {},
                modifier = Modifier.weight(1f),
                badge = "New",
                badgeEmphasized = true,
            )
        }
    }
}

@Preview(widthDp = 380)
@Composable
private fun TileSizesPreview() {
    AppTheme {
        Row(
            modifier = Modifier.background(AppTheme.colors.background).padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tile(
                title = "Wi-Fi",
                icon = AppIcons.Wifi,
                onClick = {},
                modifier = Modifier.size(170.dp, 76.dp),
                size = TileSize.Wide,
                badge = "New",
                badgeEmphasized = true,
                cornerIcon = AppIcons.Nearby,
            )
            Tile("Ping", AppIcons.Ping, onClick = {}, modifier = Modifier.size(76.dp), size = TileSize.Small)
            Tile(
                title = "DNS",
                icon = AppIcons.Dns,
                onClick = {},
                modifier = Modifier.size(76.dp),
                size = TileSize.Small,
                badge = "New",
                badgeEmphasized = true,
                selected = true,
            )
        }
    }
}
