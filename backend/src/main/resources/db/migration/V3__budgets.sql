-- Table budgets: an optional spending limit per table, in one currency, with the last warning level sent.
ALTER TABLE expense_groups
    ADD COLUMN budget_minor       BIGINT CHECK (budget_minor > 0),
    ADD COLUMN budget_currency    CHAR(3),
    ADD COLUMN budget_alert_level SMALLINT NOT NULL DEFAULT 0 CHECK (budget_alert_level IN (0, 80, 100)),
    ADD CONSTRAINT budget_has_currency CHECK ((budget_minor IS NULL) = (budget_currency IS NULL));
