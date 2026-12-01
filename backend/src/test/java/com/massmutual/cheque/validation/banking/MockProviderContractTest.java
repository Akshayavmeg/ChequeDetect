package com.massmutual.cheque.validation.banking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.FileSystemResource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

/** The real seed script V7 (the actual file, run on H2) behind the mock provider must satisfy the contract and be fictional. */
class MockProviderContractTest extends BankingDataProviderContract {
    private static DataSource ds;
    private static MockBankingDataProvider mock;

    @BeforeAll
    static void seed() throws Exception {
        ds = new DriverManagerDataSource("jdbc:h2:mem:mock_contract;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection c = ds.getConnection()) {
            MockBankingTestDb.reset(c);
        }
        mock = new MockBankingDataProvider(new NamedParameterJdbcTemplate(ds));
    }

    @Override protected BankingDataProvider provider() { return mock; }
    @Override protected String knownAccountNumber() { return "999900000001"; }
    @Override protected String knownAccountRef() { return "MOCK-ACC-001"; }
    @Override protected String refWithChequeBooks() { return "MOCK-ACC-001"; }
    @Override protected String knownIfsc() { return "UTIB0MOCK01"; }
    @Override protected String unknownBankIfsc() { return "HDFC0001234"; }

    @Test
    void sourceIsMock() {
        assertThat(mock.sourceId()).isEqualTo("MOCK");
    }

    @Test
    void seedContentIsClearlyFictional() {
        NamedParameterJdbcTemplate j = new NamedParameterJdbcTemplate(ds);
        assertThat(j.getJdbcTemplate().queryForList("select account_number from mock_accounts", String.class)).isNotEmpty().allMatch(n -> n.startsWith("9999"));
        assertThat(j.getJdbcTemplate().queryForList("select holder_name from mock_accounts", String.class)).allMatch(n -> n.startsWith("MOCK HOLDER"));
        assertThat(j.getJdbcTemplate().queryForList("select ifsc from mock_accounts", String.class)).allMatch(i -> i.substring(4).contains("MOCK"));
        assertThat(j.getJdbcTemplate().queryForList("select ifsc from mock_ifsc_reference", String.class)).allMatch(i -> i.substring(4).contains("MOCK"));
        assertThat(j.getJdbcTemplate().queryForList("select payee_name from mock_account_payees", String.class)).allMatch(n -> n.startsWith("TEST PAYEE"));
        // exactly the four approved tables: no bank register, no stop-payment table
        assertThat(j.getJdbcTemplate().queryForList("select lower(table_name) from information_schema.tables where table_name like 'MOCK_%'", String.class))
                .containsExactlyInAnyOrder("mock_accounts", "mock_account_payees", "mock_cheque_books", "mock_ifsc_reference");
    }

    @Test
    void scenarioCoverage() {
        assertThat(mock.findAccountsByNumber("999900000005").get(0).status()).isEqualTo("CLOSED");
        assertThat(mock.findAccountsByNumber("999900000006").get(0).status()).isEqualTo("FROZEN");
        assertThat(mock.chequeBooks("MOCK-ACC-001")).extracting(ChequeBook::status).contains("ISSUED", "CANCELLED");
        assertThat(mock.permittedPayees("MOCK-ACC-001")).hasSize(2);
        assertThat(mock.permittedPayees("MOCK-ACC-003")).isEmpty();
        for (String code : new String[] {"UTIB", "CNRB", "ICIC", "SYNB"}) assertThat(mock.ifscRecord(code + "0MOCK01")).isPresent();
    }

    @Test
    void missingSeedTablesAreAnOutageNotAFailure() {
        DataSource empty = new DriverManagerDataSource("jdbc:h2:mem:mock_empty;MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", "");
        MockBankingDataProvider p = new MockBankingDataProvider(new NamedParameterJdbcTemplate(empty));
        assertThatThrownBy(() -> p.findAccountsByNumber("999900000001")).isInstanceOf(BankingDataUnavailableException.class);
        assertThatThrownBy(() -> p.chequeBooks("x")).isInstanceOf(BankingDataUnavailableException.class);
    }
}
