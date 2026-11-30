package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.AgentRunState

/** Old gateways hide the scheduler's trigger message in chat.started. Manual replies still include it. */
internal class ScheduledTurnNotifications {
    private val legacyTurns = mutableMapOf<String, String>()

    @Synchronized
    fun started(session: String, message: String, hiddenTrigger: Boolean) {
        if (!session.startsWith("session-task-") || "-sub-" in session) return
        if (hiddenTrigger) legacyTurns[session] = message else legacyTurns.remove(session)
    }

    @Synchronized
    fun finished(session: String, message: String, origin: String?, state: AgentRunState?, content: String): Boolean {
        if (legacyTurns[session] != message) return false
        legacyTurns.remove(session)
        return (origin == null || origin == "desktop") && content.isNotBlank() &&
            state != AgentRunState.WaitingAskUser && state != AgentRunState.WaitingApproval && state != AgentRunState.Error
    }

    @Synchronized
    fun clear() = legacyTurns.clear()
}
