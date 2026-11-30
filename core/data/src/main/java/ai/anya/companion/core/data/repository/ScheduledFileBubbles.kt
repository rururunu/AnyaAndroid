package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.*
import kotlinx.serialization.json.*
import java.util.UUID

private fun fileKey(path: String): String =
    if (path.startsWith("\\\\") || path.getOrNull(1) == ':') path.replace('\\', '/').lowercase() else path

private fun declaredFiles(message: ChatMessage): List<ChatSharedFile> {
    val files = linkedMapOf<String, ChatSharedFile>()
    for (tool in message.toolActivities) {
        if (tool.toolName != "present" || !tool.success || tool.status != "done" || tool.subagentId != null) continue
        val result = tool.result ?: continue
        val data = runCatching { Json.parseToJsonElement(result) as? JsonObject }.getOrNull() ?: continue
        if ((data["version"] as? JsonPrimitive)?.intOrNull != 1) continue
        for (entry in data["files"] as? JsonArray ?: continue) {
            val file = entry as? JsonObject ?: continue
            val path = (file["absolutePath"] as? JsonPrimitive)?.contentOrNull ?: continue
            val name = (file["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            val size = (file["size"] as? JsonPrimitive)?.longOrNull ?: continue
            if (name.isBlank() || path.isBlank() || size < 0) continue
            val key = fileKey(path)
            val id = UUID.nameUUIDFromBytes("${message.sessionId}\u0000${message.id}\u0000$key".toByteArray())
            files[key] = ChatSharedFile("present-$id", path, name, size = size, status = SharedFileStatus.Offered)
        }
    }
    return files.values.toList()
}

/** Join durable desktop declarations with the phone's transfer state for this turn. */
internal fun scheduledFileBubbles(messages: List<ChatMessage>): List<ChatMessage> {
    val persisted = messages.filter { it.role == ChatRole.System }.flatMap { it.sharedFiles }.associateBy { it.offerId }
    val consumed = mutableSetOf<String>()
    val attachments = mutableMapOf<String, List<ChatSharedFile>>()
    var end = messages.size
    for (index in messages.indices.reversed()) {
        val turn = messages[index]
        if (turn.role == ChatRole.System) continue
        if (turn.role == ChatRole.Assistant) {
            val declared = declaredFiles(turn)
            if (declared.isNotEmpty()) {
                val offers = messages.subList(index + 1, end).flatMap { it.sharedFiles }
                    .filterNot { it.offerId.startsWith("present-") }.associateBy { fileKey(it.path) }
                attachments[turn.id] = declared.map { file ->
                    val match = offers[fileKey(file.path)] ?: persisted[file.offerId]
                    if (match != null) consumed.add(match.offerId)
                    match ?: file
                }
            }
        }
        end = index
    }
    if (attachments.isEmpty()) return messages
    return messages.mapNotNull { message ->
        val files = attachments[message.id]
        when {
            files != null -> message.copy(sharedFiles = (message.sharedFiles + files).distinctBy { fileKey(it.path) })
            message.role == ChatRole.System && message.sharedFiles.any { it.offerId in consumed } -> {
                val remaining = message.sharedFiles.filterNot { it.offerId in consumed }
                message.copy(sharedFiles = remaining).takeUnless { remaining.isEmpty() && it.sharedUrls.isEmpty() && it.content.isBlank() }
            }
            else -> message
        }
    }
}
