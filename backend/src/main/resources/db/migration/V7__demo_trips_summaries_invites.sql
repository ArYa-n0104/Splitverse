-- Try-it demo: each visitor gets a throwaway set of accounts that is deleted after this time.
ALTER TABLE users ADD COLUMN demo_expires_at TIMESTAMPTZ;
CREATE INDEX users_demo ON users(demo_expires_at) WHERE demo_expires_at IS NOT NULL;

-- Monthly summary email: people can turn it off; the month it was last sent stops repeats.
ALTER TABLE users ADD COLUMN monthly_summary BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE users ADD COLUMN summary_sent_for DATE;
ALTER TABLE users ADD COLUMN summary_sent_at TIMESTAMPTZ;

-- Trip mode: a table can turn expenses in other currencies into its own currency at that day's rate.
ALTER TABLE expense_groups ADD COLUMN convert_to_home BOOLEAN NOT NULL DEFAULT FALSE;
-- What the expense was before it was converted, and the rate used. NULL for expenses that weren't converted.
ALTER TABLE expenses ADD COLUMN fx_currency CHAR(3);
ALTER TABLE expenses ADD COLUMN fx_total_minor BIGINT;
ALTER TABLE expenses ADD COLUMN fx_rate NUMERIC(20, 8);
ALTER TABLE expenses ADD COLUMN fx_rate_date DATE;
ALTER TABLE expenses ADD COLUMN fx_source VARCHAR(16);

-- Exchange rates already fetched, so each day's rate is asked for once.
CREATE TABLE fx_rates (
    base        CHAR(3) NOT NULL,
    quote       CHAR(3) NOT NULL,
    asked_for   DATE    NOT NULL,
    rate        NUMERIC(20, 8) NOT NULL,
    rate_date   DATE    NOT NULL,
    fetched_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (base, quote, asked_for)
);

-- Join links for a table. Only the SHA-256 of the token is stored; one live link per table.
CREATE TABLE group_invite_links (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id    UUID NOT NULL REFERENCES expense_groups(id) ON DELETE CASCADE,
    token_hash  CHAR(64) NOT NULL UNIQUE,
    created_by  UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ NOT NULL,
    revoked_at  TIMESTAMPTZ,
    joins       INT NOT NULL DEFAULT 0
);
CREATE INDEX invite_links_group ON group_invite_links(group_id) WHERE revoked_at IS NULL;
