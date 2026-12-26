package com.drrestore.app.ui.recovery

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.drrestore.app.domain.messages.MessagePlatform
import com.drrestore.app.domain.messages.MessageThread
import com.drrestore.app.domain.messages.MessageThreads
import com.drrestore.app.domain.messages.RecoveredMessage
import com.drrestore.app.ui.format.MessageTime

/**
 * Recovered messages, grouped into the conversations they came from.
 *
 * The browser is stateless on purpose: [expanded] and [onToggle] come from the screen, so the same
 * composable is used by the device test and nothing inside it decides what a user is allowed to see.
 * A thread is collapsed until tapped, because 40 recovered rows dumped as a flat list is unreadable
 * and hides the fact that they belong to 20 different chats.
 */
@Composable
internal fun MessageBrowser(
    threads: List<MessageThread>,
    expanded: Set<String>,
    onToggle: (String) -> Unit,
    rowsPerThread: Int = MAX_THREAD_ROWS,
) {
    var currentPlatform: MessagePlatform? = null
    for (thread in threads) {
        if (thread.platform != currentPlatform) {
            currentPlatform = thread.platform
            Text(
                thread.platform.label(),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        val isOpen = thread.key in expanded
        ThreadHeader(thread, isOpen) { onToggle(thread.key) }
        if (isOpen) {
            thread.messages.take(rowsPerThread).forEach { message -> MessageRow(message) }
            if (thread.count > rowsPerThread) {
                Text(
                    "… ${thread.count - rowsPerThread} more in this chat",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun ThreadHeader(thread: MessageThread, expanded: Boolean, onClick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(if (expanded) "▾" else "▸", style = MaterialTheme.typography.bodyMedium)
            Column(modifier = Modifier.weight(1f)) {
                Text(thread.conversation, style = MaterialTheme.typography.bodyMedium)
                Text(
                    buildString {
                        append(messageCount(thread.count))
                        append(" · newest ").append(MessageTime.formatDay(thread.latestTimestampMs))
                        if (thread.undatedCount > 0) {
                            append(" · ").append(thread.undatedCount).append(" undated")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
internal fun MessageRow(message: RecoveredMessage) {
    Column(modifier = Modifier.padding(start = 24.dp, top = 2.dp, bottom = 2.dp)) {
        Text(message.body, style = MaterialTheme.typography.bodyMedium)
        Text(
            "${MessageTime.format(message.timestampMs)} · ${message.table} [${message.source.label()}]",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        HorizontalDivider()
    }
}

/** Threads shown for one conversation before it says "… N more". */
internal const val MAX_THREAD_ROWS = 40

/** Header text for the whole section, e.g. "Messages (40) · 20 chats". */
internal fun messagesHeading(count: Int, threads: List<MessageThread>): String =
    "Messages ($count) · ${MessageThreads.describe(threads)}"
