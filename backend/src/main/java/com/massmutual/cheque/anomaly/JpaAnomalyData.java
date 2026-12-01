package com.massmutual.cheque.anomaly;

import com.massmutual.cheque.validation.banking.BankingDataProvider;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Read-only {@link AnomalyData}. A stored value that does not parse is skipped, never guessed at. */
@Component
public class JpaAnomalyData implements AnomalyData {

    /** Hard cap so a history query can never return an unbounded list. */
    static final int MAX_BASELINE = 500;

    private final AnomalyReadRepository reads;
    private final ObjectProvider<BankingDataProvider> banking;

    public JpaAnomalyData(AnomalyReadRepository reads, ObjectProvider<BankingDataProvider> banking) {
        this.reads = reads;
        this.banking = banking;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> resolvedAccount(UUID chequeId) { return reads.latestResolvedAccount(chequeId); }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConfirmedAmount> confirmedAmount(UUID chequeId) {
        return reads.currentConfirmed(chequeId, "AMOUNT").flatMap(r -> amount(r.value()).map(a -> new ConfirmedAmount(a, r.confirmedAt())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConfirmedDate> confirmedDate(UUID chequeId) {
        return reads.currentConfirmed(chequeId, "CHEQUE_DATE").flatMap(r -> date(r.value()).map(d -> new ConfirmedDate(d, r.confirmedAt())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ConfirmedPayee> confirmedPayee(UUID chequeId) {
        return reads.currentConfirmed(chequeId, "PAYEE_NAME").map(r -> new ConfirmedPayee(normalise(r.value()), r.confirmedAt())).filter(p -> !p.payee().isEmpty());
    }

    @Override
    @Transactional(readOnly = true)
    public List<BaselineRecord> baseline(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit) {
        return history(chequeId, accountRef, asOf, limit, "AMOUNT", (r) -> amount(r.value()).map(a -> new BaselineRecord(r.chequeId(), a, r.confirmedAt())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<DatedRecord> datedHistory(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit) {
        return history(chequeId, accountRef, asOf, limit, "CHEQUE_DATE", (r) -> date(r.value()).map(d -> new DatedRecord(r.chequeId(), d, r.confirmedAt())));
    }

    @Override
    @Transactional(readOnly = true)
    public List<PayeeRecord> payeeHistory(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit) {
        return history(chequeId, accountRef, asOf, limit, "PAYEE_NAME", (r) -> Optional.of(normalise(r.value())).filter(p -> !p.isEmpty()).map(p -> new PayeeRecord(r.chequeId(), p, r.confirmedAt())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Set<String>> referencePayees(String accountRef) {
        BankingDataProvider p = banking.getIfAvailable();
        if (p == null || accountRef == null) return Optional.empty();
        try {
            return Optional.of(p.permittedPayees(accountRef).stream().map(JpaAnomalyData::normalise).filter(s -> !s.isEmpty()).collect(Collectors.toSet()));
        } catch (BankingDataUnavailableException e) {
            return Optional.empty();
        }
    }

    private <T> List<T> history(UUID chequeId, String accountRef, OffsetDateTime asOf, int limit, String field, Function<AnomalyReadRepository.AmountRow, Optional<T>> map) {
        if (accountRef == null || asOf == null || limit <= 0) return List.of();
        return reads.history(chequeId, accountRef, asOf, field, PageRequest.of(0, Math.min(limit, MAX_BASELINE))).stream()
                .flatMap(r -> map.apply(r).stream()).toList();
    }

    static String normalise(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
    }

    private static Optional<BigDecimal> amount(String v) {
        try {
            BigDecimal d = new BigDecimal(v);
            return d.signum() > 0 ? Optional.of(d) : Optional.empty();
        } catch (NumberFormatException | NullPointerException e) {
            return Optional.empty();
        }
    }

    private static Optional<LocalDate> date(String v) {
        try {
            return Optional.of(LocalDate.parse(v));
        } catch (DateTimeParseException | NullPointerException e) {
            return Optional.empty();
        }
    }
}
