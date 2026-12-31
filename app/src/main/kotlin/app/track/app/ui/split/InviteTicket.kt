package app.track.app.ui.split

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.track.app.ui.ControlShape
import app.track.app.ui.TrackColors
import app.track.app.ui.TrackIcons
import app.track.app.ui.TrackOutlinedButton
import app.track.app.ui.TrackTextButton

/** The group's invitation, drawn as a ticket: what it is for on top, the tear-off part shares it. */
@Composable
internal fun InviteTicket(
    title: String,
    detail: String,
    onShare: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    detailIsError: Boolean = false,
    enabled: Boolean = true,
    onStop: (() -> Unit)? = null,
) {
    val paper = TrackColors.Surface
    val edge = TrackColors.TextSecondary.copy(alpha = 0.32f)
    var tearY by remember { mutableIntStateOf(0) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val corner = CornerRadius(16.dp.toPx())
                val notch = 9.dp.toPx()
                val y = tearY.toFloat()
                val body = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), corner)) }
                val notches = Path().apply {
                    addOval(Rect(Offset(0f, y), notch))
                    addOval(Rect(Offset(size.width, y), notch))
                }
                val ticket = Path.combine(PathOperation.Difference, body, notches)
                drawPath(ticket, paper)
                drawPath(ticket, edge, style = Stroke(1.dp.toPx()))
                drawLine(
                    color = edge,
                    start = Offset(notch + 8.dp.toPx(), y),
                    end = Offset(size.width - notch - 8.dp.toPx(), y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx())),
                )
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onSizeChanged { tearY = it.height }
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Medium,
                color = TrackColors.TextPrimary,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (detailIsError) TrackColors.ErrorRed else TrackColors.TextSecondary,
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onShare,
                    enabled = enabled,
                    shape = ControlShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = TrackColors.Accent,
                        contentColor = TrackColors.OnAccent,
                        disabledContainerColor = TrackColors.SurfaceVariant,
                        disabledContentColor = TrackColors.TextSecondary,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = TrackIcons.Link,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(end = 8.dp)
                            .size(18.dp),
                    )
                    Text("Share link")
                }
                TrackOutlinedButton(
                    onClick = onCopy,
                    enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text("Copy") }
            }
            if (onStop != null) {
                TrackTextButton(
                    onClick = onStop,
                    enabled = enabled,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text(
                        text = "Stop this link",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) {
                            TrackColors.TextSecondary
                        } else {
                            TrackColors.TextSecondary.copy(alpha = 0.5f)
                        },
                    )
                }
            }
        }
    }
}
