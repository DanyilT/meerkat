package com.danyt.meerkat.core.settings

/**
 * The result of [reconcileNewTools]: what to store.
 *
 * @property layout the dashboard layout, with the new tools added at the end. Null keeps the default.
 * @property known every working tool the user has now been offered.
 * @property fresh the tools that carry a "New" badge until the user opens them.
 */
data class NewToolsUpdate(val layout: List<String>?, val known: Set<String>, val fresh: Set<String>)

/**
 * Works out which tools became available since the user last opened the app, and adds them to the dashboard.
 *
 * A tool counts as new the first time it is working: just added to the app, or just finished after showing
 * "Soon". New tools get a "New" badge and go to the end of a customized dashboard. On the default dashboard
 * (never rearranged) they go after the other working tools and before the "Soon" ones, and that order is saved,
 * so a new tool keeps its place once its badge is gone. A tool the user removes afterwards stays known, so it is
 * never put back.
 *
 * @param built routes of the tools that work in this version, in catalog order.
 * @param layout the saved dashboard layout, or null when the user never changed it (then [defaultDashboard]).
 * @param known the tools offered before, or null when this has never run.
 * @param fresh the tools still marked "New".
 * @param soon routes of the tools not built yet ("Soon"), in catalog order.
 * @return what to store, or null when nothing changed.
 */
fun reconcileNewTools(
    built: List<String>,
    layout: List<String>?,
    known: Set<String>?,
    fresh: Set<String>,
    soon: List<String> = emptyList(),
): NewToolsUpdate? {
    // A first start of a new install: everything is new, so nothing needs pointing out.
    if (known == null && layout == null) return NewToolsUpdate(null, built.toSet(), fresh)
    // Updated from a version that did not track this: what the user already has on the dashboard is known.
    val before = known ?: layout.orEmpty().filter { it in built }.toSet()
    val added = built.filter { it !in before }
    if (added.isEmpty()) return if (known == null) NewToolsUpdate(layout, before, fresh) else null
    val newLayout = if (layout != null) {
        layout + added.filter { it !in layout }
    } else {
        defaultDashboard(built.filter { it !in added } + added, soon)
    }
    return NewToolsUpdate(newLayout, before + added, fresh + added)
}

/**
 * The dashboard before the user rearranges it: the working tools ([built]) first, then the ones still to come
 * ([soon]), each in the order given. So a first start shows what works before what is "Soon".
 */
fun defaultDashboard(built: List<String>, soon: List<String>): List<String> = built + soon.filter { it !in built }

/**
 * The result of [reconcileNewTabs]: what to store.
 *
 * @property known every tab and sub-tool the user has now been offered.
 * @property added the ones that just appeared and get a "New" badge until opened.
 */
data class NewTabsUpdate(val known: Set<String>, val added: Set<String>)

/**
 * Works out which tabs and sub-tools of working tools are new. Unlike new tools they are never put on the
 * dashboard: they get a "New" badge on their row and on their tool's tile, and the user adds them as tiles if
 * they want.
 *
 * @param tabs routes of each working tool's tabs or sub-tools, by the tool's route.
 * @param knownTools the tools the user had before this start, or null on a fresh install.
 * @param knownTabs the tabs offered before, or null when this has never run.
 * @return what to store, or null when nothing changed.
 */
fun reconcileNewTabs(
    tabs: Map<String, List<String>>,
    knownTools: Set<String>?,
    knownTabs: Set<String>?,
): NewTabsUpdate? {
    val all = tabs.values.flatten().toSet()
    // A fresh install: nothing to point out.
    if (knownTools == null) return if (knownTabs == null) NewTabsUpdate(all, emptySet()) else null
    // First start of a version that tracks tabs: the tabs of tools the user already had are not news, but those
    // of a tool that is itself new are.
    if (knownTabs == null) {
        val added = tabs.filterKeys { it !in knownTools }.values.flatten().toSet()
        return NewTabsUpdate(all, added)
    }
    val added = all - knownTabs
    return if (added.isEmpty()) null else NewTabsUpdate(knownTabs + added, added)
}
