package com.drrestore.app.ui.shell

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.drrestore.app.ui.theme.DrMotion
import com.drrestore.app.ui.theme.MonoStyle
import com.drrestore.app.ui.theme.drPalette
import com.drrestore.app.ui.theme.rememberReduceMotion

/**
 * The frame both tabs live in: wordmark, build tag, device tag, and one segmented control.
 *
 * The two tabs are peers, not a hierarchy, so they are one control with a sliding fill rather than a
 * Material tab strip. Content crossfades between tabs — a slide would fight the staggered entrance of
 * the screen that is arriving — and the crossfade collapses to a snap when the system asks for no
 * animation.
 */
@Composable
fun DrRestoreShell(
    versionTag: String,
    deviceTag: String,
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit,
) {
    val palette = drPalette
    val reduceMotion = rememberReduceMotion()
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(palette.canvas),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(
                        Brush.linearGradient(
                            listOf(palette.heroStart, palette.heroEnd),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "DR",
                    style = MonoStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    color = Color.White,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "DR-RESTORE",
                    style = MaterialTheme.typography.labelLarge.copy(letterSpacing = 1.6.sp),
                )
                Text(
                    versionTag,
                    style = MonoStyle.copy(fontSize = 10.5.sp),
                    color = palette.muted,
                )
            }
            Text(
                text = deviceTag,
                style = MonoStyle.copy(fontSize = 10.5.sp),
                color = palette.muted,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.inset)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            shape = CircleShape,
            color = palette.surface,
            border = BorderStroke(1.dp, palette.hairline),
        ) {
            Row(
                modifier = Modifier.padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                tabs.forEachIndexed { index, label ->
                    val selected = index == selectedIndex
                    val fill by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                        animationSpec = if (reduceMotion) tween(0) else DrMotion.effects(),
                        label = "tab-fill-$index",
                    )
                    val textColor by animateColorAsState(
                        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else palette.muted,
                        animationSpec = if (reduceMotion) tween(0) else DrMotion.effects(),
                        label = "tab-ink-$index",
                    )
                    val scale by animateFloatAsState(
                        targetValue = if (selected) 1f else 0.97f,
                        animationSpec = if (reduceMotion) tween(0) else DrMotion.spatialFast(),
                        label = "tab-scale-$index",
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer { scaleX = scale; scaleY = scale }
                            .clip(CircleShape)
                            .background(fill)
                            .clickable { onSelect(index) }
                            .padding(vertical = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            color = textColor,
                        )
                    }
                }
            }
        }

        val crossfadeSpec = if (reduceMotion) tween<Float>(0) else tween<Float>(240)
        Crossfade(
            targetState = selectedIndex,
            animationSpec = crossfadeSpec,
            label = "tab-content",
            modifier = Modifier.weight(1f),
        ) { tab ->
            content(tab)
        }
    }
}
