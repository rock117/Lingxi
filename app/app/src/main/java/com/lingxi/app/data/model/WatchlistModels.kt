package com.lingxi.app.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class WatchlistQuote(
    val price: Double = 0.0,
    @SerialName("change_pct") val changePct: Double = 0.0,
    @SerialName("as_of") val asOf: String = "",
)

@Serializable
data class WatchlistItem(
    val id: Long = 0,
    val symbol: String = "",
    val name: String = "",
    @SerialName("sort_order") val sortOrder: Int = 0,
    val note: String? = null,
    val quote: WatchlistQuote? = null,
)

@Serializable
data class WatchlistGroup(
    val id: Long = 0,
    val name: String = "",
    @SerialName("sort_order") val sortOrder: Int = 0,
    val items: List<WatchlistItem> = emptyList(),
)

@Serializable
data class WatchlistResult(
    val groups: List<WatchlistGroup> = emptyList(),
    @SerialName("all_symbols") val allSymbols: List<String> = emptyList(),
)

@Serializable
data class CreateWatchlistGroupRequest(
    val name: String,
    @SerialName("sort_order") val sortOrder: Int? = null,
)

@Serializable
data class UpdateWatchlistGroupRequest(
    val name: String? = null,
    @SerialName("sort_order") val sortOrder: Int? = null,
)

@Serializable
data class AddWatchlistItemRequest(
    val symbol: String,
)

@Serializable
data class ReorderWatchlistGroupsRequest(
    @SerialName("group_ids") val groupIds: List<Long>,
)

@Serializable
data class ReorderWatchlistItemsRequest(
    @SerialName("group_id") val groupId: Long,
    @SerialName("item_ids") val itemIds: List<Long>,
)

@Serializable
data class WatchlistTrendRank(
    val symbol: String = "",
    val name: String = "",
    val rank: Int = 0,
    val trend: String = "flat",
    val score: Int = 0,
    val reason: String = "",
)

@Serializable
data class WatchlistTrendAi(
    val status: String = "pending",
    val summary: String = "",
    val bias: String = "unknown",
    val confidence: String = "unknown",
    val ranking: List<WatchlistTrendRank> = emptyList(),
)

@Serializable
data class WatchlistGroupTrend(
    @SerialName("group_id") val groupId: Long = 0,
    @SerialName("group_name") val groupName: String = "",
    @SerialName("trade_date") val tradeDate: String = "",
    @SerialName("symbol_count") val symbolCount: Int = 0,
    val ai: WatchlistTrendAi = WatchlistTrendAi(),
    @SerialName("ai_enabled") val aiEnabled: Boolean = false,
    @SerialName("ai_model") val aiModel: String? = null,
    val cached: Boolean = false,
)
