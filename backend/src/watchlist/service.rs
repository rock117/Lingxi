//! 自选 CRUD。

use std::collections::{HashMap, HashSet};

use entity::{watchlist_group, watchlist_item};
use sea_orm::{
    ActiveModelTrait, ColumnTrait, DatabaseBackend, DatabaseConnection, EntityTrait,
    FromQueryResult, PaginatorTrait, QueryFilter, QueryOrder, Set, Statement, TransactionTrait,
};
use serde::{Deserialize, Serialize};

use super::quotes::{self, QuoteBrief};
use crate::error::{AppError, AppResult};
use crate::market::data_source;
use crate::market::miana::MianaClient;
use crate::market::session;

const MAX_GROUP_NAME_LEN: usize = 32;
const MAX_ITEMS_PER_GROUP: usize = 200;
const MAX_ITEMS_TOTAL: usize = 500;

#[derive(Debug, Serialize)]
pub struct WatchlistItemOut {
    pub id: i64,
    pub symbol: String,
    pub name: String,
    pub sort_order: i32,
    pub note: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub quote: Option<QuoteBrief>,
}

#[derive(Debug, Serialize)]
pub struct WatchlistGroupOut {
    pub id: i64,
    pub name: String,
    pub sort_order: i32,
    pub items: Vec<WatchlistItemOut>,
}

#[derive(Debug, Serialize)]
pub struct WatchlistOut {
    pub groups: Vec<WatchlistGroupOut>,
    pub all_symbols: Vec<String>,
}

#[derive(Debug, Deserialize)]
pub struct CreateGroupIn {
    pub name: String,
    pub sort_order: Option<i32>,
}

#[derive(Debug, Deserialize)]
pub struct UpdateGroupIn {
    pub name: Option<String>,
    pub sort_order: Option<i32>,
}

#[derive(Debug, Deserialize)]
pub struct AddItemIn {
    pub symbol: String,
}

#[derive(Debug, Deserialize)]
pub struct ReorderGroupsIn {
    pub group_ids: Vec<i64>,
}

#[derive(Debug, Deserialize)]
pub struct ReorderItemsIn {
    pub group_id: i64,
    pub item_ids: Vec<i64>,
}

fn normalize_name(name: &str) -> AppResult<String> {
    let n = name.trim();
    if n.is_empty() {
        return Err(AppError::BadRequest("组名不能为空".into()));
    }
    if n.chars().count() > MAX_GROUP_NAME_LEN {
        return Err(AppError::BadRequest(format!(
            "组名最多 {MAX_GROUP_NAME_LEN} 字"
        )));
    }
    Ok(n.to_string())
}

async fn ensure_default_group(db: &DatabaseConnection) -> AppResult<()> {
    let n = watchlist_group::Entity::find().count(db).await?;
    if n > 0 {
        return Ok(());
    }
    let now = session::shanghai_now_rfc3339();
    let m = watchlist_group::ActiveModel {
        name: Set("默认".into()),
        sort_order: Set(0),
        created_at: Set(now.clone()),
        updated_at: Set(now),
        ..Default::default()
    };
    m.insert(db).await?;
    Ok(())
}

async fn stock_exists(db: &DatabaseConnection, symbol: &str) -> AppResult<bool> {
    #[derive(Debug, FromQueryResult)]
    struct Row {
        n: i64,
    }
    let row = Row::find_by_statement(Statement::from_sql_and_values(
        DatabaseBackend::Postgres,
        r#"SELECT COUNT(*)::bigint AS n FROM sc_stock WHERE symbol = $1"#,
        [symbol.into()],
    ))
    .one(db)
    .await?;
    Ok(row.map(|r| r.n > 0).unwrap_or(false))
}

pub async fn list_watchlist(
    db: &DatabaseConnection,
    miana: &MianaClient,
    with_quotes: bool,
) -> AppResult<WatchlistOut> {
    ensure_default_group(db).await?;

    let groups = watchlist_group::Entity::find()
        .order_by_asc(watchlist_group::Column::SortOrder)
        .order_by_asc(watchlist_group::Column::Id)
        .all(db)
        .await?;

    let items = watchlist_item::Entity::find()
        .order_by_asc(watchlist_item::Column::SortOrder)
        .order_by_asc(watchlist_item::Column::Id)
        .all(db)
        .await?;

    let mut symbols: Vec<String> = items.iter().map(|i| i.symbol.clone()).collect();
    symbols.sort();
    symbols.dedup();

    let names = data_source::load_stock_names(db, &symbols)
        .await
        .unwrap_or_default();

    let quotes_map = if with_quotes {
        quotes::load_quotes(db, miana, &symbols).await
    } else {
        HashMap::new()
    };

    let mut by_group: HashMap<i64, Vec<WatchlistItemOut>> = HashMap::new();
    for it in items {
        let name = names.get(&it.symbol).cloned().unwrap_or_default();
        let quote = if with_quotes {
            quotes_map.get(&it.symbol).cloned()
        } else {
            None
        };
        by_group.entry(it.group_id).or_default().push(WatchlistItemOut {
            id: it.id,
            symbol: it.symbol,
            name,
            sort_order: it.sort_order,
            note: it.note,
            quote,
        });
    }

    let groups_out: Vec<WatchlistGroupOut> = groups
        .into_iter()
        .map(|g| WatchlistGroupOut {
            id: g.id,
            name: g.name,
            sort_order: g.sort_order,
            items: by_group.remove(&g.id).unwrap_or_default(),
        })
        .collect();

    Ok(WatchlistOut {
        groups: groups_out,
        all_symbols: symbols,
    })
}

pub async fn create_group(
    db: &DatabaseConnection,
    input: CreateGroupIn,
) -> AppResult<WatchlistGroupOut> {
    ensure_default_group(db).await?;
    let name = normalize_name(&input.name)?;
    let now = session::shanghai_now_rfc3339();
    let sort_order = if let Some(s) = input.sort_order {
        s
    } else {
        let max = watchlist_group::Entity::find()
            .order_by_desc(watchlist_group::Column::SortOrder)
            .one(db)
            .await?
            .map(|g| g.sort_order)
            .unwrap_or(-1);
        max + 1
    };
    let saved = watchlist_group::ActiveModel {
        name: Set(name),
        sort_order: Set(sort_order),
        created_at: Set(now.clone()),
        updated_at: Set(now),
        ..Default::default()
    }
    .insert(db)
    .await?;

    Ok(WatchlistGroupOut {
        id: saved.id,
        name: saved.name,
        sort_order: saved.sort_order,
        items: Vec::new(),
    })
}

pub async fn update_group(
    db: &DatabaseConnection,
    id: i64,
    input: UpdateGroupIn,
) -> AppResult<WatchlistGroupOut> {
    let m = watchlist_group::Entity::find_by_id(id)
        .one(db)
        .await?
        .ok_or(AppError::NotFound)?;
    let mut am: watchlist_group::ActiveModel = m.into();
    if let Some(name) = input.name {
        am.name = Set(normalize_name(&name)?);
    }
    if let Some(so) = input.sort_order {
        am.sort_order = Set(so);
    }
    am.updated_at = Set(session::shanghai_now_rfc3339());
    let saved = am.update(db).await?;

    let items = watchlist_item::Entity::find()
        .filter(watchlist_item::Column::GroupId.eq(id))
        .order_by_asc(watchlist_item::Column::SortOrder)
        .all(db)
        .await?;
    let symbols: Vec<String> = items.iter().map(|i| i.symbol.clone()).collect();
    let names = data_source::load_stock_names(db, &symbols)
        .await
        .unwrap_or_default();

    Ok(WatchlistGroupOut {
        id: saved.id,
        name: saved.name,
        sort_order: saved.sort_order,
        items: items
            .into_iter()
            .map(|it| WatchlistItemOut {
                id: it.id,
                name: names.get(&it.symbol).cloned().unwrap_or_default(),
                symbol: it.symbol,
                sort_order: it.sort_order,
                note: it.note,
                quote: None,
            })
            .collect(),
    })
}

pub async fn delete_group(db: &DatabaseConnection, id: i64) -> AppResult<()> {
    let n = watchlist_group::Entity::find().count(db).await?;
    if n <= 1 {
        return Err(AppError::BadRequest("至少保留一个分组".into()));
    }
    let res = watchlist_group::Entity::delete_by_id(id).exec(db).await?;
    if res.rows_affected == 0 {
        return Err(AppError::NotFound);
    }
    Ok(())
}

pub async fn add_item(
    db: &DatabaseConnection,
    group_id: i64,
    input: AddItemIn,
) -> AppResult<WatchlistItemOut> {
    let symbol = input.symbol.trim().to_uppercase();
    if symbol.is_empty() || symbol.len() > 32 {
        return Err(AppError::BadRequest("symbol 无效".into()));
    }
    let _g = watchlist_group::Entity::find_by_id(group_id)
        .one(db)
        .await?
        .ok_or(AppError::NotFound)?;

    if !stock_exists(db, &symbol).await? {
        return Err(AppError::BadRequest(format!("股票不存在：{symbol}")));
    }

    if let Some(existing) = watchlist_item::Entity::find()
        .filter(watchlist_item::Column::GroupId.eq(group_id))
        .filter(watchlist_item::Column::Symbol.eq(&symbol))
        .one(db)
        .await?
    {
        let names = data_source::load_stock_names(db, &[symbol.clone()])
            .await
            .unwrap_or_default();
        return Ok(WatchlistItemOut {
            id: existing.id,
            symbol: existing.symbol,
            name: names.get(&symbol).cloned().unwrap_or_default(),
            sort_order: existing.sort_order,
            note: existing.note,
            quote: None,
        });
    }

    let group_count = watchlist_item::Entity::find()
        .filter(watchlist_item::Column::GroupId.eq(group_id))
        .count(db)
        .await?;
    if group_count >= MAX_ITEMS_PER_GROUP as u64 {
        return Err(AppError::BadRequest(format!(
            "单组最多 {MAX_ITEMS_PER_GROUP} 只"
        )));
    }
    let total = watchlist_item::Entity::find().count(db).await?;
    if total >= MAX_ITEMS_TOTAL as u64 {
        return Err(AppError::BadRequest(format!(
            "自选合计最多 {MAX_ITEMS_TOTAL} 条"
        )));
    }

    let max_so = watchlist_item::Entity::find()
        .filter(watchlist_item::Column::GroupId.eq(group_id))
        .order_by_desc(watchlist_item::Column::SortOrder)
        .one(db)
        .await?
        .map(|i| i.sort_order)
        .unwrap_or(-1);

    let now = session::shanghai_now_rfc3339();
    let saved = watchlist_item::ActiveModel {
        group_id: Set(group_id),
        symbol: Set(symbol.clone()),
        sort_order: Set(max_so + 1),
        note: Set(None),
        created_at: Set(now),
        ..Default::default()
    }
    .insert(db)
    .await?;

    let names = data_source::load_stock_names(db, &[symbol.clone()])
        .await
        .unwrap_or_default();

    Ok(WatchlistItemOut {
        id: saved.id,
        symbol: saved.symbol,
        name: names.get(&symbol).cloned().unwrap_or_default(),
        sort_order: saved.sort_order,
        note: saved.note,
        quote: None,
    })
}

pub async fn delete_item(db: &DatabaseConnection, item_id: i64) -> AppResult<()> {
    let res = watchlist_item::Entity::delete_by_id(item_id).exec(db).await?;
    if res.rows_affected == 0 {
        return Err(AppError::NotFound);
    }
    Ok(())
}

pub async fn reorder_groups(db: &DatabaseConnection, input: ReorderGroupsIn) -> AppResult<()> {
    if input.group_ids.is_empty() {
        return Err(AppError::BadRequest("group_ids 不能为空".into()));
    }
    let txn = db.begin().await?;
    let now = session::shanghai_now_rfc3339();
    for (i, gid) in input.group_ids.iter().enumerate() {
        let Some(m) = watchlist_group::Entity::find_by_id(*gid).one(&txn).await? else {
            continue;
        };
        let mut am: watchlist_group::ActiveModel = m.into();
        am.sort_order = Set(i as i32);
        am.updated_at = Set(now.clone());
        am.update(&txn).await?;
    }
    txn.commit().await?;
    Ok(())
}

pub async fn reorder_items(db: &DatabaseConnection, input: ReorderItemsIn) -> AppResult<()> {
    if input.item_ids.is_empty() {
        return Err(AppError::BadRequest("item_ids 不能为空".into()));
    }
    let _g = watchlist_group::Entity::find_by_id(input.group_id)
        .one(db)
        .await?
        .ok_or(AppError::NotFound)?;
    let txn = db.begin().await?;
    for (i, iid) in input.item_ids.iter().enumerate() {
        let Some(m) = watchlist_item::Entity::find_by_id(*iid).one(&txn).await? else {
            continue;
        };
        if m.group_id != input.group_id {
            continue;
        }
        let mut am: watchlist_item::ActiveModel = m.into();
        am.sort_order = Set(i as i32);
        am.update(&txn).await?;
    }
    txn.commit().await?;
    Ok(())
}

pub async fn group_symbols(db: &DatabaseConnection, group_id: i64) -> AppResult<(String, Vec<String>)> {
    let g = watchlist_group::Entity::find_by_id(group_id)
        .one(db)
        .await?
        .ok_or(AppError::NotFound)?;
    let items = watchlist_item::Entity::find()
        .filter(watchlist_item::Column::GroupId.eq(group_id))
        .order_by_asc(watchlist_item::Column::SortOrder)
        .all(db)
        .await?;
    let mut seen = HashSet::new();
    let mut symbols = Vec::new();
    for it in items {
        if seen.insert(it.symbol.clone()) {
            symbols.push(it.symbol);
        }
    }
    Ok((g.name, symbols))
}
