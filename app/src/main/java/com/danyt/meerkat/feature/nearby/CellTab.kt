package com.danyt.meerkat.feature.nearby

import android.provider.Settings
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.danyt.meerkat.R
import com.danyt.meerkat.core.design.AppIcons
import com.danyt.meerkat.core.design.AppTheme
import com.danyt.meerkat.core.design.DetailSheet
import com.danyt.meerkat.core.design.EmptyState
import com.danyt.meerkat.core.design.FactSection
import com.danyt.meerkat.core.design.GroupedRow
import com.danyt.meerkat.core.design.GroupedSection
import com.danyt.meerkat.core.design.LoadingIndicator
import com.danyt.meerkat.core.design.MovingRows
import com.danyt.meerkat.core.design.RangeDiagram
import com.danyt.meerkat.core.design.RangePoint
import com.danyt.meerkat.core.design.RangeRing
import com.danyt.meerkat.core.design.SheetNeighbors
import com.danyt.meerkat.core.design.UnfoldsWith
import com.danyt.meerkat.core.design.agoText
import com.danyt.meerkat.core.design.rememberCopyText
import com.danyt.meerkat.core.design.rememberNow
import com.danyt.meerkat.core.design.stableAngle
import com.danyt.meerkat.core.nearby.CellReading
import com.danyt.meerkat.core.nearby.CellTech
import com.danyt.meerkat.core.nearby.CellTower
import com.danyt.meerkat.core.nearby.approxDistance
import com.danyt.meerkat.core.nearby.cellDetails
import com.danyt.meerkat.core.nearby.cellSummary
import com.danyt.meerkat.core.nearby.cellTech
import com.danyt.meerkat.core.nearby.distance
import com.danyt.meerkat.core.nearby.distanceMeters

internal class CellActions(
    val onAllow: () -> Unit,
    val onOpenSettings: (action: String) -> Unit,
    val onSelect: (key: String) -> Unit,
)

/**
 * Names one cell across refreshes. The modem lists cells in no fixed order and their number changes, so a
 * position in the list would point at another cell after the next read.
 */
internal fun CellTower.selectionKey(): String =
    listOf(tech, registered, mcc, mnc, area, cellId, code, channel).joinToString("|")

/** The Cell tab: the cell the device uses, and the neighbouring cells its modem hears. */
internal fun LazyListScope.cellItems(
    state: CellTabState,
    animate: Boolean,
    actions: CellActions,
    mapFold: Fold,
) {
    when (val reading = state.reading) {
        // Asking the modem takes a moment; a centred spinner shows it is on its way.
        null -> part("cell-loading", animate) {
            LoadingIndicator(Modifier.fillMaxWidth().padding(top = 48.dp))
        }
        CellReading.Unsupported -> part("cell-none", animate) {
            EmptyState(stringResource(R.string.nearby_cell_unsupported))
        }
        CellReading.NoPermission -> part("cell-permission", animate) {
            PermissionPrompt(text = stringResource(R.string.nearby_cell_permission), onAllow = actions.onAllow)
        }
        CellReading.LocationOff -> part("cell-location", animate) {
            SettingsPrompt(
                text = stringResource(R.string.nearby_cell_location),
                button = stringResource(R.string.nearby_open_location_settings),
                onClick = { actions.onOpenSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) },
            )
        }
        is CellReading.Cells -> {
            val (serving, neighbours) = reading.cells.partition { it.registered }
            part("cell-diagram", animate) {
                UnfoldsWith(reading.cells.ifEmpty { null }) { cells -> CellDiagram(cells, mapFold, actions.onSelect) }
            }
            part("cell-serving", animate) {
                // The clock is read here, not for the whole screen, so only this footer redraws every second.
                val now = rememberNow()
                GroupedSection(
                    header = stringResource(R.string.nearby_cell_serving),
                    footer = listOfNotNull(
                        stringResource(R.string.nearby_cell_two_sims).takeIf { serving.size > 1 },
                        state.updatedAt?.let { stringResource(R.string.nearby_updated, agoText(it, now)) },
                    ).joinToString("\n").ifEmpty { null },
                ) {
                    MovingRows(
                        rows = serving,
                        rowKey = { it.selectionKey() },
                        empty = {
                            GroupedRow(
                                title = stringResource(R.string.nearby_cell_empty),
                                titleColor = AppTheme.colors.secondaryLabel,
                            )
                        },
                    ) { cell -> CellRow(cell) { actions.onSelect(cell.selectionKey()) } }
                }
            }
            part("cell-neighbours", animate, visible = neighbours.isNotEmpty()) {
                // Neighbours are read with the cell in use, every few seconds.
                val now = rememberNow()
                GroupedSection(
                    header = stringResource(R.string.nearby_cell_neighbours),
                    footer = state.updatedAt?.let { stringResource(R.string.nearby_updated, agoText(it, now)) },
                ) {
                    MovingRows(neighbours, rowKey = { it.selectionKey() }) { cell ->
                        CellRow(cell) { actions.onSelect(cell.selectionKey()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CellRow(cell: CellTower, onClick: () -> Unit) {
    val resources = LocalResources.current
    val copy = rememberCopyText()
    GroupedRow(
        title = resources.cellTech(cell.tech),
        titleNote = cell.operator,
        subtitle = cellSummary(cell).ifEmpty { null },
        trailing = { SignalValue(cell.dbm, cell.level) },
        onClick = onClick,
        onLongClick = cell.cellId?.let { id -> { copy(id.toString()) } },
    )
}

/** Every number the modem reported for one cell. */
@Composable
internal fun CellDetails(cell: CellTower, onDismiss: () -> Unit, neighbors: SheetNeighbors? = null) {
    val resources = LocalResources.current
    val role = if (cell.registered) R.string.nearby_cell_serving_one else R.string.nearby_cell_neighbour_one
    DetailSheet(
        about = cell.selectionKey(),
        title = resources.cellTech(cell.tech),
        icon = AppIcons.Cell,
        onDismiss = onDismiss,
        neighbors = neighbors,
        subtitle = listOfNotNull(cell.operator, stringResource(role)).joinToString(" · "),
        figures = listOfNotNull(
            cell.dbm?.let { stringResource(R.string.nearby_signal) to stringResource(R.string.nearby_dbm, it) },
            cell.distanceMeters()?.takeIf { it > 0 }
                ?.let { stringResource(R.string.nearby_distance) to resources.approxDistance(it.toFloat()) },
            cell.bands.takeIf { it.isNotEmpty() }
                ?.let { stringResource(R.string.nearby_cell_bands) to it.joinToString(", ") },
        ),
    ) {
        FactSection(stringResource(R.string.device_details), resources.cellDetails(cell))
    }
}

/**
 * The cells around this device: closer to the centre for a stronger signal. The cell in use is at the top (two
 * with two SIMs, at the top and bottom) and names its distance when the modem reports one; neighbours are spread
 * around the circle. Phones cannot tell which direction a mast is in, so the angles are not real.
 */
@Composable
private fun CellDiagram(
    cells: List<CellTower>,
    fold: Fold,
    onSelect: (key: String) -> Unit,
) {
    val resources = LocalResources.current
    var servingSeen = 0
    val points = cells.map { cell ->
        val distance = cell.distanceMeters()?.let { meters -> resources.distance(meters) }
        // The cell in use by its network's name, neighbours by the code that tells them apart.
        val tag = if (cell.registered) cell.operator else cell.code?.toString()
        val name = listOfNotNull(cellTechShort(cell.tech), tag).joinToString(" ")
        RangePoint(
            key = cell.selectionKey(),
            label = listOfNotNull(name, distance).joinToString(" · "),
            distance = signalDistance(cell.dbm),
            angle = if (cell.registered) {
                180f * servingSeen++
            } else {
                stableAngle("${cell.tech}${cell.cellId}${cell.code}")
            },
            emphasized = cell.registered,
        )
    }
    GroupedSection(
        header = stringResource(R.string.nearby_cell_map),
        footer = stringResource(R.string.nearby_cell_map_hint),
        expanded = !fold.folded,
        headerAction = { FoldButton(fold, stringResource(R.string.nearby_cell_map)) },
    ) {
        RangeDiagram(
            points = points,
            rings = SignalRings.map { dbm -> RangeRing(signalDistance(dbm), stringResource(R.string.nearby_dbm, dbm)) },
            centerLabel = stringResource(R.string.nearby_this_device),
            modifier = Modifier.padding(8.dp),
            onSelect = onSelect,
        )
    }
}

/** Where a signal sits on the diagram: -50 dBm or stronger near the centre, -130 dBm at the edge. */
private fun signalDistance(dbm: Int?): Float = if (dbm == null) 1f else ((-dbm - 50) / 80f).coerceIn(0.12f, 1f)

private val SignalRings = listOf(-70, -90, -110, -130)

private fun cellTechShort(tech: CellTech): String = when (tech) {
    CellTech.Gsm -> "2G"
    CellTech.Wcdma, CellTech.TdScdma, CellTech.Cdma -> "3G"
    CellTech.Lte -> "4G"
    CellTech.Nr -> "5G"
}
