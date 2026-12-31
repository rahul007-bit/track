package app.track.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.track.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin

internal data class ArtPoint(val x: Float, val y: Float)

internal data class ArtSubPath(
    val points: List<ArtPoint>,
    val closed: Boolean = false,
)

internal data class ArtStroke(
    val paths: List<ArtSubPath>,
    val color: Color,
    val widthPx: Float,
    val alpha: Float = 1f,
    val roundCap: Boolean = false,
    val roundJoin: Boolean = true,
)

internal data class SummaryCardArtSpec(
    val strokes: List<ArtStroke>,
) {
    val pointCount: Int get() = strokes.sumOf { stroke -> stroke.paths.sumOf { it.points.size } }
}

private val RuledLine = Color(0xFF4A7A96)
private val RuledMargin = Color(0xFFC8313A)
private val ClothThread = Color(0xFFF0DDB6)

internal const val BanknoteStripHeightDp = 11f
internal const val BanknoteWavePitchDp = 15f
internal const val BanknoteWaveAmplitudeDp = 4f
internal const val BanknoteStrandCount = 4
internal const val BanknoteSamplesPerWave = 40
internal const val BanknoteStrokeDp = 0.5f
internal const val BanknoteStrandAlpha = 0.58f
internal const val BanknoteTopLineAlpha = 0.5f

internal const val KhataBakeDensity = 3.5f
internal const val KhataTextureWidthDp = 440f
internal const val KhataTextureHeightDp = 620f
internal const val KhataSpineCenterXDp = 13f
internal const val KhataStitchLengthDp = 16.4f
internal const val KhataStitchGapDp = 8f
internal const val KhataStitchMinInsetDp = 12f
internal const val KhataSpriteHalfWidthDp = 7f
internal const val KhataSpritePadDp = 7f
internal const val KhataSpriteWidthDp = 14f
internal const val KhataSpriteHeightDp = 30.4f

internal const val LedgerStrokeDp = 0.8f
internal const val LedgerHeaderStrokeDp = 0.9f
internal const val LedgerLineAlpha = 0.30f
internal const val LedgerHeaderLineAlpha = 0.62f
internal const val LedgerMarginAlpha = 0.55f

internal data class BanknoteStripSpec(
    val waveCount: Int,
    val pitchPx: Float,
    val amplitudePx: Float,
    val topLine: ArtSubPath,
    val strands: List<ArtSubPath>,
    val topLineY: Float,
    val centerY: Float,
)

/**
 * One guilloche strip along the bottom edge: a whole number of sine waves across the
 * actual card width so the left and right ends mirror each other, four evenly spaced
 * phases, and one thin top line.
 */
internal fun buildBanknoteStrip(
    widthPx: Float,
    heightPx: Float,
    density: Float,
): BanknoteStripSpec {
    val width = max(0f, widthPx)
    val height = max(0f, heightPx)
    val widthDp = if (density > 0f) width / density else 0f
    val waves = max(1, round(widthDp / BanknoteWavePitchDp).toInt())
    val pitchPx = width / waves
    val amplitudePx = BanknoteWaveAmplitudeDp * density
    val topLineY = height - BanknoteStripHeightDp * density
    val centerY = height - BanknoteStripHeightDp * density / 2f
    val segments = waves * BanknoteSamplesPerWave
    val strands = List(BanknoteStrandCount) { strand ->
        val phase = 2.0 * PI * strand / BanknoteStrandCount
        ArtSubPath(
            List(segments + 1) { index ->
                val x = width * index / segments
                val wave = if (width > 0f) 2.0 * PI * waves * x / width else 0.0
                ArtPoint(x, (centerY + amplitudePx * sin(wave + phase)).toFloat())
            },
        )
    }
    return BanknoteStripSpec(
        waveCount = waves,
        pitchPx = pitchPx,
        amplitudePx = amplitudePx,
        topLine = ArtSubPath(listOf(ArtPoint(0f, topLineY), ArtPoint(width, topLineY))),
        strands = strands,
        topLineY = topLineY,
        centerY = centerY,
    )
}

internal fun buildBanknoteArt(
    widthPx: Float,
    heightPx: Float,
    density: Float,
    accent: Color,
): SummaryCardArtSpec {
    if (widthPx <= 0f || heightPx <= 0f || density <= 0f) return SummaryCardArtSpec(emptyList())
    val strip = buildBanknoteStrip(widthPx, heightPx, density)
    return SummaryCardArtSpec(
        listOf(
            ArtStroke(
                paths = listOf(strip.topLine),
                color = accent,
                widthPx = BanknoteStrokeDp * density,
                alpha = BanknoteTopLineAlpha,
            ),
            ArtStroke(
                paths = strip.strands,
                color = accent,
                widthPx = BanknoteStrokeDp * density,
                alpha = BanknoteStrandAlpha,
            ),
        ),
    )
}

internal fun buildLedgerArt(
    widthPx: Float,
    heightPx: Float,
    density: Float,
    plan: SummaryCardPlan,
): SummaryCardArtSpec {
    if (widthPx <= 0f || heightPx <= 0f || density <= 0f) return SummaryCardArtSpec(emptyList())
    val width = widthPx
    val height = heightPx
    val regularPaths = plan.regularLineYs.map { yDp ->
        val y = yDp * density
        ArtSubPath(listOf(ArtPoint(0f, y), ArtPoint(width, y)))
    }
    val headerPaths = plan.doubleHeaderLineYs.map { yDp ->
        val y = yDp * density
        ArtSubPath(listOf(ArtPoint(0f, y), ArtPoint(width, y)))
    }
    val marginPaths = listOf(LedgerMarginOuterDp, LedgerMarginInnerDp).map { xDp ->
        val x = xDp * density
        ArtSubPath(listOf(ArtPoint(x, 0f), ArtPoint(x, height)))
    }
    val strokes = mutableListOf<ArtStroke>()
    if (regularPaths.isNotEmpty()) {
        strokes += ArtStroke(
            paths = regularPaths,
            color = RuledLine,
            widthPx = LedgerStrokeDp * density,
            alpha = LedgerLineAlpha,
        )
    }
    if (headerPaths.isNotEmpty()) {
        strokes += ArtStroke(
            paths = headerPaths,
            color = RuledLine,
            widthPx = LedgerHeaderStrokeDp * density,
            alpha = LedgerHeaderLineAlpha,
        )
    }
    if (marginPaths.isNotEmpty()) {
        strokes += ArtStroke(
            paths = marginPaths,
            color = RuledMargin,
            widthPx = LedgerStrokeDp * density,
            alpha = LedgerMarginAlpha,
        )
    }
    return SummaryCardArtSpec(strokes)
}

internal fun buildSummaryCardArt(
    style: CardArtStyle,
    width: Float,
    height: Float,
    density: Float,
    accent: Color,
    ledgerPlan: SummaryCardPlan? = null,
): SummaryCardArtSpec {
    if (width <= 0f || height <= 0f || density <= 0f) return SummaryCardArtSpec(emptyList())
    return when (style) {
        CardArtStyle.NONE, CardArtStyle.CLOTH -> SummaryCardArtSpec(emptyList())
        CardArtStyle.ENGRAVED -> buildBanknoteArt(width, height, density, accent)
        CardArtStyle.RULED -> if (ledgerPlan == null) SummaryCardArtSpec(emptyList()) else buildLedgerArt(width, height, density, ledgerPlan)
    }
}

/**
 * Equal-gap stitch tops for any card height: the largest whole count that keeps at least
 * [KhataStitchMinInsetDp] at both ends, centred so top and bottom insets are equal.
 */
internal fun clothStitchTopPositionsDp(heightDp: Float): List<Float> {
    if (heightDp <= 0f) return emptyList()
    val pitch = KhataStitchLengthDp + KhataStitchGapDp
    val count = floor(((heightDp - 2f * KhataStitchMinInsetDp + KhataStitchGapDp) / pitch).toDouble()).toInt().coerceAtLeast(0)
    if (count == 0) return emptyList()
    val total = count * KhataStitchLengthDp + (count - 1) * KhataStitchGapDp
    val inset = (heightDp - total) / 2f
    return List(count) { index -> inset + index * pitch }
}

internal data class KhataArt(
    val cloth: ImageBitmap,
    val stitch: ImageBitmap,
)

internal object KhataTextureCache {
    @Volatile
    private var cached: KhataArt? = null
    private val mutex = Mutex()

    fun peek(): KhataArt? = cached

    suspend fun load(context: Context): KhataArt? {
        if (cached != null) return cached
        return mutex.withLock {
            cached ?: withContext(Dispatchers.IO) {
                runCatching {
                    val options = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val cloth: Bitmap? = BitmapFactory.decodeResource(context.resources, R.drawable.khata_cloth, options)
                    val stitch: Bitmap? = BitmapFactory.decodeResource(context.resources, R.drawable.khata_stitch, options)
                    if (cloth == null || stitch == null) {
                        null
                    } else {
                        KhataArt(cloth.asImageBitmap(), stitch.asImageBitmap()).also { cached = it }
                    }
                }.getOrNull()
            }
        }
    }
}

@Composable
internal fun rememberKhataArt(enabled: Boolean): KhataArt? {
    if (!enabled) return null
    val context = LocalContext.current
    val state = produceState<KhataArt?>(initialValue = KhataTextureCache.peek(), key1 = context) {
        if (value == null) value = KhataTextureCache.load(context)
    }
    return state.value
}

private fun buildPath(points: List<ArtPoint>, closed: Boolean = false): Path {
    val path = Path()
    if (points.isEmpty()) return path
    path.moveTo(points[0].x, points[0].y)
    for (index in 1 until points.size) {
        path.lineTo(points[index].x, points[index].y)
    }
    if (closed) path.close()
    return path
}

/**
 * Static art layer; paths and bitmap placement are cached per size and accent so chart
 * redraws never rebuild them, and the cloth is drawn only once its texture has loaded.
 */
@Composable
internal fun SummaryCardArtLayer(
    style: CardArtStyle,
    accent: Color,
    modifier: Modifier = Modifier,
    ledgerPlan: SummaryCardPlan? = null,
    clothArt: KhataArt? = null,
) {
    val density = LocalDensity.current.density
    Box(
        modifier = modifier.drawWithCache {
            when (style) {
                CardArtStyle.NONE -> onDrawBehind {}
                CardArtStyle.CLOTH -> {
                    val art = clothArt
                    if (art == null) {
                        onDrawBehind {}
                    } else {
                        val scale = density / KhataBakeDensity
                        val clothDstSize = IntSize(round(art.cloth.width * scale).toInt(), round(art.cloth.height * scale).toInt())
                        val spriteDstSize = IntSize(round(art.stitch.width * scale).toInt(), round(art.stitch.height * scale).toInt())
                        val spriteLeft = round((KhataSpineCenterXDp - KhataSpriteHalfWidthDp) * density).toInt()
                        val stitchTopPx = clothStitchTopPositionsDp(size.height / density).map {
                            round((it - KhataSpritePadDp) * density).toInt()
                        }
                        onDrawBehind {
                            drawImage(
                                image = art.cloth,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(art.cloth.width, art.cloth.height),
                                dstOffset = IntOffset.Zero,
                                dstSize = clothDstSize,
                                filterQuality = FilterQuality.Medium,
                            )
                            for (index in stitchTopPx.indices) {
                                drawImage(
                                    image = art.stitch,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(art.stitch.width, art.stitch.height),
                                    dstOffset = IntOffset(spriteLeft, stitchTopPx[index]),
                                    dstSize = spriteDstSize,
                                    filterQuality = FilterQuality.Low,
                                )
                            }
                        }
                    }
                }
                CardArtStyle.ENGRAVED -> {
                    val spec = buildBanknoteArt(size.width, size.height, density, accent)
                    val entries = spec.strokes.map { stroke ->
                        stroke to stroke.paths.map { buildPath(it.points, it.closed) }
                    }
                    onDrawBehind {
                        for ((stroke, paths) in entries) {
                            for (path in paths) {
                                drawPath(
                                    path = path,
                                    color = stroke.color,
                                    alpha = stroke.alpha,
                                    style = Stroke(
                                        width = stroke.widthPx,
                                        cap = if (stroke.roundCap) StrokeCap.Round else StrokeCap.Butt,
                                        join = if (stroke.roundJoin) StrokeJoin.Round else StrokeJoin.Miter,
                                    ),
                                )
                            }
                        }
                    }
                }
                CardArtStyle.RULED -> {
                    val plan = ledgerPlan
                    if (plan == null) {
                        onDrawBehind {}
                    } else {
                        val spec = buildLedgerArt(size.width, size.height, density, plan)
                        val entries = spec.strokes.map { stroke ->
                            stroke to stroke.paths.map { buildPath(it.points, it.closed) }
                        }
                        onDrawBehind {
                            for ((stroke, paths) in entries) {
                                for (path in paths) {
                                    drawPath(
                                        path = path,
                                        color = stroke.color,
                                        alpha = stroke.alpha,
                                        style = Stroke(
                                            width = stroke.widthPx,
                                            cap = StrokeCap.Butt,
                                            join = StrokeJoin.Round,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

/** Small honest preview of a theme: its background, card with art, surface and accent. */
@Composable
internal fun ThemeMiniature(
    theme: AppThemePalette,
    modifier: Modifier = Modifier,
) {
    val palette = androidx.compose.runtime.remember(theme) { resolvePalette(theme, AppAccent.THEME) }
    Canvas(
        modifier = modifier
            .size(width = 34.dp, height = 22.dp)
            .clip(RoundedCornerShape(4.dp)),
    ) {
        val s = density
        fun x(value: Float) = value * s
        drawRect(palette.Background, size = size)
        val cardLeft = x(3f)
        val cardTop = x(4f)
        val cardWidth = x(20f)
        val cardHeight = x(14f)
        val cardRight = cardLeft + cardWidth
        val cardBottom = cardTop + cardHeight
        val cardCorner = CornerRadius(x(3f))
        drawRoundRect(palette.CardBackground, Offset(cardLeft, cardTop), Size(cardWidth, cardHeight), cardCorner)
        drawRoundRect(
            palette.CardBorder,
            Offset(cardLeft, cardTop),
            Size(cardWidth, cardHeight),
            cardCorner,
            style = Stroke(width = max(1f, x(0.8f))),
        )
        val cardClip = Path().apply {
            addRoundRect(
                RoundRect(
                    left = cardLeft,
                    top = cardTop,
                    right = cardRight,
                    bottom = cardBottom,
                    cornerRadius = cardCorner,
                ),
            )
        }
        val pxLine = 1f
        clipPath(cardClip) {
            when (palette.CardArt) {
                CardArtStyle.CLOTH -> {
                    val spineX = round(cardLeft + x(1.8f)).coerceAtLeast(cardLeft + pxLine)
                    val foldX = (round(cardLeft + x(3.0f))).coerceAtLeast(spineX + pxLine * 2f)
                    drawRect(
                        color = Color.Black.copy(alpha = 0.28f),
                        topLeft = Offset(foldX, cardTop),
                        size = Size(pxLine, cardHeight),
                    )
                    val threadWidth = max(1.5f, round(x(1.1f)))
                    val seamA = x(6.6f)
                    val seamB = x(12.4f)
                    val seamLen = x(2.0f)
                    drawRoundRect(
                        color = ClothThread,
                        topLeft = Offset(spineX - threadWidth / 2f, seamA),
                        size = Size(threadWidth, seamLen),
                        cornerRadius = CornerRadius(threadWidth / 2f),
                    )
                    drawRoundRect(
                        color = ClothThread,
                        topLeft = Offset(spineX - threadWidth / 2f, seamB),
                        size = Size(threadWidth, seamLen),
                        cornerRadius = CornerRadius(threadWidth / 2f),
                    )
                }

                CardArtStyle.ENGRAVED -> {
                    val stripTop = round(cardBottom - x(3.0f))
                    val stripCenter = cardBottom - x(1.4f)
                    val amp = x(0.7f)
                    val waveCount = 4
                    val waveStroke = max(1f, round(x(0.5f)))
                    drawRect(
                        color = palette.Accent.copy(alpha = BanknoteTopLineAlpha),
                        topLeft = Offset(cardLeft, stripTop),
                        size = Size(cardWidth, pxLine),
                    )
                    for (strand in 0 until BanknoteStrandCount) {
                        val phase = 2.0 * PI * strand / BanknoteStrandCount
                        val path = Path()
                        val samples = waveCount * 12
                        for (i in 0..samples) {
                            val px = cardLeft + cardWidth * i / samples
                            val py = (stripCenter + amp * sin(2.0 * PI * waveCount * i / samples + phase)).toFloat()
                            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                        }
                        drawPath(
                            path = path,
                            color = palette.Accent,
                            alpha = BanknoteStrandAlpha,
                            style = Stroke(width = waveStroke, cap = StrokeCap.Butt, join = StrokeJoin.Round),
                        )
                    }
                }

                CardArtStyle.RULED -> {
                    val marginOuter = round(cardLeft + x(1.8f))
                    val marginInner = marginOuter + max(1f, round(x(0.8f)))
                    drawRect(
                        color = RuledMargin.copy(alpha = LedgerMarginAlpha),
                        topLeft = Offset(marginOuter, cardTop),
                        size = Size(pxLine, cardHeight),
                    )
                    drawRect(
                        color = RuledMargin.copy(alpha = LedgerMarginAlpha),
                        topLeft = Offset(marginInner, cardTop),
                        size = Size(pxLine, cardHeight),
                    )
                    val headerTop = round(cardTop + x(3.0f))
                    val headerGap = max(1f, round(x(0.7f)))
                    drawRect(
                        color = RuledLine.copy(alpha = LedgerHeaderLineAlpha),
                        topLeft = Offset(cardLeft, headerTop),
                        size = Size(cardWidth, pxLine),
                    )
                    drawRect(
                        color = RuledLine.copy(alpha = LedgerHeaderLineAlpha),
                        topLeft = Offset(cardLeft, headerTop + headerGap),
                        size = Size(cardWidth, pxLine),
                    )
                    val regularStart = headerTop + x(3.4f)
                    val regularStep = x(3.2f)
                    var lineY = round(regularStart)
                    while (lineY < cardBottom - 0.5f) {
                        drawRect(
                            color = RuledLine.copy(alpha = LedgerLineAlpha),
                            topLeft = Offset(cardLeft, lineY),
                            size = Size(cardWidth, pxLine),
                        )
                        lineY = round(lineY + regularStep)
                    }
                }

                CardArtStyle.NONE -> Unit
            }
        }
        val tileCorner = CornerRadius(x(1.5f))
        drawRoundRect(palette.Accent, Offset(x(25.5f), x(4f)), Size(x(5f), x(4f)), tileCorner)
        drawRoundRect(palette.Surface, Offset(x(25.5f), x(10.5f)), Size(x(5f), x(7f)), tileCorner)
        drawRoundRect(
            palette.Divider,
            Offset(x(25.5f), x(10.5f)),
            Size(x(5f), x(7f)),
            tileCorner,
            style = Stroke(width = max(1f, x(0.7f))),
        )
    }
}
