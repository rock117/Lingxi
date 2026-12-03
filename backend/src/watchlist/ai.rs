//! 分组走势 AI 排名。规范：`docs/watchlist.md` §3.3。

use std::collections::HashMap;
use std::sync::{Mutex, OnceLock};
use std::time::{Duration, Instant};

use sea_orm::DatabaseConnection;
use serde::{Deserialize, Serialize};
use serde_json::json;
use tracing::warn;

use super::quotes;
use super::service;
use crate::ai::AiClient;
use crate::error::{AppError, AppResult};
use crate::market::data_source;
use crate::market::miana::MianaClient;
use crate::market::result_cache;
use crate::market::stock_analyze;
use crate::market::session;

const AI_MAX_SYMBOLS: usize = 20;
const AI_CACHE_TTL: Duration = Duration::from_secs(30 * 60);

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TrendRankItem {
    pub symbol: String,
    pub name: String,
    pub rank: i32,
    /// up | flat | down
    pub trend: String,
    pub score: i32,
    pub reason: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct GroupTrendAi {
    pub status: String,
    pub summary: String,
    pub bias: String,
    pub confidence: String,
    pub ranking: Vec<TrendRankItem>,
}

#[derive(Debug, Clone, Serialize)]
pub struct GroupTrendAiOut {
    pub group_id: i64,
    pub group_name: String,
    pub trade_date: String,
    pub symbol_count: usize,
    pub ai: GroupTrendAi,
    pub ai_enabled: bool,
    pub ai_model: Option<String>,
    pub cached: bool,
}

#[derive(Debug, Deserialize)]
struct ModelOut {
    summary: Option<String>,
    bias: Option<String>,
    confidence: Option<String>,
    ranking: Option<Vec<ModelRank>>,
}

#[derive(Debug, Deserialize)]
struct ModelRank {
    symbol: Option<String>,
    rank: Option<i32>,
    trend: Option<String>,
    score: Option<i32>,
    reason: Option<String>,
}

struct AiCache {
    map: HashMap<String, (Instant, GroupTrendAi)>,
}

fn ai_cache() -> &'static Mutex<AiCache> {
    static C: OnceLock<Mutex<AiCache>> = OnceLock::new();
    C.get_or_init(|| Mutex::new(AiCache { map: HashMap::new() }))
}

fn cache_key(group_id: i64, trade_date: &str, symbols: &[String]) -> String {
    let mut s = symbols.to_vec();
    s.sort();
    format!("{group_id}|{trade_date}|{}", s.join(","))
}

fn strip_code_fence(raw: &str) -> String {
    let t = raw.trim();
    if let Some(rest) = t.strip_prefix("```") {
        let rest = rest
            .trim_start_matches("json")
            .trim_start_matches("JSON")
            .trim_start();
        if let Some(end) = rest.rfind("```") {
            return rest[..end].trim().to_string();
        }
        return rest.trim().to_string();
    }
    t.to_string()
}

fn normalize_bias(s: &str) -> String {
    match s.trim().to_ascii_lowercase().as_str() {
        "bullish" | "偏多" | "多" => "bullish".into(),
        "bearish" | "偏空" | "空" => "bearish".into(),
        "neutral" | "中性" => "neutral".into(),
        _ => "unknown".into(),
    }
}

fn normalize_confidence(s: &str) -> String {
    match s.trim().to_ascii_lowercase().as_str() {
        "high" | "高" => "high".into(),
        "medium" | "中" | "mid" => "medium".into(),
        "low" | "低" => "low".into(),
        _ => "unknown".into(),
    }
}

fn normalize_trend(s: &str) -> String {
    match s.trim().to_ascii_lowercase().as_str() {
        "up" | "涨" | "偏多" | "上行" => "up".into(),
        "down" | "跌" | "偏空" | "下行" => "down".into(),
        "flat" | "平" | "震荡" | "中性" => "flat".into(),
        _ => "flat".into(),
    }
}

fn parse_model(
    raw: &str,
    symbols: &[String],
    names: &HashMap<String, String>,
) -> GroupTrendAi {
    let cleaned = strip_code_fence(raw);
    let Ok(m) = serde_json::from_str::<ModelOut>(&cleaned) else {
        return GroupTrendAi {
            status: "error".into(),
            summary: "模型输出无法解析。".into(),
            bias: "unknown".into(),
            confidence: "unknown".into(),
            ranking: Vec::new(),
        };
    };

    let mut by_sym: HashMap<String, ModelRank> = HashMap::new();
    for r in m.ranking.unwrap_or_default() {
        if let Some(sym) = r.symbol.as_ref().map(|s| s.trim().to_uppercase()) {
            if !sym.is_empty() {
                by_sym.insert(sym, r);
            }
        }
    }

    let mut ranking: Vec<TrendRankItem> = symbols
        .iter()
        .enumerate()
        .map(|(i, sym)| {
            let hit = by_sym.get(sym);
            TrendRankItem {
                symbol: sym.clone(),
                name: names.get(sym).cloned().unwrap_or_default(),
                rank: hit.and_then(|h| h.rank).unwrap_or((i + 1) as i32),
                trend: normalize_trend(hit.and_then(|h| h.trend.as_deref()).unwrap_or("flat")),
                score: hit.and_then(|h| h.score).unwrap_or(50).clamp(0, 100),
                reason: hit
                    .and_then(|h| h.reason.clone())
                    .unwrap_or_else(|| "依据不足".into()),
            }
        })
        .collect();
    ranking.sort_by_key(|r| r.rank);
    for (i, r) in ranking.iter_mut().enumerate() {
        r.rank = (i + 1) as i32;
    }

    let summary = m.summary.unwrap_or_default().trim().to_string();
    if summary.is_empty() {
        GroupTrendAi {
            status: "error".into(),
            summary: "模型返回空 summary。".into(),
            bias: "unknown".into(),
            confidence: "unknown".into(),
            ranking,
        }
    } else {
        GroupTrendAi {
            status: "ready".into(),
            summary,
            bias: normalize_bias(m.bias.as_deref().unwrap_or("")),
            confidence: normalize_confidence(m.confidence.as_deref().unwrap_or("")),
            ranking,
        }
    }
}

pub async fn analyze_group_trend(
    db: &DatabaseConnection,
    miana: &MianaClient,
    ai: &AiClient,
    group_id: i64,
    force: bool,
) -> AppResult<GroupTrendAiOut> {
    let (group_name, symbols) = service::group_symbols(db, group_id).await?;
    if symbols.is_empty() {
        return Err(AppError::BadRequest("该分组没有股票".into()));
    }
    if symbols.len() > AI_MAX_SYMBOLS {
        return Err(AppError::BadRequest(format!(
            "分组股票超过 {AI_MAX_SYMBOLS} 只，请拆组后再分析"
        )));
    }

    let trade_date = session::shanghai_today();
    let key = cache_key(group_id, &trade_date, &symbols);

    if !ai.enabled() {
        return Ok(GroupTrendAiOut {
            group_id,
            group_name,
            trade_date,
            symbol_count: symbols.len(),
            ai: GroupTrendAi {
                status: "disabled".into(),
                summary: "AI 未启用：请配置 AI_API_KEY。".into(),
                bias: "unknown".into(),
                confidence: "unknown".into(),
                ranking: Vec::new(),
            },
            ai_enabled: false,
            ai_model: None,
            cached: false,
        });
    }

    if !force {
        if let Ok(g) = ai_cache().lock() {
            if let Some((t, v)) = g.map.get(&key) {
                if t.elapsed() < AI_CACHE_TTL {
                    return Ok(GroupTrendAiOut {
                        group_id,
                        group_name,
                        trade_date,
                        symbol_count: symbols.len(),
                        ai: v.clone(),
                        ai_enabled: true,
                        ai_model: Some(ai.model_name().to_string()),
                        cached: true,
                    });
                }
            }
        }
    }

    let names = data_source::load_stock_names(db, &symbols)
        .await
        .unwrap_or_default();
    let quotes_map = quotes::load_quotes(db, miana, &symbols).await;

    let mut stocks = Vec::new();
    for sym in &symbols {
        let short_term = stock_analyze::short_term_facts_compact(db, sym)
            .await
            .unwrap_or_else(|e| json!({ "error": e.to_string() }));
        stocks.push(json!({
            "symbol": sym,
            "name": names.get(sym).cloned().unwrap_or_default(),
            "quote": quotes_map.get(sym),
            "short_term": short_term,
        }));
    }

    let market = match result_cache::get_latest_msi(db).await {
        Ok(Some(msi)) => Some(json!({
            "msi_today": msi.today.value,
            "msi_recent": msi.recent.value,
            "msi_date": msi.today.date,
        })),
        _ => None,
    };

    let payload = json!({
        "group_id": group_id,
        "group_name": group_name,
        "trade_date": trade_date,
        "stocks": stocks,
        "market": market,
    });

    let system = crate::ai::prompts::watchlist_group_trend_system();
    let user = format!(
        "请根据下列自选分组 JSON，给出组内相对涨跌倾向排名与理由，只输出 JSON：\n{}",
        serde_json::to_string_pretty(&payload).unwrap_or_default()
    );

    let insight = match ai.chat(&system, &user).await {
        Ok(raw) => parse_model(&raw, &symbols, &names),
        Err(e) => {
            warn!(error = %e, group_id, "分组走势 AI 失败");
            GroupTrendAi {
                status: "error".into(),
                summary: format!("AI 分析失败：{e}"),
                bias: "unknown".into(),
                confidence: "unknown".into(),
                ranking: Vec::new(),
            }
        }
    };

    if insight.status == "ready" {
        if let Ok(mut g) = ai_cache().lock() {
            g.map.insert(key, (Instant::now(), insight.clone()));
        }
    }

    Ok(GroupTrendAiOut {
        group_id,
        group_name,
        trade_date,
        symbol_count: symbols.len(),
        ai: insight,
        ai_enabled: true,
        ai_model: Some(ai.model_name().to_string()),
        cached: false,
    })
}
