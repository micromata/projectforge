-- Payment terms of an account, taken over by new invoices (payment term, discount), and our supplier number at
-- the customer, sent as the seller identifier of the e-invoice (BT-29).
ALTER TABLE T_FIBU_KONTO ADD COLUMN payment_term_days INTEGER;
ALTER TABLE T_FIBU_KONTO ADD COLUMN discount_percent NUMERIC(19, 2);
ALTER TABLE T_FIBU_KONTO ADD COLUMN discount_term_days INTEGER;
ALTER TABLE T_FIBU_KONTO ADD COLUMN supplier_number VARCHAR(100);
ALTER TABLE t_fibu_rechnung ADD COLUMN customer_supplier_number VARCHAR(100);

-- Rollback:
-- ALTER TABLE T_FIBU_KONTO DROP COLUMN IF EXISTS payment_term_days;
-- ALTER TABLE T_FIBU_KONTO DROP COLUMN IF EXISTS discount_percent;
-- ALTER TABLE T_FIBU_KONTO DROP COLUMN IF EXISTS discount_term_days;
-- ALTER TABLE T_FIBU_KONTO DROP COLUMN IF EXISTS supplier_number;
-- ALTER TABLE t_fibu_rechnung DROP COLUMN IF EXISTS customer_supplier_number;
-- DELETE FROM t_flyway_schema_version WHERE version = '9.2.24.2';
