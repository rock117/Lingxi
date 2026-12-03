package com.lingxi.app.data.api

import com.lingxi.app.data.model.AiStatus
import com.lingxi.app.data.model.AssistantChatRequest
import com.lingxi.app.data.model.AssistantChatResponse
import com.lingxi.app.data.model.AssistantSession
import com.lingxi.app.data.model.AssistantSessionDetail
import com.lingxi.app.data.model.Condition
import com.lingxi.app.data.model.CreateConditionRequest
import com.lingxi.app.data.model.EtfShareGroupsResult
import com.lingxi.app.data.model.FundStatsMeta
import com.lingxi.app.data.model.FundStatsResult
import com.lingxi.app.data.model.HealthResponse
import com.lingxi.app.data.model.MsiResult
import com.lingxi.app.data.model.MttResult
import com.lingxi.app.data.model.NotificationItem
import com.lingxi.app.data.model.ScreenRequest
import com.lingxi.app.data.model.ScreenResult
import com.lingxi.app.data.model.SectorDetail
import com.lingxi.app.data.model.SectorMovers
import com.lingxi.app.data.model.SentimentAi
import com.lingxi.app.data.model.StockAnalyze
import com.lingxi.app.data.model.StockAnalyzeAi
import com.lingxi.app.data.model.StockAnalyzeTicks
import com.lingxi.app.data.model.StockSearchResult
import com.lingxi.app.data.model.StrategyDef
import com.lingxi.app.data.model.AddWatchlistItemRequest
import com.lingxi.app.data.model.CreateWatchlistGroupRequest
import com.lingxi.app.data.model.ReorderWatchlistGroupsRequest
import com.lingxi.app.data.model.ReorderWatchlistItemsRequest
import com.lingxi.app.data.model.UpdateConditionRequest
import com.lingxi.app.data.model.UpdateWatchlistGroupRequest
import com.lingxi.app.data.model.WatchlistGroup
import com.lingxi.app.data.model.WatchlistGroupTrend
import com.lingxi.app.data.model.WatchlistItem
import com.lingxi.app.data.model.WatchlistResult
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * 后端 REST 接口。
 *
 * 行情与通知一律走后端真实行情 / WebSocket 推送。
 */
interface LingxiApi {
    @GET("api/health")
    suspend fun health(): HealthResponse

    @GET("api/market/sentiment")
    suspend fun sentiment(
        @Query("days") days: Int = 5,
    ): MsiResult

    @GET("api/market/sentiment/ai")
    suspend fun sentimentAi(
        @Query("days") days: Int = 5,
        @Query("force") force: Boolean = false,
    ): SentimentAi

    @GET("api/market/mid-term-trend")
    suspend fun midTermTrend(): MttResult

    @GET("api/conditions")
    suspend fun listConditions(): List<Condition>

    @GET("api/conditions/{id}")
    suspend fun getCondition(@Path("id") id: Long): Condition

    @POST("api/conditions")
    suspend fun createCondition(@Body body: CreateConditionRequest): Condition

    @PUT("api/conditions/{id}")
    suspend fun updateCondition(
        @Path("id") id: Long,
        @Body body: UpdateConditionRequest,
    ): Condition

    @DELETE("api/conditions/{id}")
    suspend fun deleteCondition(@Path("id") id: Long)

    @GET("api/market/strategies")
    suspend fun listStrategies(): List<StrategyDef>

    @POST("api/market/screen")
    suspend fun screenPreview(@Body body: ScreenRequest): ScreenResult

    @GET("api/market/screen/{id}")
    suspend fun screenByCondition(
        @Path("id") id: Long,
        @Query("top_n") topN: Int = 50,
    ): ScreenResult

    @GET("api/market/stocks/search")
    suspend fun stocksSearch(
        @Query("q") q: String,
        @Query("limit") limit: Int = 20,
    ): StockSearchResult

    @GET("api/market/stock/analyze")
    suspend fun stockAnalyze(
        @Query("symbol") symbol: String,
        @Query("live_ticks") liveTicks: Boolean = false,
    ): StockAnalyze

    @GET("api/market/stock/analyze/ticks")
    suspend fun stockAnalyzeTicks(@Query("symbol") symbol: String): StockAnalyzeTicks

    @GET("api/market/stock/analyze/ai")
    suspend fun stockAnalyzeAi(
        @Query("symbol") symbol: String,
        @Query("dim") dim: String,
        @Query("force") force: Boolean = false,
    ): StockAnalyzeAi

    @GET("api/market/sectors/movers")
    suspend fun sectorMovers(
        @Query("top_n") topN: Int = 10,
        @Query("types") types: String? = "INDUSTRY,CONCEPT",
    ): SectorMovers

    @GET("api/market/sectors/detail")
    suspend fun sectorDetail(
        @Query("symbol") symbol: String,
    ): SectorDetail

    @GET("api/market/fund-stats/meta")
    suspend fun fundStatsMeta(): FundStatsMeta

    @GET("api/market/fund-stats")
    suspend fun fundStats(
        @Query("year") year: Int? = null,
        @Query("period") period: String? = null,
    ): FundStatsResult

    @GET("api/market/etf-share-groups")
    suspend fun etfShareGroups(
        @Query("granularity") granularity: String? = null,
        @Query("range") range: String? = null,
    ): EtfShareGroupsResult

    @GET("api/watchlist")
    suspend fun watchlist(@Query("quotes") quotes: Int = 1): WatchlistResult

    @POST("api/watchlist/groups")
    suspend fun createWatchlistGroup(@Body body: CreateWatchlistGroupRequest): WatchlistGroup

    @PUT("api/watchlist/groups/{id}")
    suspend fun updateWatchlistGroup(
        @Path("id") id: Long,
        @Body body: UpdateWatchlistGroupRequest,
    ): WatchlistGroup

    @DELETE("api/watchlist/groups/{id}")
    suspend fun deleteWatchlistGroup(@Path("id") id: Long)

    @POST("api/watchlist/groups/{id}/items")
    suspend fun addWatchlistItem(
        @Path("id") id: Long,
        @Body body: AddWatchlistItemRequest,
    ): WatchlistItem

    @DELETE("api/watchlist/items/{id}")
    suspend fun deleteWatchlistItem(@Path("id") id: Long)

    @POST("api/watchlist/groups/reorder")
    suspend fun reorderWatchlistGroups(@Body body: ReorderWatchlistGroupsRequest)

    @POST("api/watchlist/items/reorder")
    suspend fun reorderWatchlistItems(@Body body: ReorderWatchlistItemsRequest)

    @GET("api/watchlist/groups/{id}/ai/trend")
    suspend fun watchlistGroupTrend(
        @Path("id") id: Long,
        @Query("force") force: Boolean = false,
    ): WatchlistGroupTrend

    @GET("api/notifications")
    suspend fun listNotifications(
        @Query("unread") unread: Boolean? = null,
    ): List<NotificationItem>

    @POST("api/notifications/{id}/read")
    suspend fun markRead(@Path("id") id: Long): NotificationItem

    @DELETE("api/notifications/{id}")
    suspend fun deleteNotification(@Path("id") id: Long)

    @DELETE("api/notifications")
    suspend fun deleteAllNotifications()

    @GET("api/ai/status")
    suspend fun aiStatus(): AiStatus

    @GET("api/ai/sessions")
    suspend fun aiSessions(): List<AssistantSession>

    @GET("api/ai/sessions/{id}")
    suspend fun aiSession(@Path("id") id: Long): AssistantSessionDetail

    @DELETE("api/ai/sessions/{id}")
    suspend fun deleteAiSession(@Path("id") id: Long)

    @POST("api/ai/chat")
    suspend fun aiChat(@Body body: AssistantChatRequest): AssistantChatResponse
}
