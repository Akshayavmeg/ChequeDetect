-- MOCK BANKING DATA - FICTIONAL, DEVELOPMENT/TEST ONLY. Lives in database/seed so a production database never has it.
-- No MassMutual customer, no real person, no real account. Account numbers are in a reserved test range (9999 0000 xxxx);
-- IFSC branch parts are obviously fake (MOCKnn). Only the four supported real BANK CODES (UTIB, CNRB, ICIC, SYNB) are reused.
-- Portable SQL: also executed against H2 by the backend tests.

CREATE TABLE mock_accounts (
    account_ref     VARCHAR(64) PRIMARY KEY,
    account_number  VARCHAR(18) NOT NULL UNIQUE,
    ifsc            VARCHAR(11) NOT NULL,
    holder_name     VARCHAR(100) NOT NULL,
    status          VARCHAR(10) NOT NULL CHECK (status IN ('ACTIVE', 'CLOSED', 'FROZEN')),
    opened_on       DATE NOT NULL,
    closed_on       DATE
);
CREATE TABLE mock_account_payees (
    account_ref  VARCHAR(64) NOT NULL REFERENCES mock_accounts (account_ref),
    payee_name   VARCHAR(100) NOT NULL
);
CREATE TABLE mock_cheque_books (
    id            INT PRIMARY KEY,
    account_ref   VARCHAR(64) NOT NULL REFERENCES mock_accounts (account_ref),
    series_start  CHAR(6) NOT NULL,
    series_end    CHAR(6) NOT NULL,
    status        VARCHAR(10) NOT NULL CHECK (status IN ('ISSUED', 'CANCELLED')),
    issued_on     DATE NOT NULL
);
CREATE TABLE mock_ifsc_reference (
    ifsc         VARCHAR(11) PRIMARY KEY,
    bank_code    CHAR(4) NOT NULL,
    bank_name    VARCHAR(60) NOT NULL,
    branch_name  VARCHAR(60) NOT NULL
);

INSERT INTO mock_accounts (account_ref, account_number, ifsc, holder_name, status, opened_on, closed_on) VALUES
    ('MOCK-ACC-001', '999900000001', 'UTIB0MOCK01', 'MOCK HOLDER ONE',   'ACTIVE', '2020-01-01', NULL),
    ('MOCK-ACC-002', '999900000002', 'CNRB0MOCK01', 'MOCK HOLDER TWO',   'ACTIVE', '2020-01-01', NULL),
    ('MOCK-ACC-003', '999900000003', 'ICIC0MOCK01', 'MOCK HOLDER THREE', 'ACTIVE', '2020-01-01', NULL),
    ('MOCK-ACC-004', '999900000004', 'SYNB0MOCK01', 'MOCK HOLDER FOUR',  'ACTIVE', '2020-01-01', NULL),
    ('MOCK-ACC-005', '999900000005', 'UTIB0MOCK01', 'MOCK HOLDER FIVE',  'CLOSED', '2019-01-01', '2024-06-30'),
    ('MOCK-ACC-006', '999900000006', 'UTIB0MOCK01', 'MOCK HOLDER SIX',   'FROZEN', '2019-01-01', NULL),
    ('MOCK-ACC-007', '999900000007', 'UTIB0MOCK02', 'MOCK HOLDER SEVEN', 'ACTIVE', '2021-01-01', NULL);

-- account 1 has two permitted payees (a joint-style pair); the others have none
INSERT INTO mock_account_payees (account_ref, payee_name) VALUES
    ('MOCK-ACC-001', 'TEST PAYEE ALPHA'),
    ('MOCK-ACC-001', 'TEST PAYEE BETA');

INSERT INTO mock_cheque_books (id, account_ref, series_start, series_end, status, issued_on) VALUES
    (1, 'MOCK-ACC-001', '100001', '100050', 'ISSUED',    '2020-02-01'),
    (2, 'MOCK-ACC-001', '100051', '100060', 'CANCELLED', '2020-02-01'),
    (3, 'MOCK-ACC-001', '100100', '100149', 'ISSUED',    '2021-02-01'),
    (4, 'MOCK-ACC-002', '200001', '200050', 'ISSUED',    '2020-02-01'),
    (5, 'MOCK-ACC-003', '300001', '300050', 'ISSUED',    '2020-02-01'),
    (6, 'MOCK-ACC-004', '400001', '400050', 'ISSUED',    '2020-02-01'),
    (7, 'MOCK-ACC-005', '500001', '500050', 'ISSUED',    '2019-02-01'),
    (8, 'MOCK-ACC-006', '600001', '600050', 'ISSUED',    '2019-02-01'),
    (9, 'MOCK-ACC-007', '700001', '700050', 'ISSUED',    '2021-02-01');

-- the four supported bank codes only (no other bank is in the mock reference, so any other code is "not in reference")
INSERT INTO mock_ifsc_reference (ifsc, bank_code, bank_name, branch_name) VALUES
    ('UTIB0MOCK01', 'UTIB', 'AXIS BANK',     'MOCK BRANCH 01'),
    ('UTIB0MOCK02', 'UTIB', 'AXIS BANK',     'MOCK BRANCH 02'),
    ('CNRB0MOCK01', 'CNRB', 'CANARA BANK',   'MOCK BRANCH 01'),
    ('ICIC0MOCK01', 'ICIC', 'ICICI BANK',    'MOCK BRANCH 01'),
    ('SYNB0MOCK01', 'SYNB', 'SYNDICATE BANK','MOCK BRANCH 01');
