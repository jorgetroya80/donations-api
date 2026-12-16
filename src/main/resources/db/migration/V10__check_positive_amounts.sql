-- Amounts must be positive. The API validates this too; the constraint also
-- stops bad values written outside it (manual SQL, scripts).
ALTER TABLE donations ADD CONSTRAINT donations_amount_positive CHECK (amount > 0);
ALTER TABLE expenses ADD CONSTRAINT expenses_amount_positive CHECK (amount > 0);
