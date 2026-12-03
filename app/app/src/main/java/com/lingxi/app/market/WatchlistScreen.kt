package com.lingxi.app.market

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lingxi.app.data.model.StockSearchHit
import com.lingxi.app.data.model.WatchlistGroup
import com.lingxi.app.data.model.WatchlistItem
import com.lingxi.app.data.model.WatchlistTrendRank
import com.lingxi.app.ui.QuoteColors
import com.lingxi.app.viewmodel.WatchlistViewModel

@Composable
fun WatchlistScreen(
    viewModel: WatchlistViewModel,
    onOpenStock: (String) -> Unit,
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WatchlistGroup?>(null) }
    var newGroupName by remember { mutableStateOf("") }
    var showNewGroup by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (ui.result == null) viewModel.refresh()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("自选股", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    buildString {
                        append("手动刷新报价")
                        ui.lastRefreshAt?.let { append(" · $it") }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { showAdd = !showAdd }) {
                Icon(
                    if (showAdd) Icons.Default.Close else Icons.Default.Add,
                    contentDescription = "加股",
                )
            }
            IconButton(onClick = { viewModel.refresh() }, enabled = !ui.loading) {
                Icon(Icons.Default.Refresh, contentDescription = "刷新")
            }
        }

        if (ui.loading && ui.result == null) {
            CircularProgressIndicator(modifier = Modifier.padding(48.dp))
        } else if (ui.error != null && ui.result == null) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(ui.error ?: "", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { viewModel.refresh() }) { Text("重试") }
            }
        } else if (ui.managingGroups) {
            GroupManagePanel(
                groups = ui.result?.groups.orEmpty(),
                onBack = { viewModel.setManagingGroups(false) },
                onNew = { showNewGroup = true },
                onRename = { renameTarget = it },
                onDelete = { viewModel.deleteGroup(it.id) },
                onMove = { g, up -> viewModel.moveGroup(g.id, up) },
            )
        } else {
            if (ui.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            ui.error?.let { err ->
                Text(
                    err,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }

            GroupChips(
                groups = ui.result?.groups.orEmpty(),
                selectedId = ui.selectedGroupId,
                onSelect = { viewModel.selectGroup(it) },
                onManage = { viewModel.setManagingGroups(true) },
            )

            if (showAdd) {
                AddStockPanel(
                    query = ui.searchQuery,
                    hits = ui.searchHits,
                    loading = ui.searchLoading,
                    groups = ui.result?.groups.orEmpty(),
                    selectedIds = ui.addTargetGroupIds,
                    onQuery = viewModel::onSearchQuery,
                    onToggleGroup = viewModel::toggleAddTarget,
                    onPick = {
                        viewModel.addSymbolToSelectedGroups(it)
                        showAdd = false
                    },
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            val gid = ui.selectedGroupId
            val listItems = viewModel.visibleItems()

            LazyColumn(modifier = Modifier.weight(1f)) {
                if (gid != null) {
                    item(key = "trend-actions") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { viewModel.loadTrend(force = false) },
                                enabled = !ui.trendLoading,
                            ) {
                                Text(if (ui.trendLoading) "分析中…" else "走势分析")
                            }
                            if (ui.trend?.ai?.status == "ready" || ui.trend?.ai?.status == "error") {
                                TextButton(
                                    onClick = { viewModel.loadTrend(force = true) },
                                    enabled = !ui.trendLoading,
                                ) { Text("重新生成") }
                            }
                        }
                    }
                    ui.trend?.let { trend ->
                        item(key = "trend-panel") {
                            TrendPanel(
                                summary = trend.ai.summary,
                                bias = trend.ai.bias,
                                confidence = trend.ai.confidence,
                                ranking = trend.ai.ranking,
                                aiModel = trend.aiModel,
                            )
                        }
                    }
                }

                if (listItems.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            "暂无股票，点右上角 + 添加",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                } else {
                    item(key = "list-title") {
                        Text(
                            "标的列表",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
                        )
                    }
                    items(listItems, key = { "row-${it.id}-${it.symbol}" }) { item ->
                        WatchlistRow(
                            item = item,
                            showDelete = false,
                            onOpen = { onOpenStock(item.symbol) },
                            onDelete = {},
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
                item(key = "bottom-pad") { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    if (showNewGroup) {
        AlertDialog(
            onDismissRequest = { showNewGroup = false },
            title = { Text("新建分组") },
            text = {
                OutlinedTextField(
                    value = newGroupName,
                    onValueChange = { newGroupName = it },
                    singleLine = true,
                    label = { Text("组名") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.createGroup(newGroupName)
                    newGroupName = ""
                    showNewGroup = false
                }) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showNewGroup = false }) { Text("取消") }
            },
        )
    }

    renameTarget?.let { g ->
        var name by remember(g.id) { mutableStateOf(g.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("重命名") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("组名") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameGroup(g.id, name)
                    renameTarget = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun GroupChips(
    groups: List<WatchlistGroup>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    onManage: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selectedId == null,
            onClick = { onSelect(null) },
            label = { Text("全部") },
        )
        groups.forEach { g ->
            FilterChip(
                selected = selectedId == g.id,
                onClick = { onSelect(g.id) },
                label = { Text("${g.name} (${g.items.size})") },
            )
        }
        FilterChip(
            selected = false,
            onClick = onManage,
            label = { Text("管理") },
        )
    }
}

@Composable
private fun GroupManagePanel(
    groups: List<WatchlistGroup>,
    onBack: () -> Unit,
    onNew: () -> Unit,
    onRename: (WatchlistGroup) -> Unit,
    onDelete: (WatchlistGroup) -> Unit,
    onMove: (WatchlistGroup, Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("完成") }
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onNew) { Text("新建分组") }
        }
        LazyColumn {
            items(groups, key = { it.id }) { g ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(g.name, fontWeight = FontWeight.Medium)
                        Text(
                            "${g.items.size} 只",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onMove(g, true) }) {
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = "上移")
                    }
                    IconButton(onClick = { onMove(g, false) }) {
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = "下移")
                    }
                    TextButton(onClick = { onRename(g) }) { Text("改名") }
                    IconButton(onClick = { onDelete(g) }) {
                        Icon(Icons.Default.Delete, contentDescription = "删除")
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun AddStockPanel(
    query: String,
    hits: List<StockSearchHit>,
    loading: Boolean,
    groups: List<WatchlistGroup>,
    selectedIds: Set<Long>,
    onQuery: (String) -> Unit,
    onToggleGroup: (Long) -> Unit,
    onPick: (String) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("加入分组", style = MaterialTheme.typography.labelMedium)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                groups.forEach { g ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { onToggleGroup(g.id) },
                    ) {
                        Checkbox(
                            checked = selectedIds.contains(g.id),
                            onCheckedChange = { onToggleGroup(g.id) },
                        )
                        Text(g.name, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("搜索代码 / 名称") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {}),
            )
            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            hits.take(12).forEach { hit ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onPick(hit.symbol) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(hit.name.ifBlank { hit.symbol }, fontWeight = FontWeight.Medium)
                        Text(
                            hit.symbol,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("加入", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun WatchlistRow(
    item: WatchlistItem,
    showDelete: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val q = item.quote
    val chg = q?.changePct
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.name.ifBlank { item.symbol }, fontWeight = FontWeight.Medium)
            Text(
                item.symbol,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                q?.let { "%.2f".format(it.price) } ?: "—",
                fontWeight = FontWeight.SemiBold,
                color = chg?.let { QuoteColors.of(it) } ?: MaterialTheme.colorScheme.onSurface,
            )
            Text(
                chg?.let { "%+.2f%%".format(it) } ?: "—",
                style = MaterialTheme.typography.labelMedium,
                color = chg?.let { QuoteColors.of(it) }
                    ?: MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (showDelete) {
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = "移除",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun TrendPanel(
    summary: String,
    bias: String,
    confidence: String,
    ranking: List<WatchlistTrendRank>,
    aiModel: String?,
) {
    val biasLabel = when (bias) {
        "bullish" -> "偏多"
        "bearish" -> "偏空"
        "neutral" -> "中性"
        else -> null
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 1.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("走势分析", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (!aiModel.isNullOrBlank()) {
                    Text(
                        aiModel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                "组内排名 · 共 ${ranking.size} 只（每只含理由）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                biasLabel?.let {
                    Text(
                        it,
                        fontWeight = FontWeight.SemiBold,
                        color = when (bias) {
                            "bullish" -> QuoteColors.Up
                            "bearish" -> QuoteColors.Down
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                when (confidence) {
                    "high" -> Text("高置信", style = MaterialTheme.typography.labelMedium)
                    "medium" -> Text("中置信", style = MaterialTheme.typography.labelMedium)
                    "low" -> Text("低置信", style = MaterialTheme.typography.labelMedium)
                }
            }
            Text(
                summary.ifBlank { "暂无结论" },
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
            )
            if (ranking.isEmpty()) {
                Text(
                    "暂无个股排名，请重新生成",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            ranking.forEach { r ->
                val trendLabel = when (r.trend) {
                    "up" -> "偏强"
                    "down" -> "偏弱"
                    else -> "震荡"
                }
                val trendColor = when (r.trend) {
                    "up" -> QuoteColors.Up
                    "down" -> QuoteColors.Down
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "#${r.rank} ${r.name.ifBlank { r.symbol }}",
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            r.symbol,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Text(
                            trendLabel,
                            color = trendColor,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    Text(
                        r.reason.ifBlank { "暂无理由" },
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(top = 6.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    )
                }
            }
        }
    }
}
