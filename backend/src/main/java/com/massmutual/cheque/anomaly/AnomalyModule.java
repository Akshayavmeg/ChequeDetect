package com.massmutual.cheque.anomaly;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.FraudRef;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.module.FraudModuleRunner;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * M7 anomaly module: detectors A1 (amount outlier), A2 (step change), A4 (frequency burst) and A5 (new payee) over this system's own
 * OPERATOR-CONFIRMED records of the SAME account. It reads only through {@link AnomalyData} (the M6 FraudData parameter is ignored), never uses an
 * OCR reading, never falls back to another account's history, and returns INCONCLUSIVE whenever a confirmed input or enough history is missing.
 *
 * <p>Disabled by default (app.fraud.modules.ANOMALY=false): the engine does not call it unless the flag is switched on.
 */
@Component
public class AnomalyModule implements FraudModuleRunner {

    static final String VERSION = "anomaly.1";
    /** Names the eligibility rules in force, so a stored result can be traced to the policy it was computed under. */
    static final String ELIGIBILITY_POLICY = "anomaly.eligibility.1";
    private static final FraudModule M = FraudModule.ANOMALY;
    private static final List<String> LIMITATIONS = List.of("THRESHOLDS_ARE_UNVALIDATED_ASSUMPTIONS", "UNUSUAL_IS_NOT_FRAUDULENT",
            "BASELINE_IS_THIS_SYSTEMS_OWN_CONFIRMED_RECORDS_ONLY", "NO_BANK_TRANSACTION_HISTORY", "EXACT_DUPLICATES_AND_M5_CRITICAL_FAILURES_EXCLUDED",
            "HISTORY_ORDER_IS_CONFIRMATION_TIME_NOT_CHEQUE_DATE", "DETECTORS_NOT_EVALUATED_AGAINST_LABELLED_DATA");

    private final AnomalyData data;
    private final AnomalyProperties props;
    private final AnomalyDetectors detectors;

    public AnomalyModule(AnomalyData data, AnomalyProperties props) {
        this.data = data;
        this.props = props;
        this.detectors = new AnomalyDetectors(props);
    }

    @Override public FraudModule id() { return M; }

    @Override public String version() { return VERSION; }

    @Override
    public ModuleResult run(UUID chequeId, FraudData ignored) {
        Optional<String> account = data.resolvedAccount(chequeId);
        if (account.isEmpty()) {
            return new ModuleResult(M, ModuleStatus.INCONCLUSIVE, "ACCOUNT_NOT_RESOLVED",
                    List.of(Finding.inconclusive(M, "ACCOUNT_NOT_RESOLVED", List.of(new Basis("m5Validation", Basis.M5_RESULT)), Map.of())),
                    LIMITATIONS, Map.of(), 0);
        }
        String acct = account.get();
        List<Finding> findings = new ArrayList<>();
        Map<String, Object> measurements = new LinkedHashMap<>();
        measurements.put("baselinePolicy", baselinePolicy());
        int limit = props.baselineLimit();

        // amount detectors (A1, A2)
        Optional<AnomalyData.ConfirmedAmount> amount = data.confirmedAmount(chequeId);
        if (amount.isEmpty()) {
            missing(findings, measurements, "AMOUNT_NOT_CONFIRMED", "confirmedAmount", "A1", "A2");
        } else {
            List<AnomalyData.BaselineRecord> base = data.baseline(chequeId, acct, amount.get().confirmedAt(), limit);
            List<java.math.BigDecimal> amounts = base.stream().map(AnomalyData.BaselineRecord::amount).toList();   // newest confirmation first
            List<FraudRef> recent5 = base.stream().limit(5).map(b -> ref(b.chequeId(), "BASELINE_RECORD")).toList();
            List<FraudRef> recentN = base.stream().limit(props.step().recentCount()).map(b -> ref(b.chequeId(), "RECENT_RECORD")).toList();
            AnomalyDetectors.Result a1 = detectors.amountOutlier(amount.get().amount(), amounts);
            AnomalyDetectors.Result a2 = detectors.stepChange(amount.get().amount(), amounts);
            span(a1, base.stream().map(AnomalyData.BaselineRecord::confirmedAt).toList());
            span(a2, base.stream().limit(props.step().recentCount()).map(AnomalyData.BaselineRecord::confirmedAt).toList());
            add(a1, findings, measurements, recent5);
            add(a2, findings, measurements, recentN);
        }

        // frequency (A4)
        Optional<AnomalyData.ConfirmedDate> date = data.confirmedDate(chequeId);
        if (date.isEmpty()) {
            missing(findings, measurements, "CHEQUE_DATE_NOT_CONFIRMED", "confirmedChequeDate", "A4");
        } else {
            List<AnomalyData.DatedRecord> dated = data.datedHistory(chequeId, acct, date.get().confirmedAt(), limit);
            List<LocalDate> dates = dated.stream().map(AnomalyData.DatedRecord::date).toList();
            LocalDate windowStart = date.get().date().minusDays(props.frequency().windowDays() - 1L);
            List<FraudRef> inWindow = dated.stream().filter(d -> !d.date().isBefore(windowStart) && !d.date().isAfter(date.get().date())).limit(10)
                    .map(d -> ref(d.chequeId(), "SAME_WINDOW")).toList();
            AnomalyDetectors.Result a4 = detectors.frequencyBurst(date.get().date(), dates);
            span(a4, dated.stream().map(AnomalyData.DatedRecord::confirmedAt).toList());
            add(a4, findings, measurements, inWindow);
        }

        // new payee (A5)
        Optional<AnomalyData.ConfirmedPayee> payee = data.confirmedPayee(chequeId);
        if (payee.isEmpty()) {
            missing(findings, measurements, "PAYEE_NOT_CONFIRMED", "confirmedPayee", "A5");
        } else {
            List<AnomalyData.PayeeRecord> seen = data.payeeHistory(chequeId, acct, payee.get().confirmedAt(), limit);
            List<String> payees = seen.stream().map(AnomalyData.PayeeRecord::payee).toList();
            Optional<Set<String>> reference = data.referencePayees(acct);
            AnomalyDetectors.Result a5 = detectors.newPayee(payee.get().payee(), payees, reference);
            span(a5, seen.stream().map(AnomalyData.PayeeRecord::confirmedAt).toList());
            add(a5, findings, measurements, List.of());     // the comparison set is a list of payee names: it is not pointed at by record, so no personal text is exposed
        }

        boolean anyAssessed = measurements.values().stream().anyMatch(v -> v instanceof Map<?, ?> m && Boolean.TRUE.equals(m.get("assessed")));
        return new ModuleResult(M, anyAssessed ? ModuleStatus.COMPLETED : ModuleStatus.INCONCLUSIVE, anyAssessed ? null : "NOTHING_ASSESSABLE", findings, LIMITATIONS, measurements, 0);
    }

    private static FraudRef ref(UUID chequeId, String role) { return new FraudRef("CHEQUE", chequeId.toString(), role); }

    /** The rules every baseline was built under, stored with each result. */
    private static Map<String, Object> baselinePolicy() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("policy", ELIGIBILITY_POLICY);
        m.put("sameAccountOnly", true);
        m.put("operatorConfirmedValuesOnly", true);
        m.put("onlyRecordsConfirmedBeforeThisChequesConfirmation", true);
        m.put("excludes", List.of("the cheque itself", "other accounts", "unconfirmed or unreadable values", "exact duplicate copies of an earlier upload",
                "cheques identical to this one", "cheques with an M5 critical failure"));
        return m;
    }

    /** Records WHEN the compared records were confirmed (oldest and newest), so a reviewer can see how old the baseline is. */
    private static void span(AnomalyDetectors.Result r, List<java.time.OffsetDateTime> confirmedAt) {
        if (confirmedAt.isEmpty()) return;
        r.measurement().put("baselineOldestConfirmedAt", confirmedAt.stream().min(java.time.OffsetDateTime::compareTo).orElseThrow().toInstant().toString());
        r.measurement().put("baselineNewestConfirmedAt", confirmedAt.stream().max(java.time.OffsetDateTime::compareTo).orElseThrow().toInstant().toString());
    }

    /** Adds the detector's findings (indicators get pointers to the records they were compared with) and its measurement. */
    private static void add(AnomalyDetectors.Result r, List<Finding> findings, Map<String, Object> measurements, List<FraudRef> refs) {
        for (Finding f : r.findings()) {
            findings.add(f.tier() == com.massmutual.cheque.fraud.Tier.SUSPICIOUS_INDICATOR && !refs.isEmpty()
                    ? new Finding(f.module(), f.tier(), f.code(), f.strength(), f.evidence(), f.regions(), refs, f.detail()) : f);
        }
        measurements.put((String) r.measurement().get("detector"), r.measurement());
    }

    private static void missing(List<Finding> findings, Map<String, Object> measurements, String code, String input, String... detectorIds) {
        findings.add(Finding.inconclusive(M, code, List.of(new Basis(input, Basis.CONFIRMED_VALUE)), Map.of("detectors", List.of(detectorIds))));
        for (String d : detectorIds) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("detector", d);
            m.put("assessed", false);
            m.put("result", "INCONCLUSIVE");
            m.put("reason", code);
            measurements.put(d, m);
        }
    }
}
