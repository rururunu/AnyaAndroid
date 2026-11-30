package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.AgentRunState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledTurnNotificationsTest {
    private val turns = ScheduledTurnNotifications()
    private val session = "session-task-morning"

    @Test fun oldGatewayNeedsObservedHiddenSchedulerTriggerAndOneFinalMessage() {
        turns.started(session, "run", true)
        assertFalse(turns.finished(session, "other", "desktop", AgentRunState.Idle, "text"))
        assertTrue(turns.finished(session, "run", "desktop", AgentRunState.Idle, "text"))
        assertFalse(turns.finished(session, "run", "desktop", AgentRunState.Idle, "text"))
    }

    @Test fun targetedScheduledCompletionOwnsNotificationOnNewGateways() {
        turns.started(session, "run", true)
        assertFalse(turns.finished(session, "run", "scheduled", AgentRunState.Idle, "text"))
        turns.started(session, "run2", true)
        assertFalse(turns.finished(session, "run2", "desktop", AgentRunState.WaitingApproval, "approve"))
    }

    @Test fun manualRepliesChildTurnsAndBlankFinalsAreSilent() {
        turns.started(session, "manual", false)
        assertFalse(turns.finished(session, "manual", "desktop", null, "manual"))
        val child = "$session-sub-agent"
        turns.started(child, "child", true)
        assertFalse(turns.finished(child, "child", "desktop", null, "result"))
        turns.started(session, "empty", true)
        assertFalse(turns.finished(session, "empty", "desktop", null, " "))
        turns.started(session, "old", true)
        turns.clear()
        assertFalse(turns.finished(session, "old", null, null, "old"))
    }
}
