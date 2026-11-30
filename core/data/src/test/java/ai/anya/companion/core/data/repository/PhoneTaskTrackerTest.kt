package ai.anya.companion.core.data.repository

import ai.anya.companion.core.domain.download.PhoneTaskActivity
import ai.anya.companion.core.model.session.AgentRunState
import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatMode
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.RemoteTaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTaskTrackerTest {
    private val updates = mutableListOf<Pair<String, PhoneTaskActivity?>>()
    private val tracker = PhoneTaskTracker { _, id, state, _ -> updates.add(id to state) }
    private val running = PhoneTaskActivity.Running
    private val waiting = PhoneTaskActivity.Waiting

    @Test fun onlyConfirmedEligibleSendsCreateActivities() {
        for (mode in listOf(null, ChatMode.Ask)) tracker.acknowledged(tracker.begin("s", mode), "ignored")
        tracker.acknowledged(tracker.begin("s", ChatMode.Agent), null)
        tracker.started("s", "desktop")
        tracker.status("s", AgentRunState.Streaming)
        assertTrue(updates.isEmpty())
        for (mode in listOf(ChatMode.Agent, ChatMode.Plan, ChatMode.Image)) {
            tracker.acknowledged(tracker.begin(mode.name, mode), mode.name)
        }
        assertEquals(listOf("Agent" to running, "Plan" to running, "Image" to running), updates)
    }

    @Test fun completionBeforeAcknowledgementDoesNotReopenCard() {
        val send = tracker.begin("s", ChatMode.Agent)
        tracker.end("s", "reply")
        tracker.acknowledged(send, "reply")
        assertTrue(updates.isEmpty())
    }

    @Test fun planGatedReplyStaysWaitingAcrossFinishAndReplay() {
        val send = tracker.begin("s", ChatMode.Plan)
        tracker.started("s", "plan")
        tracker.status("s", AgentRunState.WaitingApproval)
        tracker.end("s", "plan", allowWaiting = true)
        tracker.acknowledged(send, "plan")
        tracker.status("s", AgentRunState.WaitingAskUser)
        tracker.end("s", "plan", allowWaiting = true)
        tracker.status("s", AgentRunState.Streaming)
        tracker.end("s", "plan")
        tracker.end("s", "plan")
        assertEquals(listOf("plan" to waiting, "plan" to running, "plan" to null), updates)
    }

    @Test fun switchingDesktopsAndSupersedingTurnsClearOwnership() {
        tracker.acknowledged(tracker.begin("s", ChatMode.Agent), "local")
        tracker.started("s", "remote")
        tracker.status("s", AgentRunState.WaitingApproval)
        val pending = tracker.begin("s", ChatMode.Image)
        tracker.clear()
        tracker.acknowledged(pending, "late")
        assertEquals(listOf("local" to running, "local" to null), updates)
    }

    @Test fun reconnectReconcilesAgainstTheExactTurn() {
        tracker.acknowledged(tracker.begin("s", ChatMode.Agent), "mine")
        val completed = ChatMessage("mine", "s", ChatRole.Assistant, "answer", status = MessageStatus.Complete)
        tracker.reconcile("s", "mine", AgentRunState.WaitingApproval, listOf(completed))
        tracker.reconcile("s", "mine", AgentRunState.Streaming, listOf(completed.copy(id = "other")))
        tracker.status("s", AgentRunState.Streaming)
        assertEquals(listOf("mine" to running, "mine" to waiting, "mine" to null), updates)
    }

    @Test fun remotePhasesReachWidgetsWithoutClaimingNotificationAndKeepElapsedTime() {
        tracker.authoritative("s", RemoteTaskStatus("thinking", "desktop", 10, revision = 5))
        tracker.authoritative("s", RemoteTaskStatus("reading", "desktop", 10, revision = 6))
        tracker.authoritative("s", RemoteTaskStatus("idle", revision = 4))
        assertEquals(PhoneTaskActivity.Reading, tracker.phases.value["s"]?.state)
        tracker.offline()
        assertEquals(PhoneTaskActivity.Reconnecting, tracker.phases.value["s"]?.state)
        tracker.newConnection()
        tracker.authoritative("s", RemoteTaskStatus("usingTool", "desktop", 10, revision = 1))
        assertEquals(10L, tracker.phases.value["s"]?.startedAtEpochMs)
        assertTrue(updates.isEmpty())
    }

    @Test fun restoredOwnedTurnCanRenewAndEndWithoutLiveFinish() {
        tracker.authoritative("s", RemoteTaskStatus("reading", "local", 12, revision = 1))
        tracker.restoreOwnership("s", "different")
        assertTrue(updates.isEmpty())
        tracker.restoreOwnership("s", "local")
        tracker.authoritative("s", RemoteTaskStatus("reading", "local", 12, revision = 1), renewLease = true)
        tracker.authoritative("s", RemoteTaskStatus("idle", revision = 2))
        assertEquals(listOf("local" to PhoneTaskActivity.Reading, "local" to PhoneTaskActivity.Reading, "local" to null), updates)
        assertTrue(tracker.phases.value.isEmpty())
    }

    @Test fun legacyConcurrentToolsAndRepeatedTokensDoNotResetStages() {
        tracker.started("s", "local", 12)
        tracker.acknowledged(tracker.begin("s", ChatMode.Agent), "local")
        tracker.output("s", "local", true)
        tracker.output("s", "local", true)
        tracker.tool("s", "local", "a", "", "read_file", false)
        tracker.tool("s", "local", "b", "", "edit", false)
        tracker.output("s", "stale", false)
        tracker.tool("s", "local", "b", "", "edit", true)
        tracker.tool("s", "local", "a", "", "read_file", true)
        assertEquals(listOf(running, PhoneTaskActivity.Thinking, PhoneTaskActivity.Reading,
            PhoneTaskActivity.UsingTool, PhoneTaskActivity.Reading, running), updates.map { it.second })
    }
}
