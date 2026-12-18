-- Receipt files kept in the database, used only when RECEIPT_STORAGE=database (free hosts with no lasting disk).
CREATE TABLE receipt_blobs (
    storage_key  uuid PRIMARY KEY,
    content_type text NOT NULL,
    size_bytes   integer NOT NULL CHECK (size_bytes > 0),
    data         bytea NOT NULL,
    created_at   timestamptz NOT NULL DEFAULT now()
);
