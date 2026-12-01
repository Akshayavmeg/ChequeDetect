package com.massmutual.cheque.anomaly;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.Strength;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The four M7 detectors (A1, A2, A4, A5) as pure functions over plain, already-eligible inputs. They never read anything themselves, so the caller
 * decides eligibility (same account, operator-confirmed values only, duplicates and critical failures already removed) and tests can drive every
 * branch with generic numbers.
 *
 * <p>Output discipline: a detector returns either an indicator (ordinal strength, never above the configured cap), an INCONCLUSIVE finding
 * (insufficient history), or nothing but a measurement saying the value is within the account's normal range. Statistics such as the robust
 * deviation are descriptive numbers, not probabilities. Wording avoids any conclusion: "unusual", never anything about intent.
 */
final class AnomalyDetectors {

    /** What one detector produced: findings plus a measurement record (always present, so normal results are visible as context). */
    record Result(List<Finding> findings, Map<String, Object> measurement) {
        boolean assessed() { return Boolean.TRUE.equals(measurement.get("assessed")); }
    }

    private static final FraudModule M = FraudModule.ANOMALY;
    private final AnomalyProperties p;

    AnomalyDetectors(AnomalyProperties p) { this.p = p; }

    private Strength capped(Strength s) { return s.compareTo(p.cap()) > 0 ? p.cap() : s; }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Result inconclusive(String detector, String code, Basis b, Map<String, Object> detail) {
        Map<String, Object> measurement = new LinkedHashMap<>(map("detector", detector, "assessed", false, "result", "INCONCLUSIVE", "reason", code));
        measurement.putAll(detail);
        return new Result(List.of(Finding.inconclusive(M, code, List.of(b), detail)), measurement);
    }

    // ---- A1: unusually high or low confirmed amount ------------------------------------------------------------------
    Result amountOutlier(BigDecimal subject, List<BigDecimal> history) {
        Basis hist = new Basis("sameAccountConfirmedAmounts", Basis.INTERNAL_RECORD);
        if (history.size() < p.amount().minHistory()) {
            return inconclusive("A1", "INSUFFICIENT_AMOUNT_HISTORY", hist, map("historyCount", history.size(), "minimumHistory", p.amount().minHistory()));
        }
        List<Double> h = history.stream().map(BigDecimal::doubleValue).toList();
        double x = subject.doubleValue(), median = Stats.median(h), mad = Stats.mad(h);
        // minimum scale = a share of the median: it keeps the scale above zero for identical history AND means very small relative differences
        // (below deviationWeak x floor, i.e. about 17% of the median with the shipped values) are never flagged however tight the history is
        double floor = p.amount().relativeScaleFloor() * median;
        double scale = Math.max(Stats.MAD_SCALE * mad, floor);
        double dev = (x - median) / scale;
        Map<String, Object> numbers = map("amount", subject.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), "historyMedian", Stats.round2(median),
                "historyScale", Stats.round2(scale), "scaleFromFloor", Stats.MAD_SCALE * mad < floor, "robustDeviation", Stats.round2(dev),
                "historyCount", h.size(), "historyLowest", Stats.round2(h.stream().min(Double::compare).orElse(0.0)),
                "historyHighest", Stats.round2(h.stream().max(Double::compare).orElse(0.0)));
        Strength s = Math.abs(dev) >= p.amount().deviationModerate() ? Strength.MODERATE : Math.abs(dev) >= p.amount().deviationWeak() ? Strength.WEAK : null;
        Map<String, Object> measurement = new LinkedHashMap<>(map("detector", "A1", "assessed", true, "result", s == null ? "WITHIN_NORMAL_RANGE" : "UNUSUAL"));
        measurement.putAll(numbers);
        if (s == null) return new Result(List.of(), measurement);
        Map<String, Object> detail = new LinkedHashMap<>(numbers);
        detail.put("comparedWith", "this account's earlier operator-confirmed amounts (" + h.size() + " eligible records)");
        detail.put("direction", dev > 0 ? "HIGH" : "LOW");
        detail.put("note", "A descriptive statistic, not a probability. Unusual amounts are common and legitimate.");
        return new Result(List.of(Finding.indicator(M, dev > 0 ? "AMOUNT_HIGH_FOR_ACCOUNT" : "AMOUNT_LOW_FOR_ACCOUNT", capped(s),
                List.of(new Basis("confirmedAmount", Basis.CONFIRMED_VALUE), hist), List.of(), List.of(), detail)), measurement);
    }

    // ---- A2: sudden change against the account's recent median ---------------------------------------------------------
    /** @param newestFirst the account's eligible confirmed amounts, most recently confirmed first */
    Result stepChange(BigDecimal subject, List<BigDecimal> newestFirst) {
        Basis hist = new Basis("sameAccountRecentConfirmedAmounts", Basis.INTERNAL_RECORD);
        int n = p.step().recentCount();
        if (newestFirst.size() < n) {
            return inconclusive("A2", "INSUFFICIENT_RECENT_AMOUNTS", hist, map("historyCount", newestFirst.size(), "requiredRecentRecords", n));
        }
        double median = Stats.median(newestFirst.subList(0, n).stream().map(BigDecimal::doubleValue).toList());
        double ratio = subject.doubleValue() / median;
        double change = ratio >= 1 ? ratio : 1.0 / ratio;           // size of the move, in either direction
        Map<String, Object> numbers = map("amount", subject.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), "recentMedian", Stats.round2(median),
                "ratioToRecentMedian", Stats.round2(ratio), "recentRecordsUsed", n);
        Strength s = change >= p.step().ratioModerate() ? Strength.MODERATE : change >= p.step().ratioWeak() ? Strength.WEAK : null;
        Map<String, Object> measurement = new LinkedHashMap<>(map("detector", "A2", "assessed", true, "result", s == null ? "WITHIN_NORMAL_RANGE" : "UNUSUAL"));
        measurement.putAll(numbers);
        if (s == null) return new Result(List.of(), measurement);
        Map<String, Object> detail = new LinkedHashMap<>(numbers);
        detail.put("comparedWith", "the median of this account's " + n + " most recently confirmed amounts");
        detail.put("direction", ratio >= 1 ? "UP" : "DOWN");
        return new Result(List.of(Finding.indicator(M, "AMOUNT_STEP_CHANGE", capped(s),
                List.of(new Basis("confirmedAmount", Basis.CONFIRMED_VALUE), hist), List.of(), List.of(), detail)), measurement);
    }

    // ---- A4: frequency / burst of confirmed cheque dates ---------------------------------------------------------------
    Result frequencyBurst(LocalDate subjectDate, List<LocalDate> history) {
        Basis hist = new Basis("sameAccountConfirmedChequeDates", Basis.INTERNAL_RECORD);
        var f = p.frequency();
        if (history.size() < f.minHistory()) {
            return inconclusive("A4", "INSUFFICIENT_DATE_HISTORY", hist, map("historyCount", history.size(), "minimumHistory", f.minHistory()));
        }
        List<Double> windows = Stats.trailingCounts(history, f.windowDays()).stream().map(Integer::doubleValue).toList();
        double typical = Stats.median(windows);
        double scale = Math.max(Stats.MAD_SCALE * Stats.mad(windows), 1.0);   // at least one cheque of spread
        LocalDate[] dates = history.toArray(LocalDate[]::new);
        int inWindow = Stats.countInWindow(dates, subjectDate, f.windowDays()) + 1; // + this cheque
        double dev = (inWindow - typical) / scale;
        Map<String, Object> numbers = map("windowDays", f.windowDays(), "chequesInWindowIncludingThis", inWindow, "typicalChequesPerWindow", Stats.round2(typical),
                "historyScale", Stats.round2(scale), "robustDeviation", Stats.round2(dev), "historyCount", history.size());
        Strength s = inWindow < f.minBurstCount() ? null : dev >= f.deviationModerate() ? Strength.MODERATE : dev >= f.deviationWeak() ? Strength.WEAK : null;
        Map<String, Object> measurement = new LinkedHashMap<>(map("detector", "A4", "assessed", true, "result", s == null ? "WITHIN_NORMAL_RANGE" : "UNUSUAL"));
        measurement.putAll(numbers);
        if (s == null) return new Result(List.of(), measurement);
        Map<String, Object> detail = new LinkedHashMap<>(numbers);
        detail.put("comparedWith", "this account's earlier windows of " + f.windowDays() + " days (" + history.size() + " eligible dated records)");
        detail.put("minimumBurstCount", f.minBurstCount());
        return new Result(List.of(Finding.indicator(M, "CHEQUE_FREQUENCY_BURST", capped(s),
                List.of(new Basis("confirmedChequeDate", Basis.CONFIRMED_VALUE), hist), List.of(), List.of(), detail)), measurement);
    }

    // ---- A5: a payee not seen before for this account (weak at most) ---------------------------------------------------
    /**
     * @param subjectPayee   the confirmed payee, already normalised
     * @param historyPayees  confirmed payees of the account's other eligible cheques, already normalised
     * @param referenceList  the account's reference payee list from the banking provider (mock data today), normalised; empty Optional = no list available
     */
    Result newPayee(String subjectPayee, List<String> historyPayees, Optional<Set<String>> referenceList) {
        Basis hist = new Basis("sameAccountConfirmedPayees", Basis.INTERNAL_RECORD);
        Set<String> seen = new HashSet<>(historyPayees);
        boolean listed = referenceList.map(l -> l.contains(subjectPayee)).orElse(false);
        Map<String, Object> numbers = map("historyCount", historyPayees.size(), "distinctPayeesSeen", seen.size(),
                "referenceListAvailable", referenceList.isPresent(), "referenceListSize", referenceList.map(Set::size).orElse(0));
        if (listed) return normal("A5", "KNOWN_FROM_REFERENCE_LIST", numbers);
        if (historyPayees.size() < p.payee().minHistory()) {
            return inconclusive("A5", "INSUFFICIENT_PAYEE_HISTORY", hist, map("historyCount", historyPayees.size(), "minimumHistory", p.payee().minHistory(),
                    "referenceListAvailable", referenceList.isPresent()));
        }
        if (seen.contains(subjectPayee)) return normal("A5", "SEEN_BEFORE_FOR_ACCOUNT", numbers);
        Map<String, Object> measurement = new LinkedHashMap<>(map("detector", "A5", "assessed", true, "result", "UNUSUAL"));
        measurement.putAll(numbers);
        Map<String, Object> detail = new LinkedHashMap<>(numbers);
        detail.put("comparedWith", "payees on this account's earlier confirmed cheques" + (referenceList.isPresent() ? " and its reference payee list" : ""));
        detail.put("note", "A new payee is common and legitimate; this is a weak indicator at most.");
        List<Basis> basis = new ArrayList<>(List.of(new Basis("confirmedPayee", Basis.CONFIRMED_VALUE), hist));
        return new Result(List.of(Finding.indicator(M, "NEW_PAYEE_FOR_ACCOUNT", Strength.WEAK, basis, List.of(), List.of(), detail)), measurement);
    }

    private static Result normal(String detector, String why, Map<String, Object> numbers) {
        Map<String, Object> m = new LinkedHashMap<>(map("detector", detector, "assessed", true, "result", "WITHIN_NORMAL_RANGE", "because", why));
        m.putAll(numbers);
        return new Result(List.of(), m);
    }
}
