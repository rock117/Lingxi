package com.lingxi.app.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lingxi.app.data.api.ApiClient
import com.lingxi.app.data.model.AddWatchlistItemRequest
import com.lingxi.app.data.model.CreateWatchlistGroupRequest
import com.lingxi.app.data.model.ReorderWatchlistGroupsRequest
import com.lingxi.app.data.model.StockSearchHit
import com.lingxi.app.data.model.UpdateWatchlistGroupRequest
import com.lingxi.app.data.model.WatchlistGroup
import com.lingxi.app.data.model.WatchlistGroupTrend
import com.lingxi.app.data.model.WatchlistItem
import com.lingxi.app.data.model.WatchlistResult
import com.lingxi.app.data.model.WatchlistTrendAi
import com.lingxi.app.data.prefs.ServerPrefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

data class WatchlistUiState(
    val loading: Boolean = false,
    val result: WatchlistResult? = null,
    /** null = 虚拟「全部」 */
    val selectedGroupId: Long? = null,
    val error: String? = null,
    val lastRefreshAt: String? = null,
    val searchQuery: String = "",
    val searchHits: List<StockSearchHit> = emptyList(),
    val searchLoading: Boolean = false,
    /** 加股时勾选的目标组 */
    val addTargetGroupIds: Set<Long> = emptySet(),
    val managingGroups: Boolean = false,
    val trend: WatchlistGroupTrend? = null,
    val trendLoading: Boolean = false,
    val trendError: String? = null,
)

class WatchlistViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = ServerPrefs(application)
    private val shanghaiZone = ZoneId.of("Asia/Shanghai")
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm:ss")

    private val _ui = MutableStateFlow(WatchlistUiState())
    val ui: StateFlow<WatchlistUiState> = _ui.asStateFlow()

    private var searchJob: Job? = null

    fun refresh() {
        viewModelScope.launch {
            val cfg = prefs.configFlow.first()
            _ui.value = _ui.value.copy(loading = true, error = null)
            try {
                val api = ApiClient.create(cfg)
                val data = api.watchlist(quotes = 1)
                val selected = _ui.value.selectedGroupId?.takeIf { id ->
                    data.groups.any { it.id == id }
                }
                _ui.value = _ui.value.copy(
                    loading = false,
                    result = data,
                    selectedGroupId = selected,
                    error = null,
                    lastRefreshAt = ZonedDateTime.now(shanghaiZone).format(timeFmt),
                    addTargetGroupIds = if (_ui.value.addTargetGroupIds.isEmpty() && data.groups.isNotEmpty()) {
                        setOf(data.groups.first().id)
                    } else {
                        _ui.value.addTargetGroupIds.filter { id ->
                            data.groups.any { it.id == id }
                        }.toSet().ifEmpty {
                            data.groups.firstOrNull()?.id?.let { setOf(it) } ?: emptySet()
                        }
                    },
                )
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(
                    loading = false,
                    error = e.message ?: e.javaClass.simpleName,
                )
            }
        }
    }

    fun selectGroup(id: Long?) {
        _ui.value = _ui.value.copy(selectedGroupId = id, trend = null, trendError = null)
    }

    fun setManagingGroups(v: Boolean) {
        _ui.value = _ui.value.copy(managingGroups = v)
    }

    fun visibleItems(): List<WatchlistItem> {
        val data = _ui.value.result ?: return emptyList()
        val gid = _ui.value.selectedGroupId
        return if (gid == null) {
            val seen = linkedSetOf<String>()
            buildList {
                for (g in data.groups) {
                    for (it in g.items) {
                        if (seen.add(it.symbol)) add(it)
                    }
                }
            }
        } else {
            data.groups.find { it.id == gid }?.items.orEmpty()
        }
    }

    fun createGroup(name: String) {
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                api.createWatchlistGroup(CreateWatchlistGroupRequest(name = name.trim()))
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun renameGroup(id: Long, name: String) {
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                api.updateWatchlistGroup(id, UpdateWatchlistGroupRequest(name = name.trim()))
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun deleteGroup(id: Long) {
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                api.deleteWatchlistGroup(id)
                if (_ui.value.selectedGroupId == id) {
                    _ui.value = _ui.value.copy(selectedGroupId = null)
                }
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun moveGroup(id: Long, up: Boolean) {
        val groups = _ui.value.result?.groups ?: return
        val idx = groups.indexOfFirst { it.id == id }
        if (idx < 0) return
        val swapWith = if (up) idx - 1 else idx + 1
        if (swapWith !in groups.indices) return
        val ids = groups.map { it.id }.toMutableList()
        val tmp = ids[idx]
        ids[idx] = ids[swapWith]
        ids[swapWith] = tmp
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                api.reorderWatchlistGroups(ReorderWatchlistGroupsRequest(ids))
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun deleteItem(itemId: Long) {
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                api.deleteWatchlistItem(itemId)
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun toggleAddTarget(groupId: Long) {
        val cur = _ui.value.addTargetGroupIds.toMutableSet()
        if (!cur.add(groupId)) cur.remove(groupId)
        _ui.value = _ui.value.copy(addTargetGroupIds = cur)
    }

    fun onSearchQuery(q: String) {
        _ui.value = _ui.value.copy(searchQuery = q)
        searchJob?.cancel()
        if (q.trim().length < 1) {
            _ui.value = _ui.value.copy(searchHits = emptyList(), searchLoading = false)
            return
        }
        searchJob = viewModelScope.launch {
            delay(280)
            _ui.value = _ui.value.copy(searchLoading = true)
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                val res = api.stocksSearch(q = q.trim(), limit = 20)
                _ui.value = _ui.value.copy(searchHits = res.items, searchLoading = false)
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(
                    searchHits = emptyList(),
                    searchLoading = false,
                    error = e.message ?: e.javaClass.simpleName,
                )
            }
        }
    }

    fun addSymbolToSelectedGroups(symbol: String) {
        val targets = _ui.value.addTargetGroupIds
        if (targets.isEmpty()) {
            _ui.value = _ui.value.copy(error = "请先勾选至少一个分组")
            return
        }
        viewModelScope.launch {
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                for (gid in targets) {
                    api.addWatchlistItem(gid, AddWatchlistItemRequest(symbol = symbol))
                }
                _ui.value = _ui.value.copy(searchQuery = "", searchHits = emptyList())
                refresh()
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(error = e.message ?: e.javaClass.simpleName)
            }
        }
    }

    fun loadTrend(force: Boolean = false) {
        val gid = _ui.value.selectedGroupId ?: return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(trendLoading = true, trendError = null)
            try {
                val api = ApiClient.create(prefs.configFlow.first())
                val out = api.watchlistGroupTrend(gid, force = force)
                _ui.value = _ui.value.copy(trendLoading = false, trend = out, trendError = null)
            } catch (e: Exception) {
                _ui.value = _ui.value.copy(
                    trendLoading = false,
                    trend = WatchlistGroupTrend(
                        groupId = gid,
                        ai = WatchlistTrendAi(
                            status = "error",
                            summary = e.message ?: e.javaClass.simpleName,
                        ),
                    ),
                    trendError = e.message ?: e.javaClass.simpleName,
                )
            }
        }
    }
}
