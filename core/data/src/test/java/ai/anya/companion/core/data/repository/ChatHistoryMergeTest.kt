package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.WorkTimelineItem
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatHistoryMergeTest {
    @Test fun progressDuringHistoryRequestIsInsertedOnceBeforeFollowingContent() {
        val before = reply.copy(status = MessageStatus.Streaming, workTimeline = listOf(WorkTimelineItem.Tool("t", "tool")))
        val live = before.withPublicProgress("p", "Reading").copy(
            workTimeline = before.withPublicProgress("p", "Reading").workTimeline + WorkTimelineItem.Content("local-text", "answer"),
        )
        val old = before.copy(workTimeline = before.workTimeline + WorkTimelineItem.Content("server-text", "answer"))
        val merged = mergePublicProgress(old, live, before, true)
        assertEquals(listOf("t", "p", "server-text"), merged.workTimeline.map { it.id })
        assertEquals(merged, mergePublicProgress(merged, live, before, true))
        assertEquals(live, live.withPublicProgress("p", "Reading"))
    }

    @Test fun legacyHistoryKeepsLiveNotesAndAuthoritativeHistoryCanRemoveThem() {
        val streaming = reply.copy(status = MessageStatus.Streaming)
        val local = streaming.withPublicProgress("p", "Testing")
        assertEquals(local.workTimeline, mergePublicProgress(reply, local, local, false).workTimeline)
        assertEquals(emptyList<WorkTimelineItem>(), mergePublicProgress(reply, local, local, true).workTimeline)
        val retried = streaming.copy(streamAttempt = 1)
        val stale = local.copy(historyRevision = "old")
        assertEquals(listOf(retried), mergeHistory(listOf(retried), listOf(stale), null, mapOf(local.id to local)))
    }
    private val pending = ChatMessage("local-1", "session", ChatRole.User, "hello", status = MessageStatus.Pending)
    private val user = pending.copy(id = "server-1", status = MessageStatus.Complete)
    private val reply = ChatMessage("reply", "session", ChatRole.Assistant, "done", createdAtEpochMs = 1)

    @Test fun deltaEditsDeletesAndAppendsAndCanBeReplayed() {
        val edited = user.copy(content = "", historyRevision = "edited")
        val added = reply.copy(id = "new")
        val changes = listOf(edited, added)
        val saved = listOf(user, reply)
        val synced = applyHistoryDelta(saved, changes, setOf(reply.id))
        assertEquals(listOf(edited, added), synced)
        assertEquals(synced, applyHistoryDelta(synced, changes, setOf(reply.id)))
        assertEquals(synced, mergeHistory(saved, synced, null, saved.associateBy { it.id }))
    }

    @Test fun emptySnapshotKeepsPendingSendAndSubsequentDesktopEvents() {
        val start = mapOf(pending.id to pending)
        assertEquals(listOf(pending), mergeHistory(listOf(pending), emptyList(), null, start))
        assertEquals(listOf(user, reply), mergeHistory(listOf(user, reply), emptyList(), null, start))
    }

    @Test fun olderSnapshotCannotReopenFinishedReply() {
        val streaming = reply.copy(status = MessageStatus.Streaming, content = "")
        val result = mergeHistory(listOf(reply), listOf(streaming), null, mapOf(streaming.id to streaming))
        assertEquals(listOf(reply), result)
    }

    @Test fun finishWithoutStartIsVisibleImmediatelyAndCannotBeReopenedByStaleHistory() {
        val rows = completeAssistantMessage(listOf(user), "session", "reply", "done", "why", 100)
        val completed = rows.last()
        assertEquals("done", completed.content)
        assertEquals(MessageStatus.Complete, completed.status)
        assertEquals(100L, completed.completedAtEpochMs)
        assertEquals(rows, completeAssistantMessage(rows, "session", "reply", "done", null, 100))
        val stale = completed.copy(content = "", status = MessageStatus.Streaming, completedAtEpochMs = null)
        assertEquals(rows, mergeHistory(rows, listOf(user, stale), null, rows.associateBy { it.id }))
    }

    @Test fun acknowledgedSendUsesDesktopIdWithOrWithoutBroadcast() {
        assertEquals(listOf(user), reconcileSentMessage(listOf(pending), pending, user.id))
        val echoed = user.copy(content = "desktop text")
        assertEquals(listOf(echoed), reconcileSentMessage(listOf(pending, echoed), pending, user.id))
    }

    @Test fun pagingBackKeepsLatestTurnAndAlreadyLoadedDetails() {
        val old = user.copy(id = "old", createdAtEpochMs = 0)
        val currentUser = user.copy(createdAtEpochMs = 1)
        val currentReply = reply.copy(createdAtEpochMs = 2)
        val page = listOf(old, currentUser.copy(content = "stale"))
        assertEquals(listOf(old, currentUser, currentReply), mergeOlderPage(listOf(currentUser, currentReply), page))
    }

    @Test fun failedSendRemovesOnlyItsOwnPlaceholder() {
        val second = pending.copy(id = "local-2")
        assertEquals(listOf(second), reconcileSentMessage(listOf(pending, second), pending, null))
    }
}
