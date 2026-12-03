use rocket::serde::json::Json;
use rocket::{delete, get, post, put};
use sea_orm::DatabaseConnection;

use super::ai::{self, GroupTrendAiOut};
use super::service::{
    self, AddItemIn, CreateGroupIn, ReorderGroupsIn, ReorderItemsIn, UpdateGroupIn, WatchlistGroupOut,
    WatchlistItemOut, WatchlistOut,
};
use crate::ai::AiClient;
use crate::error::AppResult;
use crate::market::miana::MianaClient;

/// `GET /api/watchlist?quotes=1`
#[get("/api/watchlist?<quotes>")]
pub async fn watchlist_list(
    db: &rocket::State<DatabaseConnection>,
    miana: &rocket::State<MianaClient>,
    quotes: Option<u8>,
) -> AppResult<Json<WatchlistOut>> {
    let with_quotes = quotes.unwrap_or(1) != 0;
    let out = service::list_watchlist(db.inner(), miana.inner(), with_quotes).await?;
    Ok(Json(out))
}

#[post("/api/watchlist/groups", data = "<input>")]
pub async fn watchlist_create_group(
    db: &rocket::State<DatabaseConnection>,
    input: Json<CreateGroupIn>,
) -> AppResult<Json<WatchlistGroupOut>> {
    let out = service::create_group(db.inner(), input.into_inner()).await?;
    Ok(Json(out))
}

#[put("/api/watchlist/groups/<id>", data = "<input>")]
pub async fn watchlist_update_group(
    db: &rocket::State<DatabaseConnection>,
    id: i64,
    input: Json<UpdateGroupIn>,
) -> AppResult<Json<WatchlistGroupOut>> {
    let out = service::update_group(db.inner(), id, input.into_inner()).await?;
    Ok(Json(out))
}

#[delete("/api/watchlist/groups/<id>")]
pub async fn watchlist_delete_group(
    db: &rocket::State<DatabaseConnection>,
    id: i64,
) -> AppResult<rocket::http::Status> {
    service::delete_group(db.inner(), id).await?;
    Ok(rocket::http::Status::NoContent)
}

#[post("/api/watchlist/groups/<id>/items", data = "<input>")]
pub async fn watchlist_add_item(
    db: &rocket::State<DatabaseConnection>,
    id: i64,
    input: Json<AddItemIn>,
) -> AppResult<Json<WatchlistItemOut>> {
    let out = service::add_item(db.inner(), id, input.into_inner()).await?;
    Ok(Json(out))
}

#[delete("/api/watchlist/items/<id>")]
pub async fn watchlist_delete_item(
    db: &rocket::State<DatabaseConnection>,
    id: i64,
) -> AppResult<rocket::http::Status> {
    service::delete_item(db.inner(), id).await?;
    Ok(rocket::http::Status::NoContent)
}

#[post("/api/watchlist/groups/reorder", data = "<input>")]
pub async fn watchlist_reorder_groups(
    db: &rocket::State<DatabaseConnection>,
    input: Json<ReorderGroupsIn>,
) -> AppResult<rocket::http::Status> {
    service::reorder_groups(db.inner(), input.into_inner()).await?;
    Ok(rocket::http::Status::NoContent)
}

#[post("/api/watchlist/items/reorder", data = "<input>")]
pub async fn watchlist_reorder_items(
    db: &rocket::State<DatabaseConnection>,
    input: Json<ReorderItemsIn>,
) -> AppResult<rocket::http::Status> {
    service::reorder_items(db.inner(), input.into_inner()).await?;
    Ok(rocket::http::Status::NoContent)
}

/// `GET /api/watchlist/groups/<id>/ai/trend?force=0`
#[get("/api/watchlist/groups/<id>/ai/trend?<force>")]
pub async fn watchlist_group_ai_trend(
    db: &rocket::State<DatabaseConnection>,
    miana: &rocket::State<MianaClient>,
    ai: &rocket::State<AiClient>,
    id: i64,
    force: Option<bool>,
) -> AppResult<Json<GroupTrendAiOut>> {
    let out = ai::analyze_group_trend(
        db.inner(),
        miana.inner(),
        ai.inner(),
        id,
        force.unwrap_or(false),
    )
    .await?;
    Ok(Json(out))
}
