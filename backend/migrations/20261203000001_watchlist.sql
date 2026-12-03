-- 自选股分组与标的（单租户；规范见 docs/watchlist.md）

CREATE TABLE IF NOT EXISTS watchlist_group (
    id          BIGSERIAL PRIMARY KEY,
    name        TEXT NOT NULL,
    sort_order  INT NOT NULL DEFAULT 0,
    created_at  TEXT NOT NULL,
    updated_at  TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS watchlist_item (
    id          BIGSERIAL PRIMARY KEY,
    group_id    BIGINT NOT NULL REFERENCES watchlist_group(id) ON DELETE CASCADE,
    symbol      TEXT NOT NULL,
    sort_order  INT NOT NULL DEFAULT 0,
    note        TEXT,
    created_at  TEXT NOT NULL,
    UNIQUE (group_id, symbol)
);

CREATE INDEX IF NOT EXISTS idx_watchlist_item_group ON watchlist_item (group_id, sort_order);
CREATE INDEX IF NOT EXISTS idx_watchlist_item_symbol ON watchlist_item (symbol);
