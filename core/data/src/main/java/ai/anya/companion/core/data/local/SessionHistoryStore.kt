package ai.anya.companion.core.data.local

import android.content.Context
import android.util.AtomicFile
import ai.anya.companion.core.common.di.IoDispatcher
import ai.anya.companion.core.model.session.ChatMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import timber.log.Timber

@kotlinx.serialization.Serializable
public data class HistoryPage(val messages: List<ChatMessage>, val hasMore: Boolean)

/** Durable, atomically replaced transcripts, partitioned by paired desktop. */
@Singleton
@OptIn(ExperimentalSerializationApi::class)
public class SessionHistoryStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json,
    private val credentials: CredentialStore,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val mutex = Mutex()
    private val root = File(context.filesDir, "chat_history")
    private fun file(owner: String, session: String, detail: Boolean = false): AtomicFile {
        val suffix = if (detail) ".detail.json" else ".json"
        return AtomicFile(File(File(root, hash(owner)), hash(session) + suffix))
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun read(file: AtomicFile): List<ChatMessage>? = try {
        file.openRead().use { json.decodeFromStream<List<ChatMessage>>(it) }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Timber.w(error, "Could not read local chat history")
        null
    }

    private fun write(file: AtomicFile, messages: List<ChatMessage>) {
        val stream = file.startWrite()
        try {
            json.encodeToStream(messages, stream)
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }

    private fun pages(owner: String, session: String) = File(file(owner, session).baseFile.parentFile, hash(session) + ".pages")

    private fun pageFile(owner: String, session: String, before: String?) =
        AtomicFile(File(pages(owner, session), before?.let(::hash) ?: "latest"))

    private fun readPage(file: AtomicFile): HistoryPage? = try {
        file.openRead().use { json.decodeFromStream<HistoryPage>(it) }
    } catch (_: FileNotFoundException) {
        null
    } catch (error: Exception) {
        Timber.w(error, "Could not read local chat page")
        null
    }

    private fun writePage(file: AtomicFile, page: HistoryPage) {
        val stream = file.startWrite()
        try {
            json.encodeToStream(page, stream)
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }

    private suspend fun migrate(owner: String, session: String) {
        val scoped = file(owner, session)
        val safe = session.filter { it.isLetterOrDigit() || it in "-_." }.take(96)
        val legacy = AtomicFile(File(root, "$safe.json"))
        val source = when {
            scoped.baseFile.exists() -> scoped
            legacy.baseFile.exists() && credentials.rosterFlow.first().devices.singleOrNull()?.rosterKey() == owner -> legacy
            else -> return
        }
        val rows = read(source)?.takeIf { list -> list.all { it.sessionId == session } } ?: return
        val details = read(if (source == legacy) AtomicFile(File(root, "$safe.detail.json")) else file(owner, session, true))
            ?.associateBy { it.id }.orEmpty()
        // Commit the latest page last so interrupted migrations can be retried.
        var start = 0
        while (start < rows.size) {
            val end = if (start == 0 && rows.size % 40 != 0) rows.size % 40 else minOf(start + 40, rows.size)
            val chunk = rows.subList(start, end).map { row ->
                details[row.id]?.takeIf { it.content == row.content && it.historyRevision == row.historyRevision } ?: row
            }
            writePage(pageFile(owner, session, rows.getOrNull(end)?.id), HistoryPage(chunk, start > 0))
            start = end
        }
        source.delete()
    }

    public suspend fun loadPage(owner: String, session: String, before: String? = null): HistoryPage? =
        withContext(ioDispatcher) {
            if (owner.isEmpty()) return@withContext null
            mutex.withLock {
                val target = pageFile(owner, session, before)
                if (before == null && !target.baseFile.exists()) migrate(owner, session)
                val page = readPage(target) ?: return@withLock null
                page.copy(messages = page.messages.map { row ->
                    val detail = AtomicFile(File(pages(owner, session), hash(row.id) + ".detail"))
                    if (!detail.baseFile.exists()) row else read(detail)?.singleOrNull()
                        ?.takeIf { it.historyRevision == row.historyRevision && it.content == row.content } ?: row
                })
            }
        }

    public suspend fun savePage(owner: String, session: String, before: String?, page: HistoryPage) =
        withContext(ioDispatcher) {
            mutex.withLock {
                val target = pageFile(owner, session, before)
                val previous = readPage(target)
                if (page == previous) return@withLock
                // If the window advanced, keep the displaced prefix reachable from its new cursor.
                val first = page.messages.firstOrNull()?.id
                if (page.hasMore && previous != null && first != null) {
                    val overlap = previous.messages.indexOfFirst { it.id == first }
                    if (overlap > 0) writePage(pageFile(owner, session, first),
                        HistoryPage(previous.messages.take(overlap), previous.hasMore))
                }
                writePage(target, page)
            }
        }

    public suspend fun saveDetail(owner: String, session: String, messages: List<ChatMessage>) {
        if (owner.isEmpty() || messages.isEmpty()) return
        withContext(ioDispatcher) {
            mutex.withLock {
                for (message in messages) {
                    val target = AtomicFile(File(pages(owner, session), hash(message.id) + ".detail"))
                    write(target, listOf(message))
                }
            }
        }
    }

    public suspend fun remove(owner: String, session: String) {
        withContext(ioDispatcher) {
            mutex.withLock {
                pages(owner, session).listFiles()?.forEach { it.delete() }
                pages(owner, session).delete()
                file(owner, session).delete()
                file(owner, session, true).delete()
            }
        }
    }
}
