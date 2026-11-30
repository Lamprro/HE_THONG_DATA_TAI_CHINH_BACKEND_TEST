-- User Watchlist & Role support (2026-11-30)

INSERT INTO roles (id, code)
SELECT COALESCE((SELECT MAX(id) + 1 FROM roles), 2), 'USER'
WHERE NOT EXISTS (SELECT 1 FROM roles WHERE UPPER(code) IN ('USER', 'ROLE_USER'));

CREATE TABLE IF NOT EXISTS user_watchlist_items (
    id UUID PRIMARY KEY,
    account_id UUID NOT NULL REFERENCES accounts(id) ON DELETE CASCADE,
    symbol VARCHAR(20) NOT NULL,
    exchange VARCHAR(30) NOT NULL,
    company_name VARCHAR(300),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_watchlist_account_exchange_symbol UNIQUE (account_id, exchange, symbol)
);

CREATE INDEX IF NOT EXISTS idx_user_watchlist_account_created
    ON user_watchlist_items (account_id, created_at ASC);
