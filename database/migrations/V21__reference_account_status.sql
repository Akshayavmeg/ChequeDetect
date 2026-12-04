-- Account status of the supplied dataset (ACTIVE / CLOSED / BLOCKED), set from its "Account Status" column. Nullable; additive only.
ALTER TABLE reference_cheque_records ADD COLUMN account_status VARCHAR(10);
