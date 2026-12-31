package app.track.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit

/**
 * Swaps an amount string with a short rise/fade so hide/show doesn't snap.
 *
 * Only later text changes animate: a row that composes or scrolls in starts at its final
 * value. The size transform runs unclipped so the outgoing amount isn't cut off mid-swap
 * while the box moves to the new width. Use [contentAlignment] `TopEnd` where the amount
 * sits at the end of a row, and the text params to replace a plain `Text` 1:1.
 */
@Composable
fun AnimatedAmountText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    fontSize: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    contentAlignment: Alignment = Alignment.TopStart,
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 4 })
                .togetherWith(fadeOut(tween(120)) + slideOutVertically(tween(120)) { -it / 4 })
                .using(SizeTransform(clip = false, sizeAnimationSpec = { _, _ -> tween(180) }))
        },
        contentAlignment = contentAlignment,
        label = "amount-swap",
        modifier = modifier,
    ) { value ->
        Text(
            text = value,
            style = style,
            color = color,
            fontWeight = fontWeight,
            fontSize = fontSize,
            textAlign = textAlign,
            maxLines = maxLines,
            overflow = overflow,
            softWrap = softWrap,
        )
    }
}
