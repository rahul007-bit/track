package app.track.app.ui

/** List content sits 16dp in from the screen edges. */
internal const val ListRowInsetDp = 16

/** The chip strip sits 12dp in, a little wider than the list rows. */
internal const val ChipRowInsetDp = 12

/** The chip edge fade starts at the screen edge: solid across the inset, then fading inward. */
internal const val ChipEdgeFadeDp = 32

/** Total band from the screen edge that masks a scrolled chip. */
internal const val ChipEdgeFadeBandDp = ChipRowInsetDp + ChipEdgeFadeDp

/**
 * The top fade lives inside the bottom of the sticky strip (and at the list top before the strip
 * pins), staying on whenever content is scrolled under it so a clipped card dissolves cleanly.
 */
internal const val ListTopFadeDp = 12
internal const val ListBottomFadeDp = 12

/** On at rest too; gating this on scroll progress leaves a bare clipped-card sliver under the chips. */
internal fun shouldShowTopListFade(canScrollBackward: Boolean): Boolean = canScrollBackward

/** Drop the top header shadow once the chips pin beneath it so the shadow does not sit on the strip. */
internal fun shouldElevateHeader(
    canScrollBackward: Boolean,
    chipsPinned: Boolean,
    monthStripVisible: Boolean,
): Boolean = canScrollBackward && (!chipsPinned || monthStripVisible)

/** Scroll-edge fades ease in and out so an edge never pops at the start or end of a scroll. */
internal const val ScrollFadeMillis = 180

/**
 * The inline search replaces the title only after the summary and balance cards have left the top.
 * It swaps content inside a fixed-height header; the header itself never changes height, because a
 * scroll-driven header resize moves the list viewport and can flip the trigger back and forth.
 */
internal fun shouldShowInlineSearch(
    query: String,
    firstVisibleItemIndex: Int,
    summaryOrBalancesVisible: Boolean,
    searchOpen: Boolean = false,
): Boolean = searchOpen || query.isNotEmpty() || (firstVisibleItemIndex > 0 && !summaryOrBalancesVisible)
