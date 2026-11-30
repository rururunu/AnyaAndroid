package ai.anya.companion.core.network.gateway

import ai.anya.companion.core.model.protocol.ServerMessage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayTextBatchTest {
    private val output = mutableListOf<ServerMessage>()
    private val timers = mutableListOf<() -> Unit>()
    private val batch = GatewayTextBatch({ timer -> timers.add(timer); {} }, output::add)

    private fun event(name: String, value: String, session: String = "s", id: String = "m") =
        ServerMessage.Event(name, buildJsonObject {
            put("sessionId", session)
            put("messageId", id)
            val key = when (name) {
                "session.status" -> "runState"
                "chat.delta" -> "delta"
                else -> "content"
            }
            put(key, value)
        })

    @Test fun burstDeliversFullTextAndWaitingStateBeforeTheTimer() {
        val streaming = event("session.status", "Streaming")
        val approval = event("session.status", "WaitingApproval")
        val finished = event("chat.finished", "done")
        repeat(1_000) {
            batch.accept(streaming)
            batch.accept(event("chat.delta", it.toString()))
        }
        batch.accept(approval)
        batch.accept(finished)
        timers.forEach { it() }
        assertEquals(listOf(streaming, event("chat.delta", (0 until 1_000).joinToString("")), approval, finished), output)
    }

    @Test fun preservesBoundariesBetweenReasoningTextToolsAndDifferentMessages() {
        val events = listOf(event("chat.reasoning", "think"), event("chat.delta", "a"),
            event("chat.delta", "b", id = "other"), event("chat.delta", "c", session = "other"),
            event("tool.started", ""), event("chat.delta", "d"), event("file.offer", ""), event("chat.error", "error"))
        events.forEach(batch::accept)
        assertEquals(events, output)
    }

    @Test fun sparseFragmentFlushesOnTimerAndCancelledTimerCannotFlushTheNextBatch() {
        batch.accept(event("chat.delta", "a"))
        batch.accept(event("chat.delta", "b", id = "other"))
        timers.first()()
        assertEquals(1, output.size)
        timers.last()()
        assertEquals(listOf("a", "b"), output.map { (it as ServerMessage.Event).data.getValue("delta").jsonPrimitive.content })
    }
}
