package com.massmutual.cheque.validation.banking;

import java.sql.Connection;
import java.sql.Statement;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** Applies the REAL seed script (database/seed/V7) to an H2 test database, dropping any earlier copy first. */
public final class MockBankingTestDb {
    private MockBankingTestDb() {}

    public static void reset(Connection c) throws Exception {
        try (Statement s = c.createStatement()) {
            for (String t : new String[] {"mock_cheque_books", "mock_account_payees", "mock_ifsc_reference", "mock_accounts"}) s.execute("drop table if exists " + t);
        }
        ScriptUtils.executeSqlScript(c, new FileSystemResource("../database/seed/V7__mock_banking_data.sql"));
    }
}
