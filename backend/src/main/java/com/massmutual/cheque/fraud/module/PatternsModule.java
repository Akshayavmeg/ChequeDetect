package com.massmutual.cheque.fraud.module;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.FraudProperties;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.Strength;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Module P: three non-amount patterns over this system's own RELIABLE and OPERATOR-CONFIRMED data (account from M5, confirmed payee,
 * confirmed date). No amount, no uploader, no IP. Every result is an indicator ("unusual", not "fraudulent"): thresholds are configuration
 * assumptions with no base rates behind them, and each indicator states what it was compared with.
 */
@Component
public class PatternsModule implements FraudModuleRunner {

    private final FraudProperties props;

    public PatternsModule(FraudProperties props) { this.props = props; }

    @Override public FraudModule id() { return FraudModule.PATTERNS; }
    @Override public String version() { return "p.1"; }

    @Override
    public ModuleResult run(UUID chequeId, FraudData data) {
        List<String> limitations = List.of("THRESHOLDS_ARE_UNVALIDATED_ASSUMPTIONS", "UNUSUAL_IS_NOT_FRAUDULENT", "AMOUNT_PATTERNS_ARE_OUT_OF_SCOPE");
        Optional<FraudData.M5Snapshot> m5 = data.latestValidation(chequeId);
        if (m5.isEmpty() || m5.get().accountRef() == null) {
            String why = m5.isEmpty() ? "M5_VALIDATION_NOT_RUN" : "ACCOUNT_NOT_CONFIRMED_IN_M5";
            return new ModuleResult(FraudModule.PATTERNS, ModuleStatus.INCONCLUSIVE, why,
                    List.of(Finding.inconclusive(FraudModule.PATTERNS, why, List.of(new Basis("m5Validation", Basis.M5_RESULT)), Map.of())), limitations, Map.of(), 0);
        }
        String account = m5.get().accountRef();
        FraudProperties.Patterns p = props.patterns();
        List<Finding> findings = new ArrayList<>();
        Map<String, Object> measured = new LinkedHashMap<>();
        Map<String, Object> skipped = new LinkedHashMap<>();

        // 1 burst of cheques for the same confirmed account
        int burst = data.otherChequesForAccountSince(chequeId, account, OffsetDateTime.now().minusHours(p.burstWindowHours()));
        measured.put("accountBurstOthers", burst);
        grade(burst, p.burstWeak(), p.burstModerate()).ifPresent(s -> findings.add(Finding.indicator(FraudModule.PATTERNS, "ACCOUNT_BURST", s,
                List.of(new Basis("resolvedAccount", Basis.M5_RESULT), new Basis("otherChequeRecords", Basis.INTERNAL_RECORD)), List.of(), List.of(),
                Map.of("comparedWith", "other cheques of the same confirmed account validated in the window", "count", burst, "windowHours", p.burstWindowHours(), "threshold", p.burstWeak()))));

        // 2 same confirmed payee on other accounts
        Optional<String> payee = data.confirmedValue(chequeId, "PAYEE_NAME").map(v -> v.trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT));
        if (payee.isPresent()) {
            int n = data.otherChequesSamePayeeOtherAccounts(chequeId, account, payee.get());
            measured.put("payeeOtherAccounts", n);
            grade(n, p.payeeReuseWeak(), p.payeeReuseModerate()).ifPresent(s -> findings.add(Finding.indicator(FraudModule.PATTERNS, "PAYEE_REUSE_ACROSS_ACCOUNTS", s,
                    List.of(new Basis("confirmedPayee", Basis.CONFIRMED_VALUE), new Basis("otherChequeRecords", Basis.INTERNAL_RECORD)), List.of(), List.of(),
                    Map.of("comparedWith", "other cheques with the same confirmed payee on different accounts", "count", n, "threshold", p.payeeReuseWeak()))));
        } else {
            skipped.put("PAYEE_REUSE_ACROSS_ACCOUNTS", "PAYEE_NOT_CONFIRMED");
        }

        // 3 same confirmed date on many cheques of the account
        Optional<String> date = data.confirmedValue(chequeId, "CHEQUE_DATE");
        if (date.isPresent()) {
            int n = data.otherChequesSameAccountSameDate(chequeId, account, date.get());
            measured.put("dateClusterOthers", n);
            grade(n, p.dateClusterWeak(), p.dateClusterModerate()).ifPresent(s -> findings.add(Finding.indicator(FraudModule.PATTERNS, "DATE_CLUSTER", s,
                    List.of(new Basis("confirmedDate", Basis.CONFIRMED_VALUE), new Basis("otherChequeRecords", Basis.INTERNAL_RECORD)), List.of(), List.of(),
                    Map.of("comparedWith", "other cheques of the same confirmed account with the same confirmed date", "count", n, "threshold", p.dateClusterWeak()))));
        } else {
            skipped.put("DATE_CLUSTER", "DATE_NOT_CONFIRMED");
        }
        Map<String, Object> measurements = new LinkedHashMap<>();
        measurements.put("counts", measured);
        measurements.put("patternsSkipped", skipped);
        return new ModuleResult(FraudModule.PATTERNS, ModuleStatus.COMPLETED, null, findings, limitations, measurements, 0);
    }

    private static Optional<Strength> grade(int count, int weak, int moderate) {
        if (count >= moderate) return Optional.of(Strength.MODERATE);
        if (count >= weak) return Optional.of(Strength.WEAK);
        return Optional.empty();
    }
}
