# 自选股与分组

> 状态：**M1+M2 已实现**（分析页星标待补）。  
> 约定：单租户（与 `condition` / 助手会话一致，无 `user_id`）；一只股票可属于多个分组；入口在 App「更多」。

关联：`docs/api_auth.md`、`docs/ai.md`、`docs/assistant.md`（P2 自选上下文可后续接本模块）。

---

## 1. 目标

1. 维护自选股票列表；支持分组**新建 / 重命名 / 删除 / 排序**；同一 `symbol` 可出现在多个分组。  
2. 列表展示**名称、现价、涨跌幅**；报价走现有实时源，**不自动轮询**，由用户下拉/按钮**手动刷新**。  
3. 数据落服务端 PostgreSQL，多端/重装可恢复（个人单库）。  
4. **分组走势 AI**：对**当前分组**内股票做短线走势综合分析，输出**相对涨跌倾向排名**及每只理由（手动触发）。

非目标（首期不做）：

- 多用户账号隔离  
- 列表自动定时刷新 / WebSocket 推送报价（需要时再开）  
- 持仓成本 / 笔记 / 到价提醒（可后续挂 `condition`）  
- 拖拽排序跨设备冲突解决（首期仅 `sort_order` 整数）  
- 「全部」虚拟组上的 AI 排名（组过大、成本高；仅真实 `group_id`）  
- 绝对点位 / 目标价 / 买卖指令

---

## 2. 数据模型

```
watchlist_group 1───* watchlist_item
                         │
                         └── symbol → sc_stock（逻辑关联，不强制 FK）
```

### 2.1 `watchlist_group`

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | BIGSERIAL PK | |
| `name` | TEXT NOT NULL | 组名，如「核心」「题材」 |
| `sort_order` | INT NOT NULL DEFAULT 0 | 组排序，升序 |
| `created_at` / `updated_at` | TEXT NOT NULL | RFC3339 或现有 condition 同风格字符串 |

系统启动或首次访问时若不存在任何组，自动插入一个默认组：`name='默认'`，`sort_order=0`。  
「全部」为**虚拟视图**（API 聚合去重），不落库。

### 2.2 `watchlist_item`

| 列 | 类型 | 说明 |
|---|---|---|
| `id` | BIGSERIAL PK | |
| `group_id` | BIGINT NOT NULL REFERENCES watchlist_group(id) ON DELETE CASCADE | |
| `symbol` | TEXT NOT NULL | 如 `600519.SH`，与全站一致 |
| `sort_order` | INT NOT NULL DEFAULT 0 | 组内排序 |
| `note` | TEXT | 可选短备注，首期可空 |
| `created_at` | TEXT NOT NULL | |

约束：

- `UNIQUE (group_id, symbol)` — 同组不重复  
- 不同组可重复同一 `symbol`（多分组）  
- `symbol` 写入前校验存在于 `sc_stock`（或搜索接口命中）

索引：`idx_watchlist_item_group (group_id, sort_order)`；`idx_watchlist_item_symbol (symbol)`（便于「某股在哪些组」）。

---

## 3. API

前缀：`/api/watchlist`（或 `/api/market/watchlist`；推荐独立前缀，与行情只读区分）。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/watchlist` | 全量：各组 + 组内标的；`?quotes=1` 时附带现价摘要 |
| POST | `/api/watchlist/groups` | 建组 `{ name, sort_order? }` |
| PATCH | `/api/watchlist/groups/{id}` | 改名 / 改 `sort_order` |
| DELETE | `/api/watchlist/groups/{id}` | 删组（级联删组内项）；禁止删最后一个组时可 400 |
| POST | `/api/watchlist/groups/{id}/items` | 加股 `{ symbol }`；已存在则 200 幂等或 409 |
| DELETE | `/api/watchlist/items/{id}` | 按 item id 移除（只影响该组） |
| POST | `/api/watchlist/items/reorder` | `{ group_id, item_ids: [...] }` 写回组内顺序 |
| POST | `/api/watchlist/groups/reorder` | `{ group_ids: [...] }` |
| GET | `/api/watchlist/groups/{id}/ai/trend?force=0` | 分组走势 AI 排名（见 §3.3） |

### 3.1 列表响应（节选）

```json
{
  "groups": [
    {
      "id": 1,
      "name": "默认",
      "sort_order": 0,
      "items": [
        {
          "id": 10,
          "symbol": "600519.SH",
          "name": "贵州茅台",
          "sort_order": 0,
          "quote": {
            "price": 1680.0,
            "change_pct": 1.2,
            "as_of": "..."
          }
        }
      ]
    }
  ],
  "all_symbols": ["600519.SH"]
}
```

- `all_symbols`：跨组去重，供「全部」Tab。  
- `quote`：列表默认带报价（或固定 `quotes=1`）。盘中：`market_realtime_snapshot` / Miana 批量（单次上限按现有 Miana 个股 realtime，通常 20，超限分批）。非盘中：日 K 最新收盘价 + 相对昨收涨跌幅。字段至少：`price`、`change_pct`、`as_of`。  
- App **仅手动刷新**（下拉或顶栏刷新）再打一次列表接口；不做进页后定时轮询。  
- 加股入口复用 `GET /api/market/stocks/search`。

### 3.2 鉴权

与 `docs/api_auth.md` 一致：写接口必须鉴权；读列表建议同样鉴权。首期若 Key 未落地，行为与 `condition` CRUD 现状对齐。  
分组 AI 与个股 `stock/analyze` 同级：**更严限流**（建议独立配额）。

### 3.3 分组走势 AI

```
GET /api/watchlist/groups/{id}/ai/trend?force=0
```

**流程**

```
组内 symbols（≤ AI_MAX，默认 20）
        │
        ▼
逐只拼短线事实（复用 stock_analyze 的 short_term 构建：近 N 日涨跌、MA、量能、RSI 等）
  + 可选拼入当日 MSI 摘要作大盘背景
        │
        ▼
一次大模型调用 → 组内相对排名 JSON
        │
        ▼
进程内缓存（键：group_id + trade_date + symbols 指纹；TTL ~30min；force=1 跳过）
```

**硬限制**

| 项 | 值 |
|---|---|
| 参与 AI 的组内上限 | **20**（超出返回 400，提示先拆组或删减） |
| 空组 | 400 |
| 无 `AI_API_KEY` | `ai.status=disabled` |

**模型输入（事实，禁止模型编造）**：每只 `{ symbol, name, quote?, short_term 摘要字段 }`；可选 `market: { msi_today, msi_recent }`。不传新闻/基本面全文（首期专注短线走势；基本面可二期加开关）。

**模型输出（单 JSON）**

```json
{
  "summary": "2～4 句组内整体结论",
  "bias": "bullish|neutral|bearish",
  "confidence": "high|medium|low",
  "ranking": [
    {
      "symbol": "600519.SH",
      "rank": 1,
      "trend": "up|flat|down",
      "score": 0,
      "reason": "一两句依据，须能被事实字段支撑"
    }
  ]
}
```

- `ranking` **必须**覆盖组内全部参与标的，每只有非空 `reason`；`rank` 从 1 开始（1 = 组内相对更偏强/更可能偏多）。服务端会按组内 symbols 补齐遗漏项。  
- `score` 可选 0～100，仅表示**组内相对**强弱，非绝对胜率。  
- 提示词：`backend/config/ai_prompts.toml` → `[watchlist_group_trend]`；口径对齐个股 short_term（禁止编造 MACD 等未提供字段）。

**HTTP 响应包装**

```json
{
  "group_id": 1,
  "group_name": "核心",
  "trade_date": "2026-12-03",
  "symbol_count": 8,
  "ai": { "status": "ready|disabled|error", "summary": "...", "bias": "...", "confidence": "...", "ranking": [ ... ] },
  "ai_enabled": true,
  "ai_model": "...",
  "cached": false
}
```

---

## 4. App

### 4.1 入口

[`MoreScreen.kt`](app/app/src/main/java/com/lingxi/app/market/MoreScreen.kt) 增加「自选股」菜单项 → `WatchlistScreen`（与财报统计、宽基 ETF 同级），**不**新增底部 Tab。

### 4.2 页面结构

1. 顶部分组 Chip / Tab：`全部` | 各组名 |「管理分组」  
2. 列表行：名称、代码、**现价、涨跌幅**（涨红跌绿，与分析页口径一致）；点进「分析」页（传 `symbol`）  
3. 顶栏刷新 / 下拉刷新：重新拉 `GET /watchlist`（含报价）；展示「上次刷新时间」  
4. **真实分组**（非「全部」）顶栏或列表上方：「走势分析」按钮 → 调 §3.3；结果区展示组 `summary` + 按 `rank` 排序的列表（趋势标签 + 理由）；可「重新生成」  
5. FAB / 顶栏「+」：搜索加股 → 勾选目标分组（可多选组一次加入）  
6. **管理分组**页（M1 必备）：新建、重命名、删除（至少保留一个组；删组级联清空该组标的，其它组不受影响）、上移/下移或拖拽改 `sort_order`  
7. 组内：左滑删除（只删当前组的 item）、长按排序（可选二期）

### 4.3 状态

- `WatchlistViewModel`（或挂在 `MarketViewModel` 旁独立 VM）  
- 进入页拉取 `GET /watchlist?quotes=1`；下拉刷新  
- 本地短缓存可选，以服务端为准

### 4.4 分析页联动（建议同期或紧随）

[`StockAnalyzeScreen`](app/app/src/main/java/com/lingxi/app/condition/StockAnalyzeScreen.kt) 顶栏星标：当前股是否已在任一自选组；点开勾选加入/移出各组。

---

## 5. 后端落点

| 项 | 位置 |
|---|---|
| Migration | `backend/migrations/YYYYMMDD_watchlist.sql` |
| Entity | `backend/entity/src/watchlist_group.rs`、`watchlist_item.rs` |
| 业务 + 路由 | `backend/src/watchlist/`（`mod.rs` + `routes.rs`）或 `market/watchlist.rs` |
| 注册 | [`main.rs`](backend/src/main.rs) `routes!` |
| 报价批查 | 复用 `data_source` / `realtime_cache` / Miana 批量；超过 20 只分批 |

---

## 6. 实现分期

| 期 | 内容 |
|---|---|
| **M1** | 表 + CRUD API + 更多入口列表（现价+涨跌幅，手动刷新）+ 搜索加股 + 多组勾选 |
| **M2** | 分组走势 AI 排名（§3.3）+ App 结果卡；分析页星标；组/项排序 |
| **M3** | 助手 tool 读自选上下文（`docs/assistant.md` P2）；可选 AI 事实包加入基本面摘要 |

---

## 7. 关键约束

- 单组标的建议软上限 200；全库软上限 500（超限 400，防误刷）。  
- **AI 排名**：单组参与标的硬上限 **20**；「全部」不提供该按钮。  
- 组名长度 ≤ 32；禁止空名。  
- 删组：至少保留一个组。
