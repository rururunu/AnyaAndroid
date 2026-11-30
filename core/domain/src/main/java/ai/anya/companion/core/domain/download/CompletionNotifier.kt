package ai.anya.companion.core.domain.download

public enum class PhoneTaskActivity { Running, Waiting, Thinking, Reading, UsingTool, Reconnecting }

public data class SessionTaskStatus(
    public val messageId: String?,
    public val state: PhoneTaskActivity,
    public val startedAtEpochMs: Long,
)

/** Posts a replayable task completion for a specific conversation turn. */
public interface CompletionNotifier {
    public fun completed(sessionId: String, messageId: String)
    public fun scheduled(sessionId: String, messageId: String, title: String?, preview: String?): Boolean
    public fun taskActivity(sessionId: String, messageId: String, state: PhoneTaskActivity?, startedAtEpochMs: Long)
}
