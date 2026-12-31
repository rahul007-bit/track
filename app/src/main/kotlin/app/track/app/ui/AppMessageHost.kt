package app.track.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.track.app.Graph
import app.track.app.LauncherIcon
import kotlinx.coroutines.delay

/**
 * The one in-app message bar. Lives at the activity root above sheets and dialogs and
 * pads itself above the navigation bar and keyboard. The overlay itself has no pointer
 * input so touches outside the message reach what is underneath.
 */
@Composable
fun AppMessageHost(modifier: Modifier = Modifier) {
    val message by AppMessages.current.collectAsState()
    val launcherIcon by Graph.scanner.launcherIcon.collectAsState()
    val shown = message
    LaunchedEffect(shown?.id) {
        if (shown != null) {
            delay(shown.duration.millis)
            AppMessages.dismiss(shown.id)
        }
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 4 })
                    .togetherWith(fadeOut(tween(120)) + slideOutVertically(tween(120)) { it / 4 })
                    .using(SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> tween(180) }))
            },
            contentAlignment = Alignment.BottomCenter,
            label = "app-message",
        ) { current ->
            if (current != null) {
                AppMessageBar(text = current.text, icon = launcherIcon)
            }
        }
    }
}

@Composable
private fun AppMessageBar(text: String, icon: LauncherIcon) {
    val shape = CardShape
    val shadow = if (TrackColors.isLight) Modifier.shadow(4.dp, shape) else Modifier
    Row(
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .then(shadow)
            .background(TrackColors.Surface, shape)
            .border(1.dp, TrackColors.Divider, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LauncherIconBadge(icon = icon, size = 28.dp)
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = TrackColors.TextPrimary,
            modifier = Modifier
                .weight(1f)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
