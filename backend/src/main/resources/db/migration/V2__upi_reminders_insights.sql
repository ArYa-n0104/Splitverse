-- Round 2: UPI settle-up, reminders, and indexes for spending insights.

-- A UPI ID (VPA) like name@okbank. Shown only to people you share a table or a friendship with.
ALTER TABLE users ADD COLUMN upi_id VARCHAR(100);
-- People can turn off reminder emails; in-app reminders still arrive.
ALTER TABLE users ADD COLUMN reminder_emails BOOLEAN NOT NULL DEFAULT TRUE;

-- One row per reminder sent. Used for the 24-hour cool-down per pair and the daily cap per sender.
CREATE TABLE reminders (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    from_user   UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    to_user     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    group_id    UUID REFERENCES expense_groups(id) ON DELETE SET NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (from_user <> to_user)
);
CREATE INDEX reminders_pair ON reminders(from_user, to_user, created_at DESC);

-- Insights read expenses by month and category, and a person's shares across all tables.
CREATE INDEX expenses_insights ON expenses(group_id, currency, expense_date) WHERE deleted_at IS NULL AND kind = 'EXPENSE';
