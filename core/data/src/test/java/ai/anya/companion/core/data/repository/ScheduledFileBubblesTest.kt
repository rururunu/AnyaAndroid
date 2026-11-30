package ai.anya.companion.core.data.repository

import ai.anya.companion.core.model.session.*
import org.junit.Assert.assertEquals
import org.junit.Test

class ScheduledFileBubblesTest {
    @Test fun joinsDownloadedAndDeclaredFilesWithoutDuplicatingTheDelivery() {
        val declared = ToolActivity("p", toolName = "present", kind = "tool", title = "", status = "done",
            result = """{"version":1,"files":[{"absolutePath":"C:/a.txt","name":"a.txt","size":12},{"absolutePath":"C:/b.txt","name":"b.txt","size":8}]}""")
        val message = ChatMessage("assistant", "session-task-1", ChatRole.Assistant, "Done", toolActivities = listOf(declared))
        val received = ChatSharedFile("offer", "c:/A.txt", "a.txt", status = SharedFileStatus.Ready)
        val card = ChatMessage("shared-offer", message.sessionId, ChatRole.System, "", sharedFiles = listOf(received))
        val result = scheduledFileBubbles(listOf(message, card)).single()
        assertEquals(message.id, result.id)
        assertEquals(message.content, result.content)
        assertEquals(listOf("a.txt", "b.txt"), result.sharedFiles.map { it.name })
        assertEquals(received, result.sharedFiles.first())
        assertEquals(SharedFileStatus.Offered, result.sharedFiles.last().status)
    }
}
