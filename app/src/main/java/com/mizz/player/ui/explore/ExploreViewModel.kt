package com.mizz.player.ui.explore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mizz.player.audio.explore.ExploreDetailPage
import com.mizz.player.audio.explore.ExploreDetailType
import com.mizz.player.audio.explore.ExploreHomeFeed
import com.mizz.player.audio.explore.ExploreRepository
import com.mizz.player.audio.explore.ExploreSearchCategory
import com.mizz.player.audio.explore.ExploreSearchResult
import com.mizz.player.audio.explore.ExploreSource
import com.mizz.player.library.db.ExploreSearchHistoryEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExploreHomeUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val feed: ExploreHomeFeed? = null,
    val errorMessage: String? = null
)

data class ExploreSearchUiState(
    val query: String = "",
    val category: ExploreSearchCategory = ExploreSearchCategory.ALL,
    val isSearching: Boolean = false,
    val result: ExploreSearchResult? = null,
    val errorMessage: String? = null
)

data class ExploreDetailUiState(
    val isLoading: Boolean = false,
    val page: ExploreDetailPage? = null,
    val errorMessage: String? = null
)

@HiltViewModel
class ExploreViewModel @Inject constructor(
    private val exploreRepository: ExploreRepository
) : ViewModel() {

    private val _selectedSource = MutableStateFlow(ExploreSource.YTM)
    val selectedSource: StateFlow<ExploreSource> = _selectedSource.asStateFlow()

    private val _homeStates = MutableStateFlow(
        mapOf(
            ExploreSource.YTM to ExploreHomeUiState(feed = exploreRepository.getMemoryCachedHome(ExploreSource.YTM)),
            ExploreSource.SPOTIFY to ExploreHomeUiState(feed = exploreRepository.getMemoryCachedHome(ExploreSource.SPOTIFY))
        )
    )
    val homeStates: StateFlow<Map<ExploreSource, ExploreHomeUiState>> = _homeStates.asStateFlow()

    private val _searchState = MutableStateFlow(ExploreSearchUiState())
    val searchState: StateFlow<ExploreSearchUiState> = _searchState.asStateFlow()

    private val _detailStates = MutableStateFlow<Map<String, ExploreDetailUiState>>(emptyMap())
    val detailStates: StateFlow<Map<String, ExploreDetailUiState>> = _detailStates.asStateFlow()

    val recentSearches: StateFlow<List<ExploreSearchHistoryEntity>> =
        exploreRepository.recentSearches.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val spotifyToYtmVideoMap: StateFlow<Map<String, String>> =
        exploreRepository.spotifyToYtmVideoMap.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private var searchDebounceJob: Job? = null
    private val activeHomeJobs = mutableMapOf<ExploreSource, Job>()

    fun selectSource(source: ExploreSource) {
        if (_selectedSource.value == source) return
        _selectedSource.value = source
        ensureHomeLoaded(source)
        val currentQuery = _searchState.value.query.trim()
        if (currentQuery.isNotEmpty()) {
            triggerSearchNow(currentQuery, _searchState.value.category, recordHistory = false)
        }
    }

    fun ensureHomeLoaded(source: ExploreSource) {
        val cur = _homeStates.value[source]
        if (cur?.feed != null || cur?.isLoading == true) return
        loadHome(source, forceRefresh = false)
    }

    fun refreshHome(source: ExploreSource) {
        loadHome(source, forceRefresh = true)
    }

    private fun loadHome(source: ExploreSource, forceRefresh: Boolean) {
        activeHomeJobs[source]?.cancel()
        val existingFeed = _homeStates.value[source]?.feed
        _homeStates.update { map ->
            map + (source to ExploreHomeUiState(
                isLoading = !forceRefresh && existingFeed == null,
                isRefreshing = forceRefresh || existingFeed != null,
                feed = existingFeed,
                errorMessage = null
            ))
        }
        activeHomeJobs[source] = viewModelScope.launch {
            val loaded = exploreRepository.loadHomeFeed(source, forceRefresh = forceRefresh)
            _homeStates.update { map ->
                val curFeed = loaded ?: map[source]?.feed
                map + (source to ExploreHomeUiState(
                    isLoading = false,
                    isRefreshing = false,
                    feed = curFeed,
                    errorMessage = if (curFeed == null) {
                        "Unable to load ${source.label} feed. Check your internet connection."
                    } else null
                ))
            }
        }
    }

    fun onSearchQueryChange(newQuery: String) {
        _searchState.update { it.copy(query = newQuery, errorMessage = null) }
        searchDebounceJob?.cancel()
        val trimmed = newQuery.trim()
        if (trimmed.isEmpty()) {
            _searchState.update { it.copy(isSearching = false, result = null, errorMessage = null) }
            return
        }
        searchDebounceJob = viewModelScope.launch {
            delay(320L)
            executeSearch(trimmed, _searchState.value.category, recordHistory = false)
        }
    }

    fun onSearchCategoryChange(category: ExploreSearchCategory) {
        if (_searchState.value.category == category) return
        _searchState.update { it.copy(category = category) }
        val trimmed = _searchState.value.query.trim()
        if (trimmed.isNotEmpty()) {
            triggerSearchNow(trimmed, category, recordHistory = false)
        }
    }

    fun submitSearch(queryOverride: String? = null) {
        val target = (queryOverride ?: _searchState.value.query).trim()
        if (queryOverride != null) {
            _searchState.update { it.copy(query = target) }
        }
        if (target.isEmpty()) return
        triggerSearchNow(target, _searchState.value.category, recordHistory = true)
    }

    private fun triggerSearchNow(
        query: String,
        category: ExploreSearchCategory,
        recordHistory: Boolean
    ) {
        searchDebounceJob?.cancel()
        searchDebounceJob = viewModelScope.launch {
            executeSearch(query, category, recordHistory)
        }
    }

    private suspend fun executeSearch(
        query: String,
        category: ExploreSearchCategory,
        recordHistory: Boolean
    ) {
        val source = _selectedSource.value
        _searchState.update { it.copy(isSearching = true, errorMessage = null) }
        if (recordHistory) {
            exploreRepository.recordSearchQuery(query, source)
        }
        val res = exploreRepository.search(source, query, category)
        _searchState.update { cur ->
            if (cur.query.trim() != query) cur
            else cur.copy(
                isSearching = false,
                result = res,
                errorMessage = if (res == null) "Search unavailable — check your connection and try again." else null
            )
        }
    }

    fun removeSearchHistory(query: String) {
        viewModelScope.launch { exploreRepository.removeSearchHistory(query) }
    }

    fun clearSearchHistory() {
        viewModelScope.launch { exploreRepository.clearSearchHistory() }
    }

    fun detailKey(source: ExploreSource, type: ExploreDetailType, id: String): String =
        "${source.name}_${type.routeSegment}_$id"

    fun loadDetail(
        source: ExploreSource,
        type: ExploreDetailType,
        id: String,
        forceRefresh: Boolean = false
    ) {
        val key = detailKey(source, type, id)
        val existing = _detailStates.value[key]
        if (!forceRefresh && (existing?.page != null || existing?.isLoading == true)) return

        _detailStates.update { map ->
            map + (key to ExploreDetailUiState(
                isLoading = true,
                page = existing?.page,
                errorMessage = null
            ))
        }
        viewModelScope.launch {
            val loaded = exploreRepository.loadDetailPage(source, type, id, forceRefresh = forceRefresh)
            _detailStates.update { map ->
                val effective = loaded ?: map[key]?.page
                map + (key to ExploreDetailUiState(
                    isLoading = false,
                    page = effective,
                    errorMessage = if (effective == null) "Unable to load ${type.label.lowercase()} details." else null
                ))
            }
        }
    }
}
