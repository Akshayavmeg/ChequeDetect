package com.massmutual.cheque.validation.banking;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * FICTIONAL development data from the seed-only mock_* tables (database/seed/V7). Active only in the dev and test
 * profiles AND when app.banking.provider=mock; in any other profile this bean does not exist and BankingProviderGuard
 * refuses to start if the mock is requested. Parameterised queries only; nothing is logged.
 */
@Component
@Profile({"dev", "test"})
@ConditionalOnProperty(name = "app.banking.provider", havingValue = "mock")
public class MockBankingDataProvider implements BankingDataProvider {

    private final NamedParameterJdbcTemplate jdbc;

    public MockBankingDataProvider(NamedParameterJdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override
    public String sourceId() { return "MOCK"; }

    private <T> T guard(Supplier<T> q) {
        try {
            return q.get();
        } catch (DataAccessException e) {
            throw new BankingDataUnavailableException("mock banking tables unavailable"); // e.g. seed not applied
        }
    }

    @Override
    public List<AccountRecord> findAccountsByNumber(String accountNumber) {
        return guard(() -> jdbc.query(
                "select account_ref, account_number, ifsc, holder_name, status, opened_on, closed_on from mock_accounts where account_number = :n",
                Map.of("n", accountNumber),
                (rs, i) -> new AccountRecord(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getObject(6, LocalDate.class), rs.getObject(7, LocalDate.class))));
    }

    @Override
    public List<String> permittedPayees(String accountRef) {
        return guard(() -> jdbc.queryForList("select payee_name from mock_account_payees where account_ref = :r", Map.of("r", accountRef), String.class));
    }

    @Override
    public List<ChequeBook> chequeBooks(String accountRef) {
        return guard(() -> jdbc.query(
                "select account_ref, series_start, series_end, status from mock_cheque_books where account_ref = :r order by id",
                Map.of("r", accountRef),
                (rs, i) -> new ChequeBook(rs.getString(1), rs.getString(2).trim(), rs.getString(3).trim(), rs.getString(4))));
    }

    @Override
    public Optional<IfscRecord> ifscRecord(String ifsc) {
        if (ifsc == null || ifsc.length() < 4) return Optional.empty();
        return guard(() -> jdbc.query(
                        "select ifsc, bank_code, bank_name, branch_name from mock_ifsc_reference where bank_code = :c order by ifsc",
                        Map.of("c", ifsc.substring(0, 4)),
                        (rs, i) -> new IfscRecord(rs.getString(1), rs.getString(2).trim(), rs.getString(3), rs.getString(4)))
                .stream().findFirst());
    }
}
