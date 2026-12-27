package com.drrestore.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import com.drrestore.app.ui.theme.DrMotion
import com.drrestore.app.ui.theme.MonoStyle
import com.drrestore.app.ui.theme.drPalette
import com.drrestore.app.ui.theme.rememberReduceMotion
import kotlinx.coroutines.delay

/** Toned chips are the app's vocabulary for state; nothing else may use these colours. */
enum class PillTone { MINT, AMBER, LIME, NEUTRAL, DANGER }

/**
 * Sections appear one after another instead of all at once.
 *
 * The content is composed from the first frame and only its alpha and offset animate: gating
 * composition on the animation would mean the Compose tests (and TalkBack) could look at a screen
 * where a section does not exist yet, which is a worse trade than a slightly earlier layout pass.
 * When the system animator scale is 0 the stagger is skipped and everything is simply there.
 */
@Composable
fun StaggeredEntrance(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val reduceMotion = rememberReduceMotion()
    var shown by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            delay(index * DrMotion.STAGGER_MS)
            shown = true
        }
    }
    val alpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = if (reduceMotion) tween(0) else tween(DrMotion.ENTER_MS),
        label = "entrance-alpha-$index",
    )
    val rise by animateFloatAsState(
        targetValue = if (shown) 0f else 18f,
        animationSpec = if (reduceMotion) tween(0) else DrMotion.spatial(),
        label = "entrance-rise-$index",
    )
    Box(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            translationY = rise
        },
    ) {
        content()
    }
}

/** The standard surface: one radius, one hairline, one shadow — the app never invents a new card. */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = drPalette
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = palette.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, palette.hairline),
        shadowElevation = if (palette.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            title?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
            content()
        }
    }
}

/** A gradient panel for the one thing on the screen that is an action, not information. */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = drPalette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(
                Brush.linearGradient(
                    colors = listOf(palette.heroStart, palette.heroEnd),
                    start = Offset.Zero,
                    end = Offset.Infinite,
                ),
            )
            .padding(18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

/** Tone → (background, ink). One table, so a new pill can never invent a shade. */
@Composable
internal fun toneColors(tone: PillTone): Pair<Color, Color> {
    val palette = drPalette
    return when (tone) {
        PillTone.MINT -> palette.mint to palette.onMint
        PillTone.AMBER -> palette.amber to palette.onAmber
        PillTone.LIME -> palette.lime to palette.onLime
        PillTone.DANGER -> palette.danger.copy(alpha = 0.14f) to palette.danger
        PillTone.NEUTRAL -> palette.inset to palette.muted
    }
}

@Composable
fun StatusPill(
    text: String,
    tone: PillTone,
    modifier: Modifier = Modifier,
    trailingGlyph: String? = null,
) {
    val (background, ink) = toneColors(tone)
    // A circle clips the corners of a wrapped sentence, so a long label gets a rounded rectangle.
    val shape = if (text.length > 22) MaterialTheme.shapes.small else CircleShape
    Row(
        modifier = modifier
            .clip(shape)
            .background(background)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = ink,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f, fill = false),
        )
        trailingGlyph?.let {
            Text(it, style = MaterialTheme.typography.titleSmall, color = ink)
        }
    }
}

/**
 * A fact that needs more than a pill: a short verdict, then the raw snapshot underneath in monospace.
 *
 * Used for the access strip, where the honest thing to show is the OS's own answer
 * (`sdk=34, all-files=granted, …`) and not a paraphrase that could drift from it.
 */
@Composable
fun StatusBanner(
    label: String,
    detail: String,
    tone: PillTone,
    modifier: Modifier = Modifier,
    trailingGlyph: String? = null,
) {
    val (background, ink) = toneColors(tone)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    color = ink,
                    modifier = Modifier.weight(1f),
                )
                trailingGlyph?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = ink) }
            }
            Text(
                text = detail,
                style = MonoStyle.copy(fontSize = 11.5.sp, lineHeight = 16.sp),
                color = ink.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
fun MetaChip(text: String, modifier: Modifier = Modifier) {
    val palette = drPalette
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = palette.muted,
        modifier = modifier
            .clip(CircleShape)
            .background(palette.inset)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

/** Evidence chips are outlined, not filled: a source label must never look like a count. */
@Composable
fun EvidenceChip(text: String, modifier: Modifier = Modifier) {
    val palette = drPalette
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, palette.lime, RoundedCornerShape(9.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = palette.lime)
    }
}

/**
 * A number with a label. The number counts up the first time it appears, because a scan that found
 * something should feel like it found something — but the value is always the measured one, and the
 * animation ends exactly on it.
 */
@Composable
fun StatTile(
    value: Int?,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val palette = drPalette
    val reduceMotion = rememberReduceMotion()
    val target = value ?: 0
    val animated by animateFloatAsState(
        targetValue = target.toFloat(),
        animationSpec = if (reduceMotion) tween(0) else DrMotion.spatial(),
        label = "stat-$label",
        visibilityThreshold = 0.01f,
    )
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
        shadowElevation = if (palette.isDark) 0.dp else 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(18.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Text(
                text = if (value == null) "—" else animated.toInt().toString(),
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = palette.muted,
            )
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: String? = null) {
    val palette = drPalette
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        trailing?.let {
            MetaChip(it)
        }
    }
}

/**
 * The scan ring. `progress` null means "working": the arc then spins on an infinite transition, which
 * Compose's test framework explicitly exempts from idleness.
 */
@Composable
fun ProgressRing(
    progress: Float?,
    size: Dp = 62.dp,
    strokeWidth: Dp = 5.dp,
    trackColor: Color = Color.White.copy(alpha = 0.22f),
    ringColor: Color = Color.White,
    label: String? = null,
) {
    val reduceMotion = rememberReduceMotion()
    val spin = rememberInfiniteTransition(label = "ring")
    val rotation by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ring-rotation",
    )
    val swept by animateFloatAsState(
        targetValue = (progress ?: 0.72f).coerceIn(0f, 1f),
        animationSpec = if (reduceMotion) tween(0) else DrMotion.spatial(),
        label = "ring-progress",
    )
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(size)) {
        Canvas(modifier = Modifier.size(size)) {
            val stroke = strokeWidth.toPx()
            val inset = stroke / 2
            val arcSize = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            val start = if (progress == null) rotation else -90f
            drawArc(
                color = ringColor,
                startAngle = start,
                sweepAngle = if (progress == null) 90f else 360f * swept,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
        label?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.titleSmall,
                color = ringColor,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun PrimaryGradientButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onHero: Boolean = false,
) {
    val palette = drPalette
    val pressed = rememberReduceMotion()
    val alpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.45f,
        animationSpec = if (pressed) tween(0) else DrMotion.effects(),
        label = "button-alpha",
    )
    Box(
        modifier = modifier
            .graphicsLayer { this.alpha = alpha }
            .clip(MaterialTheme.shapes.medium)
            .background(
                if (onHero) Brush.linearGradient(listOf(Color.White, Color.White))
                else Brush.linearGradient(
                    listOf(palette.heroStart, palette.heroEnd),
                    start = Offset.Zero,
                    end = Offset.Infinite,
                ),
            ),
    ) {
        val ink = if (onHero) palette.heroEnd else Color.White
        Button(
            onClick = onClick,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color.Transparent,
                contentColor = ink,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = ink,
            ),
            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val palette = drPalette
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, palette.hairline),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = modifier,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun EmptyStateCard(
    title: String,
    hint: String,
    modifier: Modifier = Modifier,
) {
    val palette = drPalette
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = palette.muted)
        }
    }
}

@Composable
fun MonoText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = drPalette.muted,
    maxLines: Int = Int.MAX_VALUE,
) {
    Text(
        text = text,
        style = MonoStyle.copy(fontSize = 12.sp),
        color = color,
        maxLines = maxLines,
        modifier = modifier,
    )
}

@Composable
fun DrDivider(modifier: Modifier = Modifier) {
    val palette = drPalette
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.hairline),
    )
}
