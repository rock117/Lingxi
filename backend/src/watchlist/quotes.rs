//! 自选报价：盘中优先实时截面 / Miana，否则日 K。

use std::collections::HashMap;

use sea_orm::{DatabaseBackend, DatabaseConnection, FromQueryResult, Statement};
use serde::Serialize;
use tracing::warn;

use crate::market::data_source;
use crate::market::miana::MianaClient;
use crate::market::realtime_store;
use crate::market::session;

#[derive(Debug, Clone, Serialize)]
pub struct QuoteBrief {
    pub price: f64,
    pub change_pct: f64,
    pub as_of: String,
}

/// 批量取现价与涨跌幅。
pub async fn load_quotes(
    db: &DatabaseConnection,
    miana: &MianaClient,
    symbols: &[String],
) -> HashMap<String, QuoteBrief> {
    let mut out = HashMap::new();
    if symbols.is_empty() {
        return out;
    }

    let trade_date = match latest_open_trade_date(db).await {
        Ok(d) => d,
        Err(e) => {
            warn!(error = %e, "自选报价：取交易日失败，回退日 K");
            return load_quotes_from_kline(db, symbols).await;
        }
    };

    // 1) 库内当日最新实时
    match load_latest_realtime(db, symbols, &trade_date).await {
        Ok(map) => out.extend(map),
        Err(e) => warn!(error = %e, "自选报价：读 realtime snapshot 失败"),
    }

    let missing: Vec<String> = symbols
        .iter()
        .filter(|s| !out.contains_key(s.as_str()))
        .cloned()
        .collect();

    // 2) 盘中缺的走 Miana
    if !missing.is_empty() && session::is_realtime_session_now() && miana.token_configured() {
        match miana.fetch_realtime_snapshots(&missing, &trade_date).await {
            Ok(snaps) => {
                if let Err(e) = realtime_store::insert_snapshots(db, &snaps).await {
                    warn!(error = %e, "自选报价：实时落库失败");
                }
                for s in snaps {
                    let change_pct = s.change_rate.unwrap_or_else(|| {
                        let pre = s.pre_close.unwrap_or(0.0);
                        if pre > 1e-10 {
                            (s.price - pre) / pre * 100.0
                        } else {
                            0.0
                        }
                    });
                    if s.price > 0.0 {
                        out.insert(
                            s.symbol,
                            QuoteBrief {
                                price: s.price,
                                change_pct,
                                as_of: s.fetched_at,
                            },
                        );
                    }
                }
            }
            Err(e) => warn!(error = %e, "自选报价：Miana 拉取失败"),
        }
    }

    // 3) 仍缺的用日 K
    let still: Vec<String> = symbols
        .iter()
        .filter(|s| !out.contains_key(s.as_str()))
        .cloned()
        .collect();
    if !still.is_empty() {
        out.extend(load_quotes_from_kline(db, &still).await);
    }

    out
}

async fn load_quotes_from_kline(
    db: &DatabaseConnection,
    symbols: &[String],
) -> HashMap<String, QuoteBrief> {
    let mut out = HashMap::new();
    for sym in symbols {
        match data_source::load_stock_latest_quote(db, sym).await {
            Ok(Some(q)) => {
                out.insert(
                    sym.clone(),
                    QuoteBrief {
                        price: q.close,
                        change_pct: q.change_pct,
                        as_of: q.date,
                    },
                );
            }
            Ok(None) => {}
            Err(e) => warn!(symbol = %sym, error = %e, "自选日 K 报价失败"),
        }
    }
    out
}

async fn latest_open_trade_date(db: &DatabaseConnection) -> Result<String, sea_orm::DbErr> {
    #[derive(Debug, FromQueryResult)]
    struct Row {
        trade_date: chrono::NaiveDate,
    }
    let as_of = session::shanghai_today_naive();
    let row = Row::find_by_statement(Statement::from_sql_and_values(
        DatabaseBackend::Postgres,
        r#"
SELECT trade_date
FROM sc_trade_calendar
WHERE is_open = TRUE AND trade_date <= $1
ORDER BY trade_date DESC
LIMIT 1
"#,
        [as_of.into()],
    ))
    .one(db)
    .await?;
    Ok(row
        .map(|r| r.trade_date.format("%Y-%m-%d").to_string())
        .unwrap_or_else(session::shanghai_today))
}

async fn load_latest_realtime(
    db: &DatabaseConnection,
    symbols: &[String],
    trade_date: &str,
) -> Result<HashMap<String, QuoteBrief>, sea_orm::DbErr> {
    #[derive(Debug, FromQueryResult)]
    struct Row {
        symbol: String,
        price: f64,
        pre_close: Option<f64>,
        change_rate: Option<f64>,
        fetched_at: String,
    }

    let rows = Row::find_by_statement(Statement::from_sql_and_values(
        DatabaseBackend::Postgres,
        r#"
SELECT DISTINCT ON (symbol)
    symbol,
    price,
    pre_close,
    change_rate,
    fetched_at
FROM market_realtime_snapshot
WHERE trade_date = $1
  AND symbol = ANY($2)
ORDER BY symbol, quote_ts DESC
"#,
        [trade_date.into(), symbols.to_vec().into()],
    ))
    .all(db)
    .await?;

    Ok(rows
        .into_iter()
        .filter(|r| r.price > 0.0)
        .map(|r| {
            let change_pct = r.change_rate.unwrap_or_else(|| {
                let pre = r.pre_close.unwrap_or(0.0);
                if pre > 1e-10 {
                    (r.price - pre) / pre * 100.0
                } else {
                    0.0
                }
            });
            (
                r.symbol,
                QuoteBrief {
                    price: r.price,
                    change_pct,
                    as_of: r.fetched_at,
                },
            )
        })
        .collect())
}
