package ai.anya.companion.feature.chat

import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.WorkTimelineItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyTextTest {
    private val preamble = WorkTimelineItem.Content("start", "Checking files.")
    private val tool = WorkTimelineItem.Tool("run", "tool")
    private val answer = WorkTimelineItem.Content("end", "Updated the file.")
    private val turn = ChatMessage(
        id = "a", sessionId = "s", role = ChatRole.Assistant,
        content = preamble.content + answer.content, workTimeline = listOf(preamble, tool, answer),
    )

    @Test fun aSpokenUpdateIsVisibleBeforeAndDuringTheToolCall() {
        for (status in listOf(MessageStatus.Pending, MessageStatus.Streaming)) {
            for (items in listOf(emptyList(), listOf(preamble), listOf(preamble, tool))) {
                assertEquals(preamble.content, replyText(turn.copy(status = status, content = preamble.content, workTimeline = items)))
            }
        }
    }

    @Test fun accumulatedAndStandaloneFinalsFollowTheEarlierPublicUpdateOnce() {
        val expected = preamble.content + "\n\n" + answer.content
        assertEquals(expected, replyText(turn))
        assertEquals(expected, replyText(turn.copy(content = answer.content)))
        assertEquals(expected, replyText(turn.copy(content = "")))
        assertEquals("Old reply", replyText(turn.copy(content = "Old reply", workTimeline = emptyList())))
    }

    @Test fun onlyExplicitProgressAndPublicContentAreVisibleInTimelineOrder() {
        val progress = WorkTimelineItem.Progress("p", "Checking survey years.")
        val hidden = WorkTimelineItem.Reasoning("r", "private reasoning")
        val items = listOf(preamble, tool, hidden, progress, answer)
        assertEquals("Checking files.\n\nChecking survey years.\n\nUpdated the file.",
            replyText(turn.copy(workTimeline = items, reasoning = hidden.content)))
        assertEquals(progress.content, replyText(turn.copy(content = "", status = MessageStatus.Streaming,
            workTimeline = listOf(hidden, progress, tool))))
        assertEquals("", replyText(turn.copy(content = "", workTimeline = listOf(hidden, tool))))
    }

    @Test fun finalTextCanCompleteAPartialStreamAfterATool() {
        val partial = WorkTimelineItem.Content("tail", "Updated the")
        assertEquals("Checking files.\n\nUpdated the file.",
            replyText(turn.copy(content = "Updated the file.", workTimeline = listOf(preamble, tool, partial))))
    }
}
