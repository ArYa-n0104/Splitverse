-- A UPI payment is recorded by the person who paid, and the app can't see the bank. So it waits
-- for the person who got the money to confirm it before it changes any balance.
-- CONFIRMED counts; PENDING and DISPUTED ("didn't arrive") stay out of the ledger.
ALTER TABLE expenses
    ADD COLUMN payment_method VARCHAR(16) CHECK (payment_method IN ('UPI', 'OTHER')),
    ADD COLUMN payment_status VARCHAR(16) CHECK (payment_status IN ('CONFIRMED', 'PENDING', 'DISPUTED'));
UPDATE expenses SET payment_method = 'OTHER', payment_status = 'CONFIRMED' WHERE kind = 'PAYMENT';
ALTER TABLE expenses ADD CONSTRAINT payment_fields CHECK ((kind = 'PAYMENT') = (payment_status IS NOT NULL));
CREATE INDEX expenses_unconfirmed ON expenses(created_by) WHERE payment_status IN ('PENDING', 'DISPUTED') AND deleted_at IS NULL;
