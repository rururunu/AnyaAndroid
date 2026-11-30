package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.AgentRunState
import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.ChatRole
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.WorkTimelineItem

internal fun ChatMessage.withPublicProgress(progressId: String?, note: String): ChatMessage {
    if (!isLive) return this
    val tail = workTimeline.lastOrNull() as? WorkTimelineItem.Progress
    if (progressId == null && tail?.content == note) return this
    val id = progressId?.takeIf { it.isNotBlank() } ?: "${this.id}-progress-${workTimeline.size}"
    if (workTimeline.any { it is WorkTimelineItem.Progress && it.id == id }) return this
    return copy(workTimeline = workTimeline + WorkTimelineItem.Progress(id, note))
}

/** Keep live notes that this history response could not yet describe, between their neighbours. */
internal fun mergePublicProgress(
    remote: ChatMessage,
    local: ChatMessage,
    atRequest: ChatMessage?,
    includesProgress: Boolean,
): ChatMessage {
    val baseline = atRequest?.workTimeline.orEmpty()
    val notes = local.workTimeline.filterIsInstance<WorkTimelineItem.Progress>()
    val candidates = if (includesProgress) notes.filter { it !in baseline } else notes
    if (candidates.isEmpty()) return remote
    if (remote.workTimeline.isEmpty()) return remote.copy(workTimeline = local.workTimeline)
    val items = remote.workTimeline.toMutableList()
    fun matches(a: WorkTimelineItem, b: WorkTimelineItem): Boolean = when {
        a is WorkTimelineItem.Tool && b is WorkTimelineItem.Tool -> a.toolActivityId == b.toolActivityId
        a is WorkTimelineItem.Content && b is WorkTimelineItem.Content ->
            a.id == b.id || (a.content.isNotEmpty() && (a.content.startsWith(b.content) || b.content.startsWith(a.content)))
        else -> a == b || (a::class == b::class && a.id == b.id)
    }
    var cursor = 0
    for ((index, item) in local.workTimeline.withIndex()) {
        val matched = (cursor until items.size).firstOrNull { matches(item, items[it]) }
        if (matched != null) {
            cursor = matched + 1
        } else if (item is WorkTimelineItem.Progress && item in candidates &&
            items.none { it is WorkTimelineItem.Progress && it.id == item.id }
        ) {
            val next = local.workTimeline.asSequence().drop(index + 1).mapNotNull { neighbour ->
                (cursor until items.size).firstOrNull { matches(neighbour, items[it]) }
            }.firstOrNull()
            val position = next ?: items.size
            items.add(position, item)
            cursor = position + 1
        }
    }
    return if (items == remote.workTimeline) remote else remote.copy(workTimeline = items)
}

internal fun completeAssistantMessage(
    messages: List<ChatMessage>,
    sessionId: String,
    messageId: String,
    content: String,
    reasoning: String?,
    completedAtEpochMs: Long,
): List<ChatMessage> {
    val index = messages.indexOfFirst { it.id == messageId }
    if (index < 0) {
        val reply = ChatMessage(
            id = messageId, sessionId = sessionId, role = ChatRole.Assistant,
            content = content, reasoning = reasoning, status = MessageStatus.Complete,
            createdAtEpochMs = completedAtEpochMs, completedAtEpochMs = completedAtEpochMs,
        )
        return (messages + reply).sortedBy { it.createdAtEpochMs }
    }
    val old = messages[index]
    val reply = old.copy(
        content = content,
        reasoning = reasoning ?: old.reasoning,
        status = MessageStatus.Complete,
        completedAtEpochMs = completedAtEpochMs,
        activityStatus = null,
        toolActivities = old.toolActivities.map { activity ->
            if (activity.status == "running") activity.copy(status = if (activity.success) "done" else "error")
            else activity
        },
    )
    return messages.toMutableList().apply { this[index] = reply }
}

internal fun reconcileSentMessage(
    current: List<ChatMessage>,
    optimistic: ChatMessage,
    serverId: String?,
): List<ChatMessage> {
    if (current.none { it.id == optimistic.id }) return current
    val messages = current.filterNot { it.id == optimistic.id }
    if (serverId == null || messages.any { it.id == serverId }) return messages
    val confirmed = optimistic.copy(id = serverId, status = MessageStatus.Complete)
    return (messages + confirmed).sortedBy { it.createdAtEpochMs }
}

/** An older page adds missing messages; live and already-expanded rows take precedence. */
internal fun mergeOlderPage(current: List<ChatMessage>, page: List<ChatMessage>): List<ChatMessage> {
    val loadedIds = current.mapTo(HashSet()) { it.id }
    return (page.filter { loadedIds.add(it.id) } + current).sortedBy { it.createdAtEpochMs }
}

/** Apply changes to the exact saved snapshot used for the request, independently of live events. */
internal fun applyHistoryDelta(
    saved: List<ChatMessage>,
    changes: List<ChatMessage>,
    removed: Set<String>,
): List<ChatMessage> {
    if (changes.isEmpty() && removed.isEmpty()) return saved
    val rows = saved.associateByTo(LinkedHashMap()) { it.id }
    removed.forEach(rows::remove)
    for (change in changes) rows[change.id] = change
    return rows.values.sortedBy { it.createdAtEpochMs }
}

private val ChatMessage.isLive: Boolean
    get() = status == MessageStatus.Pending || status == MessageStatus.Streaming

internal fun mergeHistory(
    local: List<ChatMessage>,
    incoming: List<ChatMessage>,
    runState: AgentRunState?,
    atRequest: Map<String, ChatMessage>,
    includesProgress: Boolean = true,
): List<ChatMessage> {
    val localById = local.associateBy { it.id }
    val merged = incoming.map { incomingRow ->
        val prev = localById[incomingRow.id] ?: return@map incomingRow
        val baseline = atRequest[prev.id]
        if (incomingRow.isLive && prev.streamAttempt != (baseline?.streamAttempt ?: 0)) return@map prev
        val remote = mergePublicProgress(incomingRow, prev, baseline, includesProgress)
        if (remote.isLive && !prev.isLive &&
            (prev.completedAtEpochMs != null || prev != atRequest[remote.id])
        ) return@map prev
        if (remote.historyRevision != null && remote.historyRevision != prev.historyRevision && !remote.isLive) {
            return@map remote
        }
        mergeRemoteMessage(prev, remote, includesProgress)
    }
    val incomingIds = incoming.mapTo(HashSet()) { it.id }
    val stillRunning = runState == AgentRunState.Streaming ||
        runState == AgentRunState.WaitingApproval ||
        runState == AgentRunState.WaitingAskUser
    val extras = local.filter { message ->
        val changedDuringRequest = message != atRequest[message.id]
        val pendingSend = message.role == ChatRole.User && message.status == MessageStatus.Pending
        val activeReply = stillRunning && message.role == ChatRole.Assistant && message.isLive
        message.id !in incomingIds && (changedDuringRequest || pendingSend || activeReply)
    }
    return (merged + extras).sortedBy { it.createdAtEpochMs }
}

private fun mergeRemoteMessage(local: ChatMessage, incoming: ChatMessage, includesProgress: Boolean): ChatMessage {
    val incomingLive = incoming.isLive
    val content = if (incomingLive) {
        if (local.content.length > incoming.content.length) local.content else incoming.content
    } else {
        incoming.content.ifBlank { local.content }
    }
    val localReasoning = local.reasoning.orEmpty()
    val incomingReasoning = incoming.reasoning.orEmpty()
    val reasoning = if (incomingLive) {
        when {
            localReasoning.length > incomingReasoning.length -> local.reasoning
            incomingReasoning.isNotBlank() -> incoming.reasoning
            else -> local.reasoning
        }
    } else {
        incoming.reasoning?.takeIf { it.isNotBlank() } ?: local.reasoning
    }
    return incoming.copy(
        content = content,
        reasoning = reasoning,
        toolActivities = incoming.toolActivities.ifEmpty { local.toolActivities },
        codeChanges = incoming.codeChanges.ifEmpty { local.codeChanges },
        planTasks = incoming.planTasks.ifEmpty { local.planTasks },
        sharedFiles = incoming.sharedFiles.ifEmpty { local.sharedFiles },
        sharedUrls = incoming.sharedUrls.ifEmpty { local.sharedUrls },
        // Older desktops omit the timeline; keep the order we observed live.
        workTimeline = if (includesProgress) incoming.workTimeline else incoming.workTimeline.ifEmpty { local.workTimeline },
        streamAttempt = local.streamAttempt,
        completedAtEpochMs = incoming.completedAtEpochMs ?: local.completedAtEpochMs,
        estimatedTokens = incoming.estimatedTokens ?: local.estimatedTokens,
        activityStatus = if (incomingLive) local.activityStatus else null,
        createdAtEpochMs = if (incoming.createdAtEpochMs > 0L) {
            incoming.createdAtEpochMs
        } else {
            local.createdAtEpochMs
        },
    )
}
