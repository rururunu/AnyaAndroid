package ai.anya.companion.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ai.anya.companion.core.designsystem.component.AnyaChatContent
import ai.anya.companion.core.designsystem.component.AnyaMarkdown
import ai.anya.companion.core.designsystem.component.MascotFace
import ai.anya.companion.core.designsystem.component.MascotState
import ai.anya.companion.core.designsystem.theme.AnyaSpace
import ai.anya.companion.core.model.session.ChatMessage
import ai.anya.companion.core.model.session.MessageStatus
import ai.anya.companion.core.model.session.PlanTaskItem
import ai.anya.companion.core.model.session.SessionCheckpoint
import ai.anya.companion.core.model.session.ToolActivity
import ai.anya.companion.core.model.session.WorkTimelineItem
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal val SUBAGENT_TOOLS = setOf(
    "run_subagent", "run_parallel_subagents", "run_skill", "explore_codebase", "research_topic",
    "review_code", "review_security", "generate_word", "docx", "pandoc",
)
private val HIDE_RESULT_TOOLS = setOf(
    "read_file", "list_folder", "find_files", "search_files", "list_symbols", "fetch_url",
)
private val FILE_TOOLS = setOf(
    "read_file", "list_folder", "find_files", "read_chat", "read_shell_output", "get_context", "get_workspace",
)
private val SEARCH_TOOLS = setOf(
    "search_files", "grep", "list_symbols", "fetch_url", "search_memory", "search_chats",
)

/* ------------------------------ display helpers (toolActivityDisplay.ts) ------------------------------ */

internal fun shouldShowActivityResult(activity: ToolActivity): Boolean =
    !activity.result.isNullOrBlank() && activity.status != "running" && activity.toolName !in HIDE_RESULT_TOOLS

internal fun hasExpandableActivityContent(activity: ToolActivity, childCount: Int = 0): Boolean {
    if (activity.toolName in SUBAGENT_TOOLS) return childCount > 0
    if (!activity.detail.isNullOrBlank()) return true
    if (shouldShowActivityResult(activity)) return true
    return childCount > 0
}

private enum class ActivityCategory { File, Search, Other }

private fun categorizeActivity(activity: ToolActivity): ActivityCategory = when {
    activity.toolName in SEARCH_TOOLS -> ActivityCategory.Search
    activity.toolName in FILE_TOOLS -> ActivityCategory.File
    Regex("^(search|grep|find)\\b", RegexOption.IGNORE_CASE).containsMatchIn(activity.title) -> ActivityCategory.Search
    Regex("^read\\b", RegexOption.IGNORE_CASE).containsMatchIn(activity.title) -> ActivityCategory.File
    activity.kind == "read" -> ActivityCategory.File
    else -> ActivityCategory.Other
}

internal fun summarizeProcessActivities(activities: List<ToolActivity>): String {
    if (activities.isEmpty()) return "过程详情"
    if (activities.size == 1) {
        val a = activities.first()
        return a.title.trim().ifEmpty { a.toolName.trim() }.ifEmpty { "过程详情" }
    }
    var files = 0
    var searches = 0
    var others = 0
    for (a in activities) {
        when (categorizeActivity(a)) {
            ActivityCategory.File -> files++
            ActivityCategory.Search -> searches++
            ActivityCategory.Other -> others++
        }
    }
    val parts = mutableListOf<String>()
    if (files > 0) parts += "浏览 $files 个文件"
    if (searches > 0) parts += "$searches 次搜索"
    if (others > 0) parts += "$others 个步骤"
    return parts.joinToString("，")
}

/** Short variant label for disclosure rows. */
internal fun toolVariantLabel(activity: ToolActivity): String = when {
    activity.kind == "shell" || activity.toolName == "run_command" -> "终端"
    activity.kind == "image" || activity.toolName == "generate_image" -> "图片"
    activity.toolName in SEARCH_TOOLS || activity.kind == "search" -> "搜索"
    activity.toolName in FILE_TOOLS || activity.kind == "read" -> "读取"
    activity.kind == "create" || activity.toolName == "write_file" -> "写入"
    activity.kind == "edit" || activity.kind == "delete" || activity.kind == "move" -> "编辑"
    activity.toolName in SUBAGENT_TOOLS -> "子代理"
    else -> "工具"
}

private fun argumentString(activity: ToolActivity, vararg keys: String): String {
    val args = activity.arguments ?: return ""
    for (key in keys) {
        val value = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()
        if (!value.isNullOrEmpty()) return value
    }
    return ""
}

/** Ellipsized summary for collapsed tool rows. */
internal fun activitySummaryLine(activity: ToolActivity): String {
    val path = activity.preview?.path?.trim()?.takeIf { it.isNotEmpty() }
        ?: argumentString(activity, "path", "AbsolutePath", "TargetFile", "file_path")
    if (path.isNotEmpty()) return path.replace('\\', '/').substringAfterLast('/').ifEmpty { path }
    val query = argumentString(activity, "query", "Query", "pattern")
    if (query.isNotEmpty()) return query
    val command = argumentString(activity, "CommandLine", "command", "commandLine")
    if (command.isNotEmpty()) return command
    val title = activity.title.trim()
    if (title.isNotEmpty()) {
        val sep = title.indexOf(' ')
        return if (sep == -1) title else title.substring(sep + 1).trim().ifEmpty { title }
    }
    val detail = activity.detail?.trim()
    if (!detail.isNullOrEmpty()) {
        val line = detail.lineSequence().firstOrNull()?.trim().orEmpty()
        if (line.isNotEmpty()) return if (line.length > 120) line.take(117) + "..." else line
    }
    return activity.toolName.trim()
}

private fun errorSummaryLine(activity: ToolActivity): String {
    val detail = activity.detail?.trim()?.takeIf { it.isNotEmpty() } ?: activity.result?.trim()
    if (detail.isNullOrEmpty()) return "失败"
    val line = detail.lineSequence().firstOrNull()?.trim() ?: detail
    return if (line.length > 120) line.take(117) + "..." else line
}

internal fun isProcessSegmentCollapsible(activities: List<ToolActivity>, pool: List<ToolActivity>): Boolean {
    if (activities.size > 1) return true
    val activity = activities.firstOrNull() ?: return false
    if (activity.toolName in SUBAGENT_TOOLS) return false
    val childCount = pool.count { it.parentActivityId == activity.id }
    return hasExpandableActivityContent(activity, childCount)
}

/* ------------------------------------------ composables ------------------------------------------ */

/**
 * Screen-level hooks for per-turn chrome: rewind points, cache usage and the sub-agent
 * inspector. Provided once around the message list so deep cards can reach them.
 */
@Immutable
internal data class TurnActions(
    val checkpointsByUserMessage: Map<String, SessionCheckpoint> = emptyMap(),
    val rewinding: Boolean = false,
    val onRewind: (userMessageId: String) -> Unit = {},
    val onInspectSubagent: (parent: ToolActivity, pool: List<ToolActivity>) -> Unit = { _, _ -> },
    val onReadCodePreview: suspend (String) -> Result<String> = { Result.failure(IllegalStateException("unavailable")) },
)

internal val LocalTurnActions = staticCompositionLocalOf { TurnActions() }

/** Public assistant text in conversation order. Some desktops repeat streamed content in the final field. */
internal fun replyText(message: ChatMessage): String {
    val timeline = message.workTimeline
    val boundary = timeline.indexOfLast { it is WorkTimelineItem.Tool || it is WorkTimelineItem.Progress }
    if (boundary < 0) return message.content.ifBlank {
        timeline.filterIsInstance<WorkTimelineItem.Content>().joinToString("") { it.content }
    }

    val paragraphs = mutableListOf<String>()
    val prefix = StringBuilder()
    val section = StringBuilder()
    for (i in 0..boundary) {
        when (val item = timeline[i]) {
            is WorkTimelineItem.Content -> {
                section.append(item.content)
                prefix.append(item.content)
            }
            is WorkTimelineItem.Tool, is WorkTimelineItem.Progress -> {
                if (section.isNotBlank()) paragraphs += section.toString()
                section.clear()
                if (item is WorkTimelineItem.Progress && item.content.isNotBlank()) paragraphs += item.content
            }
            else -> Unit
        }
    }
    val streamedTail = timeline.drop(boundary + 1).filterIsInstance<WorkTimelineItem.Content>().joinToString("") { it.content }
    val tail = message.content.removePrefix(prefix.toString()).ifBlank { streamedTail }
    if (tail.isNotBlank()) {
        // A short, tool-free turn can repeat the latest explicit progress as its completion.
        if (tail != paragraphs.lastOrNull() || streamedTail.isNotEmpty()) paragraphs += tail
    }
    return paragraphs.joinToString("\n\n")
}

@Composable
internal fun AssistantReply(message: ChatMessage, text: String) {
    val images = remember(message.toolActivities) {
        message.toolActivities.filter { isGeneratedImageActivity(it) && it.status != "running" && it.parentActivityId == null }
    }
    val imageRefs = remember(images) { collectGeneratedImageRefs(images) }
    images.forEach { GeneratedImageToolCard(activity = it) }
    if (text.isNotBlank()) AssistantMarkdown(content = text, imageRefs = imageRefs)
}

/**
 * Reply markdown. Desktop writes generated pictures as `![alt](path:C:\…)`; those paths only
 * exist on the PC, so they become fetchable tiles here instead of broken images.
 *
 * When the same file already appears in a [GeneratedImageToolCard] (via [imageRefs]),
 * skip the duplicate tile and keep only the prose.
 */
@Composable
internal fun AssistantMarkdown(
    content: String,
    imageRefs: Map<String, GeneratedImageRef> = emptyMap(),
    compact: Boolean = false,
) {
    val parts = remember(content, imageRefs.keys) {
        splitLocalImages(content, skipFileNames = imageRefs.keys)
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(AnyaSpace.Sm),
    ) {
        parts.forEach { part ->
            when (part) {
                is ContentPart.Text -> AnyaChatContent(
                    content = part.text,
                    textStyle = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                    compact = compact,
                )
                is ContentPart.LocalImage -> {
                    val name = part.path.replace('\\', '/').substringAfterLast('/')
                    val ref = imageRefs[name]?.let { known ->
                        known.copy(revisedPrompt = part.alt ?: known.revisedPrompt)
                    } ?: GeneratedImageRef(path = part.path, revisedPrompt = part.alt)
                    GeneratedImageTile(image = ref)
                }
            }
        }
    }
}

internal sealed class ContentPart {
    data class Text(val text: String) : ContentPart()
    data class LocalImage(val path: String, val alt: String?) : ContentPart()
}

/**
 * Split reply text from desktop `path:` images.
 * [skipFileNames]: file names already rendered by the generate_image tool card.
 */
internal fun splitLocalImages(
    content: String,
    skipFileNames: Set<String> = emptySet(),
): List<ContentPart> {
    if (content.isBlank()) return emptyList()
    val parts = mutableListOf<ContentPart>()
    var cursor = 0
    MARKDOWN_LOCAL_IMAGE.findAll(content).forEach { match ->
        if (match.range.first > cursor) {
            val text = content.substring(cursor, match.range.first)
            if (text.isNotBlank()) parts += ContentPart.Text(text.trim())
        }
        val raw = match.groupValues[2].trim().removePrefix("path:")
        val name = raw.replace('\\', '/').substringAfterLast('/')
        if (name.isEmpty() || name !in skipFileNames) {
            parts += ContentPart.LocalImage(
                path = raw,
                alt = match.groupValues[1].trim().takeIf { it.isNotEmpty() },
            )
        }
        cursor = match.range.last + 1
    }
    if (cursor < content.length) {
        val tail = content.substring(cursor)
        if (tail.isNotBlank()) parts += ContentPart.Text(tail.trim())
    }
    return parts
}

/** Process-row presentation for non-showcase tools: variant · summary, expandable detail / result. */
@Composable
internal fun ToolActivityRow(
    activity: ToolActivity,
    pool: List<ToolActivity> = emptyList(),
    onOpenDiff: (DiffViewRequest) -> Unit = {},
) {
    val running = activity.status == "running"
    val failed = activity.status == "error" || !activity.success
    val children = remember(activity.id, pool) { pool.filter { it.parentActivityId == activity.id } }
    val isSubagent = activity.toolName in SUBAGENT_TOOLS
    val expandable = remember(activity, children.size) { hasExpandableActivityContent(activity, children.size) }
    var expanded by rememberSaveable(activity.id) { mutableStateOf(false) }
    val summary = remember(activity) {
        if (failed) errorSummaryLine(activity) else activitySummaryLine(activity)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (expandable) Modifier.clickable { expanded = !expanded } else Modifier)
                .padding(vertical = 4.dp, horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (expandable) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                )
            }
            if (running) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
            } else {
                Icon(
                    imageVector = activityIcon(activity),
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = toolVariantLabel(activity),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (summary.isNotEmpty()) {
                Text(
                    text = summary,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            if (running && activity.toolName == "ask_user") {
                Text(
                    text = "等待回答",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isSubagent) {
                // Desktop "查看子代理": opens the scoped panel for this run.
                val actions = LocalTurnActions.current
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = "查看子代理",
                    modifier = Modifier
                        .size(24.dp)
                        .clickable { actions.onInspectSubagent(activity, pool) }
                        .padding(4.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (expanded) {
            ReadCodeCard(activity, LocalTurnActions.current.onReadCodePreview)
            val detail = activity.detail?.trim()
            val body = if (!detail.isNullOrEmpty()) detail else activity.result?.trim().orEmpty()
            if (children.isNotEmpty()) {
                // Sub-agent work nests under its parent row, like the desktop subagent card.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, bottom = 4.dp),
                ) {
                    ToolActivityList(activities = children, pool = pool, onOpenDiff = onOpenDiff)
                }
            }
            if (body.isNotEmpty() && !isSubagent && readCodeSnapshot(activity) == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, bottom = 4.dp)
                        .heightIn(max = 260.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (!detail.isNullOrEmpty()) {
                        AnyaMarkdown(
                            content = detail,
                            textStyle = MaterialTheme.typography.bodySmall,
                            compact = true,
                        )
                    } else {
                        Text(
                            text = if (body.length > 4000) body.take(4000) + "\n…" else body,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 17.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/* ------------------------------ turn footer + activity line ------------------------------ */

/** Desktop `turnMascotState`: the face next to the turn stats follows what the agent is doing. */
internal fun turnMascotState(message: ChatMessage): MascotState = when (message.status) {
    MessageStatus.Error -> MascotState.Error
    MessageStatus.Cancelled -> MascotState.Idle
    MessageStatus.Complete -> MascotState.Done
    MessageStatus.Pending, MessageStatus.Streaming -> when {
        message.toolActivities.any { it.toolName == "ask_user" && it.status == "running" } -> MascotState.Waiting
        message.toolActivities.any { it.status == "running" } -> MascotState.Working
        message.content.isNotBlank() -> MascotState.Talking
        else -> MascotState.Thinking
    }
}

private fun mascotStateLabel(state: MascotState): String = when (state) {
    MascotState.Idle -> "待机"
    MascotState.Thinking -> "思考中"
    MascotState.Working -> "执行工具中"
    MascotState.Talking -> "回复中"
    MascotState.Waiting -> "等待你的输入"
    MascotState.Done -> "已完成"
    MascotState.Error -> "出错了"
}

private fun formatDuration(ms: Long): String {
    val totalSeconds = maxOf(0L, ms / 1000)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return if (minutes > 0) "$minutes m $seconds s" else "$seconds s"
}

/**
 * Stats row under an assistant turn, matching the desktop message actions: mascot + state
 * caption while live, "已处理 N s", and the copy button.
 */
@Composable
internal fun TurnFooter(
    message: ChatMessage,
    turnStartedAtEpochMs: Long?,
    copyButton: @Composable () -> Unit,
) {
    val live = message.status == MessageStatus.Streaming || message.status == MessageStatus.Pending
    val clock by produceState(initialValue = System.currentTimeMillis(), key1 = live) {
        while (live) {
            value = System.currentTimeMillis()
            delay(1000)
        }
    }
    val duration: String? = turnStartedAtEpochMs?.takeIf { it > 0 }?.let { started ->
        val finished = if (live) clock else message.completedAtEpochMs
        if (finished == null || finished < started) null else formatDuration(finished - started)
    }
    val state = turnMascotState(message)
    val caption = if (state == MascotState.Idle || state == MascotState.Done) "" else mascotStateLabel(state)
    val showFooter = duration != null || (!live && message.content.isNotBlank())
    if (!showFooter) return

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (duration != null) {
            MascotFace(
                modifier = Modifier.size(20.dp),
                eyesOnly = true,
                state = state,
                followPointer = false,
                turnOnChange = true,
            )
            if (caption.isNotEmpty()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "已处理 $duration",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (message.content.isNotBlank() && !live) copyButton()
    }
}

/** Desktop `activityLabel`: transient status lines that are not part of the work stream. */
internal fun activityLabel(message: ChatMessage, hasDuration: Boolean): String? {
    val status = message.activityStatus
    if (status == "context_compacting") return "正在压缩上下文…"
    if (status != null && status.startsWith("stream_retry")) {
        val parts = status.split(":")
        val attempt = parts.getOrNull(1)?.toIntOrNull() ?: 1
        val max = parts.getOrNull(2)?.toIntOrNull() ?: 5
        return "连接中断，正在重试 ($attempt/$max)..."
    }
    if (status == "reject_empty_completion") return "检测到空完成，正在纠正并强制重试修改..."
    val live = message.status == MessageStatus.Streaming || message.status == MessageStatus.Pending
    val waitingAsk = message.toolActivities.any { it.toolName == "ask_user" && it.status == "running" }
    if (!live || waitingAsk) return null
    if (status == "analyzing_images" && message.content.isBlank() && message.reasoning.isNullOrBlank()) {
        return "正在分析图片…"
    }
    val hasWorkStream = !message.reasoning.isNullOrBlank() || message.toolActivities.isNotEmpty()
    if (hasWorkStream) return null
    // The mascot in the stats row already narrates thinking / replying.
    if (hasDuration) return null
    return if (message.content.isNotBlank()) "回答中" else "处理中..."
}

@Composable
internal fun AssistantActivityIndicator(label: String, drawing: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (drawing) {
            Icon(
                imageVector = Icons.Rounded.Brush,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/* ------------------------------ embedded task list (update_tasks / todo_write) ------------------------------ */

private val TASK_LIST_TOOLS = setOf("update_tasks", "todo_write")

internal fun tasksFromActivity(activity: ToolActivity): List<PlanTaskItem> {
    if (activity.toolName !in TASK_LIST_TOOLS) return emptyList()
    val raw = activity.arguments?.get("tasks") as? JsonArray ?: return emptyList()
    return raw.mapNotNull { value ->
        val item = value as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
        val content = item["content"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (content.isEmpty()) return@mapNotNull null
        PlanTaskItem(
            content = content,
            status = item["status"]?.jsonPrimitive?.contentOrNull ?: "pending",
            level = item["level"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
        )
    }
}

@Composable
internal fun EmbeddedTaskList(tasks: List<PlanTaskItem>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f),
                androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tasks.forEach { task ->
            val done = task.status == "completed" || task.status == "done"
            val active = task.status == "in_progress" || task.status == "running"
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(start = (task.level.coerceIn(0, 4) * 12).dp),
            ) {
                Icon(
                    imageVector = when {
                        done -> Icons.Rounded.CheckCircle
                        active -> Icons.Rounded.RadioButtonChecked
                        else -> Icons.Rounded.RadioButtonUnchecked
                    },
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = if (done || active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = task.content,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onBackground,
                    textDecoration = if (done) TextDecoration.LineThrough else null,
                )
            }
        }
    }
}

private fun activityIcon(activity: ToolActivity): ImageVector = when {
    activity.toolName in SUBAGENT_TOOLS -> Icons.Rounded.Hub
    activity.kind == "image" -> Icons.Rounded.Brush
    activity.kind == "read" || activity.toolName in FILE_TOOLS -> Icons.Rounded.FolderOpen
    activity.toolName in SEARCH_TOOLS || activity.kind == "search" -> Icons.Rounded.Search
    else -> Icons.Rounded.Build
}
