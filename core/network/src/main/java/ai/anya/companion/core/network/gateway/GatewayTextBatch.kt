package ai.anya.companion.core.network.gateway

import ai.anya.companion.core.model.protocol.ServerMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One ordered stream per socket. Only adjacent fragments of the same message share a batch. */
internal class GatewayTextBatch(
    private val schedule: (() -> Unit) -> (() -> Unit),
    private val publish: (ServerMessage) -> Unit,
) {
    private var pending: ServerMessage.Event? = null
    private var text = StringBuilder()
    private var cancelTimer: (() -> Unit)? = null
    private var streamingSession: String? = null

    @Synchronized
    fun accept(message: ServerMessage) {
        val event = message as? ServerMessage.Event
        val field = when (event?.name) {
            "chat.delta", "ChatDelta" -> "delta"
            "chat.reasoning" -> "content"
            else -> null
        }
        val session = event?.data?.get("sessionId") as? JsonPrimitive
        val fragment = field?.let { event?.data?.get(it) as? JsonPrimitive }
        if (event != null && fragment != null && session != null && event.data["messageId"] != null) {
            val first = pending
            if (first?.name != event.name || first.data["sessionId"] != session ||
                first.data["messageId"] != event.data["messageId"]
            ) {
                flush()
                pending = event
                cancelTimer = schedule { flushIfCurrent(event) }
            }
            text.append(fragment.content)
            if (text.length >= 16_384) flush()
            return
        }
        val streaming = event?.name == "session.status" &&
            (event.data["runState"] as? JsonPrimitive)?.content == "Streaming"
        if (streaming && session != null && session.content == streamingSession &&
            pending?.data?.get("sessionId") == session
        ) return
        flush()
        streamingSession = if (streaming) session?.content else null
        publish(message)
    }

    @Synchronized
    private fun flushIfCurrent(first: ServerMessage.Event) {
        if (pending === first) flush()
    }

    @Synchronized
    fun flush() {
        val first = pending ?: return
        pending = null
        cancelTimer?.invoke()
        cancelTimer = null
        val field = if (first.name == "chat.reasoning") "content" else "delta"
        val data = JsonObject(first.data + (field to JsonPrimitive(text.toString())))
        text = StringBuilder()
        publish(first.copy(data = data))
    }
}
