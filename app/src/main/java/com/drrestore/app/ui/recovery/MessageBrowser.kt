package com.drrestore.app.ui.recovery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.drrestore.app.domain.messages.MessagePlatform
import com.drrestore.app.domain.messages.MessageThread
import com.drrestore.app.domain.messages.MessageThreads
import com.drrestore.app.domain.messages.RecoveredMessage
import androidx.compose.ui.unit.IntSize
import com.drrestore.app.ui.components.MonoText
import com.drrestore.app.ui.components.PillTone
import com.drrestore.app.ui.components.StatusPill
import com.drrestore.app.ui.format.MessageTime
import com.drrestore.app.ui.theme.DrMotion
import com.drrestore.app.ui.theme.drPalette

/**
 * Chats first, messages second.
 *
 * The interesting fact about a recovered row is not the text — the raw text is elsewhere too — it is
 * that forty rows belong to twenty chats. So the browser opens with one row per chat and reveals the
 * individual messages only when asked, which is also what makes a 40-row recovery readable on a
 * phone. The platform group labels and the "… N more in this chat" cap are unchanged from Phase 2.
 */
@Composable
internal fun MessageBrowser(
    threads: List<MessageThread>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    rowsPerThread: Int = MAX_THREAD_ROWS,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        var currentPlatform: MessagePlatform? = null
        for (thread in threads) {
            if (thread.platform != currentPlatform) {
                currentPlatform = thread.platform
                Box(modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                    StatusPill(
                        text = thread.platform.label(),
                        tone = PillTone.NEUTRAL,
                    )
                }
            }
            val isOpen = thread.key in expanded
            ThreadHeader(thread, isOpen) { onToggle(thread.key) }
            AnimatedVisibility(
                visible = isOpen,
                enter = expandVertically(DrMotion.spatial<IntSize>()) + fadeIn(DrMotion.effectsShort<Float>()),
                exit = shrinkVertically(DrMotion.spatial<IntSize>()) + fadeOut(DrMotion.effectsShort<Float>()),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, top = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    thread.messages.take(rowsPerThread).forEach { message -> MessageRow(message) }
                    if (thread.count > rowsPerThread) {
                        Text(
                            "… ${thread.count - rowsPerThread} more in this chat",
                            style = MaterialTheme.typography.bodySmall,
                            color = drPalette.muted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadHeader(thread: MessageThread, expanded: Boolean, onClick: () -> Unit) {
    val palette = drPalette
    val chevron by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = DrMotion.spatialFast(),
        label = "chevron",
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = palette.inset,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(palette.mint),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = thread.conversation.trimStart('+').take(1).uppercase()
                        .ifBlank { "#" },
                    style = MaterialTheme.typography.titleSmall,
                    color = palette.onMint,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                MonoText(
                    text = thread.conversation,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    buildString {
                        append(messageCount(thread.count))
                        append(" · newest ").append(MessageTime.formatDay(thread.latestTimestampMs))
                        if (thread.undatedCount > 0) {
                            append(" · ").append(thread.undatedCount).append(" undated")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.muted,
                )
            }
            Text(
                text = "▸",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.muted,
                modifier = Modifier.graphicsLayer { rotationZ = chevron },
            )
        }
    }
}

@Composable
internal fun MessageRow(message: RecoveredMessage) {
    val palette = drPalette
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = palette.surface,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(message.body, style = MaterialTheme.typography.bodyMedium)
            MonoText(
                text = "${MessageTime.format(message.timestampMs)} · ${message.table} " +
                    "[${message.source.label()}]",
            )
        }
    }
}

/** Threads shown for one conversation before it says "… N more". */
internal const val MAX_THREAD_ROWS = 40

/** Header text for the whole section, e.g. "Messages (40) · 20 chats". */
internal fun messagesHeading(count: Int, threads: List<MessageThread>): String =
    "Messages ($count) · ${MessageThreads.describe(threads)}"
