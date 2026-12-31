package app.track.app.ui.split

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Line icons added for Split: one grid, one stroke, rounded caps. */
internal object SplitIcons {

    val Users: ImageVector by lazy {
        lineIcon("Users") {
            circle(9f, 8f, 3.4f)
            moveTo(2.5f, 20.5f)
            verticalLineTo(19f)
            curveTo(2.5f, 16.7f, 4.4f, 14.8f, 6.7f, 14.8f)
            horizontalLineTo(11.3f)
            curveTo(13.6f, 14.8f, 15.5f, 16.7f, 15.5f, 19f)
            verticalLineTo(20.5f)
            moveTo(16.2f, 4.9f)
            curveTo(17.8f, 5.5f, 19f, 7.1f, 19f, 9f)
            curveTo(19f, 10.6f, 18.1f, 12f, 16.8f, 12.6f)
            moveTo(17.6f, 15.2f)
            curveTo(19.9f, 15.6f, 21.5f, 17.7f, 21.5f, 20f)
            verticalLineTo(20.5f)
        }
    }

    val Calendar: ImageVector by lazy {
        lineIcon("Calendar") {
            moveTo(6f, 5.5f)
            horizontalLineTo(18f)
            curveTo(19.1f, 5.5f, 20f, 6.4f, 20f, 7.5f)
            verticalLineTo(18f)
            curveTo(20f, 19.1f, 19.1f, 20f, 18f, 20f)
            horizontalLineTo(6f)
            curveTo(4.9f, 20f, 4f, 19.1f, 4f, 18f)
            verticalLineTo(7.5f)
            curveTo(4f, 6.4f, 4.9f, 5.5f, 6f, 5.5f)
            close()
            moveTo(4f, 10f)
            horizontalLineTo(20f)
            moveTo(8.5f, 3.5f)
            verticalLineTo(7f)
            moveTo(15.5f, 3.5f)
            verticalLineTo(7f)
        }
    }

    val ChevronUp: ImageVector by lazy {
        lineIcon("ChevronUp") {
            moveTo(6f, 15f)
            lineTo(12f, 9f)
            lineTo(18f, 15f)
        }
    }

    val Transfer: ImageVector by lazy {
        lineIcon("Transfer") {
            moveTo(4f, 8f)
            horizontalLineTo(19f)
            moveTo(15f, 4f)
            lineTo(19f, 8f)
            lineTo(15f, 12f)
            moveTo(20f, 16f)
            horizontalLineTo(5f)
            moveTo(9f, 12f)
            lineTo(5f, 16f)
            lineTo(9f, 20f)
        }
    }

    // Food, Cab and Stay use paths from Lucide (lucide.dev, ISC licence).
    val Food: ImageVector by lazy {
        lineIcon(
            "Food",
            "M3 2v7c0 1.1.9 2 2 2h4a2 2 0 0 0 2-2V2 M7 2v20 " +
                "M21 15V2a5 5 0 0 0-5 5v6c0 1.1.9 2 2 2h3Zm0 0v7",
        )
    }

    val Cab: ImageVector by lazy {
        lineIcon(
            "Cab",
            "M21 8l-2 2-1.5-3.7A2 2 0 0 0 15.646 5H8.4a2 2 0 0 0-1.903 1.257L5 10 3 8 M7 14h.01 M17 14h.01 " +
                "M5 10h14a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2Z M5 18v2 M19 18v2",
        )
    }

    val Travel: ImageVector by lazy {
        lineIcon("Travel") {
            moveTo(21f, 16.5f)
            verticalLineTo(15f)
            lineTo(13.5f, 11f)
            verticalLineTo(5.5f)
            curveTo(13.5f, 4.7f, 12.8f, 4f, 12f, 4f)
            curveTo(11.2f, 4f, 10.5f, 4.7f, 10.5f, 5.5f)
            verticalLineTo(11f)
            lineTo(3f, 15f)
            verticalLineTo(16.5f)
            lineTo(10.5f, 14f)
            verticalLineTo(18f)
            lineTo(8.5f, 19.5f)
            verticalLineTo(21f)
            lineTo(12f, 20f)
            lineTo(15.5f, 21f)
            verticalLineTo(19.5f)
            lineTo(13.5f, 18f)
            verticalLineTo(14f)
            close()
        }
    }

    val Groceries: ImageVector by lazy {
        lineIcon("Groceries") {
            moveTo(3.5f, 10.2f)
            horizontalLineTo(20.5f)
            lineTo(18.9f, 17.6f)
            curveTo(18.7f, 18.6f, 17.8f, 19.4f, 16.7f, 19.4f)
            horizontalLineTo(7.3f)
            curveTo(6.2f, 19.4f, 5.3f, 18.6f, 5.1f, 17.6f)
            close()
            moveTo(8.3f, 10.2f)
            lineTo(11.2f, 4.2f)
            moveTo(15.7f, 10.2f)
            lineTo(12.8f, 4.2f)
            moveTo(9.6f, 13.4f)
            verticalLineTo(16.2f)
            moveTo(14.4f, 13.4f)
            verticalLineTo(16.2f)
        }
    }

    val Stay: ImageVector by lazy {
        lineIcon(
            "Stay",
            "M2 20v-8a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v8 M4 10V6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v4 M12 4v6 M2 18h20",
        )
    }

    val Home: ImageVector by lazy {
        lineIcon("Home") {
            moveTo(3.5f, 10.8f)
            lineTo(12f, 3.8f)
            lineTo(20.5f, 10.8f)
            moveTo(5.6f, 9.6f)
            verticalLineTo(19f)
            curveTo(5.6f, 19.8f, 6.3f, 20.5f, 7.1f, 20.5f)
            horizontalLineTo(16.9f)
            curveTo(17.7f, 20.5f, 18.4f, 19.8f, 18.4f, 19f)
            verticalLineTo(9.6f)
            moveTo(10f, 20.5f)
            verticalLineTo(15f)
            horizontalLineTo(14f)
            verticalLineTo(20.5f)
        }
    }

    val Bills: ImageVector by lazy {
        lineIcon("Bills") {
            moveTo(13f, 3f)
            lineTo(4.8f, 13.5f)
            horizontalLineTo(10.8f)
            lineTo(10f, 21f)
            lineTo(19.2f, 10.5f)
            horizontalLineTo(13.2f)
            close()
        }
    }

    val Other: ImageVector by lazy {
        lineIcon("Other") {
            moveTo(5f, 3.5f)
            verticalLineTo(20.5f)
            lineTo(7f, 19f)
            lineTo(9f, 20.5f)
            lineTo(11f, 19f)
            lineTo(13f, 20.5f)
            lineTo(15f, 19f)
            lineTo(17f, 20.5f)
            lineTo(19f, 19f)
            verticalLineTo(3.5f)
            lineTo(17f, 5f)
            lineTo(15f, 3.5f)
            lineTo(13f, 5f)
            lineTo(11f, 3.5f)
            lineTo(9f, 5f)
            lineTo(7f, 3.5f)
            close()
            moveTo(8.5f, 9f)
            horizontalLineTo(15.5f)
            moveTo(8.5f, 12.5f)
            horizontalLineTo(15.5f)
            moveTo(8.5f, 16f)
            horizontalLineTo(12.5f)
        }
    }
    val Contacts: ImageVector by lazy {
        lineIcon("Contacts") {
            moveTo(7f, 3.5f)
            horizontalLineTo(17f)
            curveTo(18.1f, 3.5f, 19f, 4.4f, 19f, 5.5f)
            verticalLineTo(18.5f)
            curveTo(19f, 19.6f, 18.1f, 20.5f, 17f, 20.5f)
            horizontalLineTo(7f)
            curveTo(5.9f, 20.5f, 5f, 19.6f, 5f, 18.5f)
            verticalLineTo(5.5f)
            curveTo(5f, 4.4f, 5.9f, 3.5f, 7f, 3.5f)
            close()
            circle(12f, 9.5f, 2.2f)
            moveTo(8.5f, 16f)
            curveTo(8.9f, 14.4f, 10.3f, 13.5f, 12f, 13.5f)
            curveTo(13.7f, 13.5f, 15.1f, 14.4f, 15.5f, 16f)
            moveTo(3f, 7.5f)
            horizontalLineTo(5f)
            moveTo(3f, 12f)
            horizontalLineTo(5f)
            moveTo(3f, 16.5f)
            horizontalLineTo(5f)
        }
    }
}

internal fun splitIconForCategory(icon: SplitCategoryIcon): ImageVector = when (icon) {
    SplitCategoryIcon.FOOD -> SplitIcons.Food
    SplitCategoryIcon.CAB -> SplitIcons.Cab
    SplitCategoryIcon.TRAVEL -> SplitIcons.Travel
    SplitCategoryIcon.GROCERIES -> SplitIcons.Groceries
    SplitCategoryIcon.STAY -> SplitIcons.Stay
    SplitCategoryIcon.HOME -> SplitIcons.Home
    SplitCategoryIcon.BILLS -> SplitIcons.Bills
    SplitCategoryIcon.OTHER -> SplitIcons.Other
}

private val groupHomeWords = setOf("flat", "flatmates", "roommates", "apartment", "home", "pg", "hostel")
private val groupTripWords = setOf("trek", "tour", "vacation", "holiday", "travel", "goa", "manali", "ladakh", "kerala")

/** The icon for a group, guessed from its name so nobody has to pick a type. */
internal fun splitGroupIcon(name: String): ImageVector {
    val words = name.lowercase().split(Regex("[^a-z]+"))
    return when {
        words.any { it in groupTripWords } -> SplitIcons.Travel
        words.any { it in groupHomeWords } -> SplitIcons.Home
        else -> splitCategoryIconForTitle(name).takeIf { it != SplitCategoryIcon.OTHER }
            ?.let(::splitIconForCategory) ?: SplitIcons.Users
    }
}

private fun lineIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    lineIcon(name, PathBuilder().apply(block).nodes)

private fun lineIcon(name: String, svgPath: String): ImageVector = lineIcon(name, addPathNodes(svgPath))

private fun lineIcon(name: String, nodes: List<PathNode>): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = nodes,
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.8f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

private fun PathBuilder.circle(cx: Float, cy: Float, radius: Float) {
    moveTo(cx + radius, cy)
    arcTo(radius, radius, 0f, false, true, cx, cy + radius)
    arcTo(radius, radius, 0f, false, true, cx - radius, cy)
    arcTo(radius, radius, 0f, false, true, cx, cy - radius)
    arcTo(radius, radius, 0f, false, true, cx + radius, cy)
    close()
}
