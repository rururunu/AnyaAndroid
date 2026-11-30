package ai.anya.companion.core.data.repository

import ai.anya.companion.core.domain.download.PhoneTaskActivity
import ai.anya.companion.core.domain.download.SessionTaskStatus
import ai.anya.companion.core.model.session.AgentRunState
import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatMode
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.RemoteTaskStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** All sessions contribute UI state. Only a local send acknowledgement may claim a notification. */
internal class PhoneTaskTracker(
    private val ownershipChanged: (String, String?, Long) -> Unit = { _, _, _ -> },
    private val publish: (String, String, PhoneTaskActivity?, Long) -> Unit,
) {
    internal class Send(val session: String) {
        val sentAt = System.currentTimeMillis()
        var latestStarted: String? = null
        val terminalIds = mutableSetOf<String>()
        var waiting = false
    }

    private class Turn(val message: String, var startedAt: Long) {
        var phase = PhoneTaskActivity.Running
        var owned = false
        val tools = mutableMapOf<String, PhoneTaskActivity>()
    }

    private val pending = mutableSetOf<Send>()
    private val turns = mutableMapOf<String, Turn>()
    private val revisions = mutableMapOf<String, Long>()
    private val mutablePhases = MutableStateFlow(emptyMap<String, SessionTaskStatus>())
    val phases = mutablePhases.asStateFlow()

    @Synchronized
    fun begin(session: String, mode: ChatMode?): Send? = when (mode) {
        ChatMode.Agent, ChatMode.Plan, ChatMode.Image -> Send(session).also(pending::add)
        else -> null
    }

    @Synchronized
    fun acknowledged(send: Send?, message: String?) {
        if (send == null || !pending.remove(send) || message.isNullOrBlank()) return
        if (message in send.terminalIds || (send.latestStarted != null && send.latestStarted != message)) return
        val turn = turn(send.session, message, send.sentAt)
        if (send.waiting) setPhase(send.session, turn, PhoneTaskActivity.Waiting)
        if (!turn.owned) {
            turn.owned = true
            ownershipChanged(send.session, message, turn.startedAt)
            publish(send.session, message, turn.phase, turn.startedAt)
        }
    }

    @Synchronized
    fun started(session: String, message: String, timestamp: Long = 0L) {
        for (send in pending) if (send.session == session && send.latestStarted != message) {
            send.latestStarted = message
            send.waiting = false
        }
        turn(session, message, timestamp)
    }

    private fun turn(session: String, message: String, timestamp: Long): Turn {
        val prior = turns[session]
        if (prior?.message == message) return prior
        if (prior != null) end(session, prior.message)
        return Turn(message, timestamp.takeIf { it > 0 } ?: System.currentTimeMillis()).also {
            turns[session] = it
            mutablePhases.value = mutablePhases.value + (session to SessionTaskStatus(message, it.phase, it.startedAt))
        }
    }

    @Synchronized
    fun status(session: String, state: AgentRunState) {
        val waiting = state == AgentRunState.WaitingApproval || state == AgentRunState.WaitingAskUser
        val terminal = state == AgentRunState.Idle || state == AgentRunState.Error
        for (send in pending) {
            if (send.session != session) continue
            send.waiting = waiting
            if (terminal) send.latestStarted?.let(send.terminalIds::add)
        }
        val current = turns[session] ?: return
        when {
            terminal -> end(session, current.message)
            waiting -> setPhase(session, current, PhoneTaskActivity.Waiting)
            current.phase == PhoneTaskActivity.Waiting || current.phase == PhoneTaskActivity.Reconnecting ->
                setPhase(session, current, current.tools.values.lastOrNull() ?: PhoneTaskActivity.Running)
        }
    }

    @Synchronized
    fun output(session: String, message: String, thinking: Boolean) {
        val current = turns[session] ?: return
        if (current.message != message || current.tools.isNotEmpty() || current.phase == PhoneTaskActivity.Waiting) return
        setPhase(session, current, if (thinking) PhoneTaskActivity.Thinking else PhoneTaskActivity.Running)
    }

    @Synchronized
    fun tool(session: String, message: String, id: String, kind: String, name: String, finished: Boolean) {
        val current = turns[session] ?: return
        if (current.message != message) return
        if (finished) {
            if (current.tools.remove(id) == null) return
        } else {
            val read = kind == "read" || name in readingTools
            current.tools[id] = if (read) PhoneTaskActivity.Reading else PhoneTaskActivity.UsingTool
        }
        if (current.phase != PhoneTaskActivity.Waiting) {
            setPhase(session, current, current.tools.values.lastOrNull() ?: PhoneTaskActivity.Running)
        }
    }

    @Synchronized
    fun authoritative(session: String, status: RemoteTaskStatus, renewLease: Boolean = false): Boolean {
        if (status.revision < (revisions[session] ?: 0L)) return false
        revisions[session] = status.revision
        val id = status.messageId
        if (status.phase == "idle") {
            val current = turns[session]
            if (id != null) end(session, id)
            else if (current != null) end(session, current.message)
            return true
        }
        if (id.isNullOrBlank()) return false
        val phase = when (status.phase) {
            "running" -> PhoneTaskActivity.Running
            "thinking" -> PhoneTaskActivity.Thinking
            "reading" -> PhoneTaskActivity.Reading
            "usingTool" -> PhoneTaskActivity.UsingTool
            "waiting" -> PhoneTaskActivity.Waiting
            else -> return false
        }
        started(session, id, status.startedAtEpochMs ?: 0L)
        val current = turns.getValue(session)
        val started = status.startedAtEpochMs
        val corrected = started != null && started > 0L && current.startedAt != started
        if (corrected) {
            current.startedAt = requireNotNull(started)
            mutablePhases.value = mutablePhases.value + (session to SessionTaskStatus(id, current.phase, current.startedAt))
            if (current.owned) ownershipChanged(session, id, current.startedAt)
        }
        current.tools.clear()
        for (send in pending) if (send.session == session) send.waiting = phase == PhoneTaskActivity.Waiting
        if ((renewLease || corrected) && current.owned && phase == current.phase) publish(session, id, phase, current.startedAt)
        setPhase(session, current, phase)
        return true
    }

    @Synchronized
    fun newConnection() { revisions.clear() }

    /** A saved id is only claimed after the new socket has confirmed that exact turn. */
    @Synchronized
    fun restoreOwnership(session: String, message: String) {
        val turn = turns[session] ?: return
        if (turn.message != message || turn.owned) return
        turn.owned = true
        publish(session, message, turn.phase, turn.startedAt)
    }

    @Synchronized
    fun renew(session: String) {
        val turn = turns[session] ?: return
        if (turn.owned && turn.phase != PhoneTaskActivity.Reconnecting) publish(session, turn.message, turn.phase, turn.startedAt)
    }

    @Synchronized
    fun offline() {
        for ((session, current) in turns) {
            current.tools.clear()
            setPhase(session, current, PhoneTaskActivity.Reconnecting)
        }
    }

    @Synchronized
    fun end(session: String, message: String, allowWaiting: Boolean = false) {
        for (send in pending) {
            if (send.session == session && !(allowWaiting && send.waiting)) send.terminalIds.add(message)
        }
        val current = turns[session] ?: return
        if (current.message != message || (allowWaiting && current.phase == PhoneTaskActivity.Waiting)) return
        turns.remove(session)
        mutablePhases.value = mutablePhases.value - session
        if (current.owned) {
            ownershipChanged(session, null, current.startedAt)
            publish(session, message, null, current.startedAt)
        }
    }

    @Synchronized
    fun activeMessages(): Map<String, String> = turns.mapValues { it.value.message }

    @Synchronized
    fun reconcile(session: String, message: String, state: AgentRunState?, history: List<ChatMessage>?) {
        if (turns[session]?.message != message) return
        val last = history?.lastOrNull { it.role == ChatRole.Assistant }
        val waiting = state == AgentRunState.WaitingApproval || state == AgentRunState.WaitingAskUser
        if (state == null || state == AgentRunState.Idle || state == AgentRunState.Error ||
            (last != null && (last.id != message || last.status == MessageStatus.Cancelled ||
                last.status == MessageStatus.Error || (last.status == MessageStatus.Complete && !waiting)))
        ) end(session, message)
        else status(session, state)
    }

    @Synchronized
    fun clear() {
        pending.clear()
        revisions.clear()
        for ((session, current) in turns) {
            if (current.owned) publish(session, current.message, null, current.startedAt)
        }
        turns.clear()
        mutablePhases.value = emptyMap()
    }

    private fun setPhase(session: String, turn: Turn, phase: PhoneTaskActivity) {
        if (turn.phase == phase) return
        turn.phase = phase
        mutablePhases.value = mutablePhases.value + (session to SessionTaskStatus(turn.message, phase, turn.startedAt))
        if (turn.owned) publish(session, turn.message, phase, turn.startedAt)
    }

    private companion object {
        val readingTools = setOf("read", "read_file", "list_folder", "list_directory", "find_files",
            "search_files", "list_symbols", "fetch_url", "read_chat", "read_shell_output", "get_context", "get_workspace")
    }
}
