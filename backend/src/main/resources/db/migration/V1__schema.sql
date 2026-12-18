-- Splitmint schema. Money is always stored as BIGINT minor units (paise, cents, yen).

CREATE TABLE users (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email              VARCHAR(254) NOT NULL UNIQUE,          -- stored lower-cased
    display_name       VARCHAR(80)  NOT NULL,
    password_hash      VARCHAR(255),                          -- NULL until the owner verifies their email
    status             VARCHAR(24)  NOT NULL CHECK (status IN ('INVITED','PENDING_VERIFICATION','ACTIVE','DISABLED')),
    default_currency   CHAR(3)      NOT NULL DEFAULT 'INR',
    totp_secret_enc    VARCHAR(255),                          -- AES-GCM encrypted
    totp_enabled       BOOLEAN      NOT NULL DEFAULT FALSE,
    totp_last_step     BIGINT,                                -- blocks TOTP code replay
    failed_logins      INT          NOT NULL DEFAULT 0,
    locked_until       TIMESTAMPTZ,
    invited_by         UUID REFERENCES users(id),
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);

-- Single-use tokens sent by email. Only the SHA-256 of the token is stored.
CREATE TABLE email_tokens (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    purpose     VARCHAR(16) NOT NULL CHECK (purpose IN ('VERIFY','RESET')),
    token_hash  CHAR(64) NOT NULL UNIQUE,
    -- For VERIFY: the password hash and name chosen in *this* sign-up attempt, applied only
    -- when this exact link is clicked (prevents pre-account-takeover).
    pending_password_hash VARCHAR(255),
    pending_display_name  VARCHAR(80),
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX email_tokens_user ON email_tokens(user_id, purpose);

CREATE TABLE recovery_codes (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash  CHAR(64) NOT NULL,
    used_at    TIMESTAMPTZ
);
CREATE INDEX recovery_codes_user ON recovery_codes(user_id);

-- Undirected friendship stored once, with user_a < user_b.
CREATE TABLE friendships (
    user_a     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    user_b     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_a, user_b),
    CHECK (user_a < user_b)
);
CREATE INDEX friendships_b ON friendships(user_b);

CREATE TABLE expense_groups (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name             VARCHAR(80) NOT NULL,
    kind             VARCHAR(16) NOT NULL CHECK (kind IN ('HOME','TRIP','COUPLE','WORK','OTHER')),
    default_currency CHAR(3) NOT NULL,
    simplify_debts   BOOLEAN NOT NULL DEFAULT TRUE,
    created_by       UUID NOT NULL REFERENCES users(id),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at       TIMESTAMPTZ
);

CREATE TABLE group_members (
    group_id  UUID NOT NULL REFERENCES expense_groups(id) ON DELETE CASCADE,
    user_id   UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role      VARCHAR(16) NOT NULL CHECK (role IN ('OWNER','MEMBER')),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (group_id, user_id)
);
CREATE INDEX group_members_user ON group_members(user_id);

CREATE TABLE receipts (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    uploaded_by   UUID NOT NULL REFERENCES users(id),
    content_type  VARCHAR(40) NOT NULL,
    size_bytes    BIGINT NOT NULL,
    sha256        CHAR(64) NOT NULL,
    storage_key   VARCHAR(80) NOT NULL UNIQUE,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- An expense or a settle-up payment (kind = PAYMENT). Payments are just expenses with one payer
-- and one share, so a single ledger explains every balance.
CREATE TABLE expenses (
    id                   UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    group_id             UUID REFERENCES expense_groups(id),
    kind                 VARCHAR(16) NOT NULL CHECK (kind IN ('EXPENSE','PAYMENT')),
    description          VARCHAR(140) NOT NULL,
    category             VARCHAR(32) NOT NULL DEFAULT 'general',
    currency             CHAR(3) NOT NULL,
    total_minor          BIGINT NOT NULL CHECK (total_minor > 0),
    split_type           VARCHAR(16) NOT NULL CHECK (split_type IN ('EQUAL','EXACT','PERCENT','SHARES','ADJUSTMENT')),
    expense_date         DATE NOT NULL,
    notes                VARCHAR(1000),
    repeat_interval      VARCHAR(16) NOT NULL DEFAULT 'NONE' CHECK (repeat_interval IN ('NONE','WEEKLY','FORTNIGHTLY','MONTHLY','YEARLY')),
    next_repeat_on       DATE,
    recurring_source_id  UUID REFERENCES expenses(id),
    receipt_id           UUID REFERENCES receipts(id),
    created_by           UUID NOT NULL REFERENCES users(id),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at           TIMESTAMPTZ,
    version              BIGINT NOT NULL DEFAULT 0          -- optimistic locking
);
CREATE INDEX expenses_group ON expenses(group_id, expense_date DESC) WHERE deleted_at IS NULL;
CREATE INDEX expenses_repeat ON expenses(next_repeat_on) WHERE repeat_interval <> 'NONE' AND deleted_at IS NULL;
CREATE INDEX expenses_desc_lower ON expenses(lower(description));

CREATE TABLE expense_payers (
    expense_id   UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    user_id      UUID NOT NULL REFERENCES users(id),
    amount_minor BIGINT NOT NULL CHECK (amount_minor >= 0),
    PRIMARY KEY (expense_id, user_id)
);
CREATE INDEX expense_payers_user ON expense_payers(user_id);

CREATE TABLE expense_shares (
    expense_id   UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    user_id      UUID NOT NULL REFERENCES users(id),
    amount_minor BIGINT NOT NULL CHECK (amount_minor >= 0),
    input_value  BIGINT,          -- what the user typed: exact amount, basis points, share count or adjustment
    PRIMARY KEY (expense_id, user_id)
);
CREATE INDEX expense_shares_user ON expense_shares(user_id);

-- Derived pairwise ledger: "debtor owes creditor amount" for every live expense.
-- Rebuilt for an expense whenever it is created, edited, deleted or restored, in the same
-- transaction, so balance reads are a SUM over an index instead of replaying every expense.
CREATE TABLE ledger_entries (
    id           BIGSERIAL PRIMARY KEY,
    expense_id   UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    group_id     UUID REFERENCES expense_groups(id),
    debtor_id    UUID NOT NULL REFERENCES users(id),
    creditor_id  UUID NOT NULL REFERENCES users(id),
    currency     CHAR(3) NOT NULL,
    amount_minor BIGINT NOT NULL CHECK (amount_minor > 0),
    CHECK (debtor_id <> creditor_id)
);
CREATE INDEX ledger_expense ON ledger_entries(expense_id);
CREATE INDEX ledger_group ON ledger_entries(group_id);
CREATE INDEX ledger_debtor ON ledger_entries(debtor_id, creditor_id);
CREATE INDEX ledger_creditor ON ledger_entries(creditor_id, debtor_id);

CREATE TABLE idempotency_keys (
    user_id    UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    idem_key   VARCHAR(80) NOT NULL,
    expense_id UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, idem_key)
);

CREATE TABLE comments (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    expense_id  UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    author_id   UUID NOT NULL REFERENCES users(id),
    body        VARCHAR(1000) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    deleted_at  TIMESTAMPTZ
);
CREATE INDEX comments_expense ON comments(expense_id, created_at);

-- Activity feed. Each activity is fanned out to the people allowed to see it; read_at doubles
-- as the notification "unread" flag.
CREATE TABLE activities (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    actor_id    UUID NOT NULL REFERENCES users(id),
    type        VARCHAR(32) NOT NULL,
    group_id    UUID REFERENCES expense_groups(id),
    expense_id  UUID REFERENCES expenses(id) ON DELETE SET NULL,
    summary     VARCHAR(300) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TABLE activity_recipients (
    activity_id UUID NOT NULL REFERENCES activities(id) ON DELETE CASCADE,
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    read_at     TIMESTAMPTZ,
    PRIMARY KEY (user_id, activity_id)
);

-- Security audit log (sign-ins, failures, lockouts, password and 2FA changes).
CREATE TABLE audit_events (
    id          BIGSERIAL PRIMARY KEY,
    user_id     UUID REFERENCES users(id) ON DELETE SET NULL,
    event       VARCHAR(40) NOT NULL,
    ip          VARCHAR(64),
    user_agent  VARCHAR(255),
    detail      VARCHAR(255),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX audit_user ON audit_events(user_id, created_at DESC);

-- Spring Session JDBC (server-side sessions, so they can be listed and revoked).
CREATE TABLE SPRING_SESSION (
    PRIMARY_ID CHAR(36) NOT NULL,
    SESSION_ID CHAR(36) NOT NULL,
    CREATION_TIME BIGINT NOT NULL,
    LAST_ACCESS_TIME BIGINT NOT NULL,
    MAX_INACTIVE_INTERVAL INT NOT NULL,
    EXPIRY_TIME BIGINT NOT NULL,
    PRINCIPAL_NAME VARCHAR(100),
    CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID)
);
CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);
CREATE TABLE SPRING_SESSION_ATTRIBUTES (
    SESSION_PRIMARY_ID CHAR(36) NOT NULL,
    ATTRIBUTE_NAME VARCHAR(200) NOT NULL,
    ATTRIBUTE_BYTES BYTEA NOT NULL,
    CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
    CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID) REFERENCES SPRING_SESSION(PRIMARY_ID) ON DELETE CASCADE
);
