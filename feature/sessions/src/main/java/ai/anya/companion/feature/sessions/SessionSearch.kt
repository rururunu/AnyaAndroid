package ai.anya.companion.feature.sessions

import ai.anya.companion.core.domain.repository.SessionRepository
import ai.anya.companion.core.domain.usecase.FindSessionsByMessageUseCase
import ai.anya.companion.core.model.session.SessionSearchHit
import ai.anya.companion.core.model.session.SessionSearchMatchKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal class SessionSearch(
    private val scope: CoroutineScope,
    private val repository: SessionRepository,
    private val findMessages: FindSessionsByMessageUseCase,
    private val archived: Boolean,
) {
    private val mutableState = MutableStateFlow(SessionSearchUiState())
    val state = mutableState.asStateFlow()
    private var pending: Job? = null

    fun setQuery(query: String) {
        pending?.cancel()
        val needle = query.trim()
        if (needle.isEmpty()) {
            mutableState.value = SessionSearchUiState(query = query)
            return
        }
        val visible = if (archived) repository.archivedSessions.value else repository.sessions.value
        val searchable = visible.filterNot { it.id.startsWith("plugin:") || "-sub-" in it.id }
        val sessionIds = searchable.mapTo(mutableSetOf()) { it.id }
        val titleHits = searchable.filter { it.title.contains(needle, ignoreCase = true) }
            .sortedByDescending { it.updatedAtEpochMs }
            .map { SessionSearchHit(it, SessionSearchMatchKind.Title, it.title) }
        mutableState.value = SessionSearchUiState(query, titleHits, isSearchingMessages = searchable.isNotEmpty())
        if (searchable.isEmpty()) return
        pending = scope.launch {
            delay(280)
            val excluded = (repository.archivedSessions.value + repository.sessions.value)
                .map { it.id }.filterNotTo(mutableSetOf()) { it in sessionIds }
            try {
                val hits = findMessages(needle, excluded)
                    .filter { it.session.id in sessionIds }
                    .sortedByDescending { it.session.updatedAtEpochMs }
                if (isActive && state.value.query == query) {
                    mutableState.value = SessionSearchUiState(query, titleHits + hits)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (isActive && state.value.query == query) {
                    mutableState.value = SessionSearchUiState(query, titleHits, searchFailed = true)
                }
            }
        }
    }
}
