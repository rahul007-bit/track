package app.track.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.track.app.LauncherIcon

/** Adaptive launchers show the middle 72 of an icon's 108 units. */
private const val AdaptiveIconZoom = 108f / 72f

@Composable
internal fun LauncherIconBadge(
    icon: LauncherIcon,
    size: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(colorResource(icon.backgroundRes)),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(icon.foregroundRes),
            contentDescription = null,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = AdaptiveIconZoom
                    scaleY = AdaptiveIconZoom
                },
        )
    }
}
