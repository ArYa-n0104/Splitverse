-- Edit history: one row for every add, edit, delete, restore and approved change.
CREATE TABLE expense_revisions (
    id          BIGSERIAL PRIMARY KEY,
    expense_id  UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    version     BIGINT NOT NULL,
    action      VARCHAR(16) NOT NULL CHECK (action IN ('ADDED', 'EDITED', 'DELETED', 'RESTORED', 'IMPORTED')),
    changed_by  UUID NOT NULL REFERENCES users(id),
    approved_by UUID REFERENCES users(id),
    changed_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    changes     TEXT NOT NULL
);
CREATE INDEX expense_revisions_expense ON expense_revisions(expense_id, id);

-- A table can ask for edits and deletes to be approved by someone else who is affected.
ALTER TABLE expense_groups ADD COLUMN edit_approval BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE expense_change_requests (
    id           UUID PRIMARY KEY,
    expense_id   UUID NOT NULL REFERENCES expenses(id) ON DELETE CASCADE,
    group_id     UUID NOT NULL REFERENCES expense_groups(id),
    kind         VARCHAR(8) NOT NULL CHECK (kind IN ('EDIT', 'DELETE')),
    payload      JSONB,
    base_version BIGINT NOT NULL,
    changes      TEXT NOT NULL,
    requested_by UUID NOT NULL REFERENCES users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    status       VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED', 'STALE')),
    decided_by   UUID REFERENCES users(id),
    decided_at   TIMESTAMPTZ,
    CHECK ((kind = 'EDIT') = (payload IS NOT NULL))
);
-- At most one open request per expense.
CREATE UNIQUE INDEX change_requests_one_open ON expense_change_requests(expense_id) WHERE status = 'PENDING';
CREATE INDEX change_requests_group ON expense_change_requests(group_id) WHERE status = 'PENDING';

-- Imports from another app's CSV export. The same file can only be imported once into a table.
CREATE TABLE import_batches (
    id          UUID PRIMARY KEY,
    group_id    UUID NOT NULL REFERENCES expense_groups(id),
    source      VARCHAR(16) NOT NULL CHECK (source IN ('SPLITWISE')),
    file_sha256 CHAR(64) NOT NULL,
    imported_by UUID NOT NULL REFERENCES users(id),
    imported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expenses    INT NOT NULL,
    payments    INT NOT NULL,
    UNIQUE (group_id, file_sha256)
);
ALTER TABLE expenses ADD COLUMN import_batch_id UUID REFERENCES import_batches(id);
