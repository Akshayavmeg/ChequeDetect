package com.massmutual.cheque.anomaly;

import static org.assertj.core.api.Assertions.assertThat;

import com.massmutual.cheque.anomaly.AnomalyDetectors.Result;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudEvidenceGuard;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.FraudProperties;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.PriorityCalculator;
import com.massmutual.cheque.fraud.ReviewPriority;
import com.massmutual.cheque.fraud.Strength;
import com.massmutual.cheque.fraud.Tier;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** M7 detectors on generic invented numbers: normal, unusual, insufficient-history, boundary and missing-data cases. No database, no cheque data. */
class AnomalyDetectorsTest {

    private static AnomalyProperties props(String cap) {
        return new AnomalyProperties(cap, 200, new AnomalyProperties.Amount(10, 3.5, 6.0, 0.05), new AnomalyProperties.Step(5, 3.0, 5.0),
                new AnomalyProperties.Frequency(10, 7, 4, 3.0, 5.0), new AnomalyProperties.Payee(10));
    }

    private static final AnomalyDetectors D = new AnomalyDetectors(props("MODERATE"));

    private static BigDecimal bd(double v) { return BigDecimal.valueOf(v); }

    private static List<BigDecimal> same(double v, int n) { return IntStream.range(0, n).mapToObj(i -> bd(v)).toList(); }

    /** Tight history around 1000: MAD 10 gives 14.8, below the 5% floor (50), so the FLOOR sets the scale: small differences are never weak-flagged. */
    private static final List<BigDecimal> SPREAD = List.of(1000, 1020, 980, 1010, 990, 1005, 995, 1015, 985, 1000).stream().map(i -> bd(i)).toList();

    /** Wide history: median 1000, MAD 100 -> scale 148.26, above the floor, so the MAD sets the scale. */
    private static final List<BigDecimal> WIDE = List.of(700, 800, 900, 1000, 1000, 1000, 1100, 1200, 1300, 1000).stream().map(i -> bd(i)).toList();

    private static String code(Result r) { return r.findings().get(0).code(); }

    private static Strength strength(Result r) { return r.findings().get(0).strength(); }

    // ---- A1 ---------------------------------------------------------------------------------------------------
    @Test
    void a1_normalAmountIsWithinRange_andProducesNoFinding() {
        Result r = D.amountOutlier(bd(1000), SPREAD);
        assertThat(r.findings()).isEmpty();
        assertThat(r.assessed()).isTrue();
        assertThat(r.measurement()).containsEntry("result", "WITHIN_NORMAL_RANGE").containsEntry("historyCount", 10);
        assertThat(D.amountOutlier(bd(1170), SPREAD).findings()).isEmpty();      // deviation 3.4 against the floor scale: below the weak threshold
        assertThat(D.amountOutlier(bd(1100), WIDE).findings()).isEmpty();
    }

    @Test
    void a1_unusualHighAndLowAmountsAreIndicatorsWithOrdinalStrength() {
        Result weak = D.amountOutlier(bd(1600), WIDE);                            // deviation 4.05 (scale from the MAD)
        assertThat(code(weak)).isEqualTo("AMOUNT_HIGH_FOR_ACCOUNT");
        assertThat(strength(weak)).isEqualTo(Strength.WEAK);
        Result high = D.amountOutlier(bd(2000), WIDE);                            // 6.74
        assertThat(strength(high)).isEqualTo(Strength.MODERATE);
        Result low = D.amountOutlier(bd(0.01), WIDE);                             // far below
        assertThat(code(low)).isEqualTo("AMOUNT_LOW_FOR_ACCOUNT");
        assertThat(strength(low)).isEqualTo(Strength.MODERATE);
        assertThat(strength(D.amountOutlier(bd(400), WIDE))).isEqualTo(Strength.WEAK);        // -4.05
        assertThat(weak.measurement()).containsEntry("scaleFromFloor", false);
        assertThat(low.findings().get(0).detail()).containsEntry("direction", "LOW").containsKey("comparedWith");
    }

    @Test
    void a1_thresholdsAreInclusiveAtTheExactBoundary() {
        List<BigDecimal> h = same(1000, 10);                                      // identical history: scale = 5% of the median = 50
        assertThat(D.amountOutlier(bd(1149.99), h).findings()).isEmpty();         // 2.9998
        assertThat(strength(D.amountOutlier(bd(1175), h))).isEqualTo(Strength.WEAK);      // exactly 3.5
        assertThat(strength(D.amountOutlier(bd(1299.99), h))).isEqualTo(Strength.WEAK);
        assertThat(strength(D.amountOutlier(bd(1300), h))).isEqualTo(Strength.MODERATE);  // exactly 6.0
        assertThat(D.amountOutlier(bd(1000), h).measurement()).containsEntry("scaleFromFloor", true);
    }

    @Test
    void a1_insufficientHistoryIsInconclusive_andTheMinimumIsExact() {
        Result nine = D.amountOutlier(bd(1_000_000), same(1000, 9));
        assertThat(nine.findings()).hasSize(1);
        assertThat(nine.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(code(nine)).isEqualTo("INSUFFICIENT_AMOUNT_HISTORY");
        assertThat(nine.findings().get(0).detail()).containsEntry("historyCount", 9).containsEntry("minimumHistory", 10);
        assertThat(nine.assessed()).isFalse();
        assertThat(D.amountOutlier(bd(1_000_000), List.of()).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(D.amountOutlier(bd(1_000_000), same(1000, 10)).findings().get(0).tier()).isEqualTo(Tier.SUSPICIOUS_INDICATOR);
    }

    @Test
    void a1_neverStrong_evenForAnAbsurdAmount_andTheConfiguredCapApplies() {
        assertThat(strength(D.amountOutlier(bd(999_999_999.99), SPREAD))).isEqualTo(Strength.MODERATE);
        assertThat(strength(new AnomalyDetectors(props("WEAK")).amountOutlier(bd(2000), WIDE))).isEqualTo(Strength.WEAK);   // would be MODERATE uncapped
    }

    // ---- A2 ---------------------------------------------------------------------------------------------------
    @Test
    void a2_stepChangeBoundariesAndDirection() {
        List<BigDecimal> recent = same(1000, 5);
        assertThat(D.stepChange(bd(2999.99), recent).findings()).isEmpty();
        Result up = D.stepChange(bd(3000), recent);                               // ratio exactly 3
        assertThat(code(up)).isEqualTo("AMOUNT_STEP_CHANGE");
        assertThat(strength(up)).isEqualTo(Strength.WEAK);
        assertThat(up.findings().get(0).detail()).containsEntry("direction", "UP");
        assertThat(strength(D.stepChange(bd(5000), recent))).isEqualTo(Strength.MODERATE);   // exactly 5
        Result down = D.stepChange(bd(333.33), recent);                           // inverse ratio 3.00003
        assertThat(strength(down)).isEqualTo(Strength.WEAK);
        assertThat(down.findings().get(0).detail()).containsEntry("direction", "DOWN");
        assertThat(strength(D.stepChange(bd(200), recent))).isEqualTo(Strength.MODERATE);    // 1/5
        assertThat(D.stepChange(bd(1000), recent).findings()).isEmpty();
    }

    @Test
    void a2_usesOnlyTheNewestRecords_andNeedsEnoughOfThem() {
        List<BigDecimal> history = new ArrayList<>(same(1000, 5));
        history.add(bd(1_000_000));                                               // older and extreme: must not move the median
        assertThat(D.stepChange(bd(1000), history).findings()).isEmpty();
        Result four = D.stepChange(bd(1_000_000), same(1000, 4));
        assertThat(four.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(code(four)).isEqualTo("INSUFFICIENT_RECENT_AMOUNTS");
        assertThat(four.assessed()).isFalse();
    }

    // ---- A4 ---------------------------------------------------------------------------------------------------
    private static final LocalDate START = LocalDate.of(2026, 1, 5);

    private static List<LocalDate> weekly(int n) { return IntStream.range(0, n).mapToObj(i -> START.plusDays(7L * i)).toList(); }

    private static List<LocalDate> weeklyPlusCluster(int weeks, LocalDate clusterDay, int clusterSize) {
        List<LocalDate> l = new ArrayList<>(weekly(weeks));
        for (int i = 0; i < clusterSize; i++) l.add(clusterDay.minusDays(i % 3));
        return l;
    }

    @Test
    void a4_aSteadyAccountIsNormal_andABurstAboveItsOwnHabitIsAnIndicator() {
        List<LocalDate> steady = weekly(12);                                       // one cheque per week
        LocalDate day = START.plusDays(7L * 12);
        assertThat(D.frequencyBurst(day, steady).findings()).isEmpty();            // 1 in the window
        assertThat(D.frequencyBurst(day, steady).measurement()).containsEntry("chequesInWindowIncludingThis", 1).containsEntry("result", "WITHIN_NORMAL_RANGE");

        LocalDate burstDay = START.plusDays(7L * 20);
        Result three = D.frequencyBurst(burstDay, withDays(steady, burstDay, 2));  // 2 earlier + this = 3: below the minimum burst count
        assertThat(three.findings()).isEmpty();
        Result four = D.frequencyBurst(burstDay, withDays(steady, burstDay, 4));   // 5 in the window, typical 1 -> deviation 4
        assertThat(code(four)).isEqualTo("CHEQUE_FREQUENCY_BURST");
        assertThat(strength(four)).isEqualTo(Strength.WEAK);
        Result six = D.frequencyBurst(burstDay, withDays(steady, burstDay, 6));    // 7 in the window -> deviation 6
        assertThat(strength(six)).isEqualTo(Strength.MODERATE);
        assertThat(six.findings().get(0).detail()).containsEntry("windowDays", 7).containsKey("comparedWith");
    }

    private static List<LocalDate> withDays(List<LocalDate> base, LocalDate end, int extra) {
        List<LocalDate> l = new ArrayList<>(base);
        for (int i = 0; i < extra; i++) l.add(end.minusDays(i % 3));
        return l;
    }

    @Test
    void a4_datesAfterTheSubjectDateAreNotCounted_andShortHistoryIsInconclusive() {
        LocalDate day = START.plusDays(7L * 12);
        List<LocalDate> future = new ArrayList<>(weekly(12));
        for (int i = 1; i <= 8; i++) future.add(day.plusDays(i));                  // later dates must not make this cheque look like a burst
        assertThat(D.frequencyBurst(day, future).measurement()).containsEntry("chequesInWindowIncludingThis", 1);
        Result r = D.frequencyBurst(day, weekly(9));
        assertThat(r.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(code(r)).isEqualTo("INSUFFICIENT_DATE_HISTORY");
        assertThat(r.assessed()).isFalse();
        assertThat(D.frequencyBurst(day, weekly(10)).assessed()).isTrue();
    }

    @Test
    void a4_theSevenDayWindowIncludesTheSixthDayBeforeAndExcludesTheSeventh() {
        LocalDate day = START.plusDays(7L * 20);
        List<LocalDate> inside = new ArrayList<>(weekly(12));
        for (int i = 0; i < 4; i++) inside.add(day.minusDays(6));                  // exactly at the start of the window [day-6, day]
        assertThat(D.frequencyBurst(day, inside).measurement()).containsEntry("chequesInWindowIncludingThis", 5);
        List<LocalDate> outside = new ArrayList<>(weekly(12));
        for (int i = 0; i < 4; i++) outside.add(day.minusDays(7));                 // one day too early
        assertThat(D.frequencyBurst(day, outside).measurement()).containsEntry("chequesInWindowIncludingThis", 1);
        assertThat(D.frequencyBurst(day, outside).findings()).isEmpty();
        assertThat(code(D.frequencyBurst(day, inside))).isEqualTo("CHEQUE_FREQUENCY_BURST");
    }

    @Test
    void a4_anAccountThatIsAlwaysBusyIsNotFlaggedForItsUsualRhythm() {
        List<LocalDate> busy = new ArrayList<>();
        for (int w = 0; w < 12; w++) for (int d = 0; d < 5; d++) busy.add(START.plusDays(7L * w + d));   // five cheques a week, every week
        LocalDate day = START.plusDays(7L * 12 + 4);
        assertThat(D.frequencyBurst(day, withDays(busy, day, 4)).findings()).isEmpty(); // 5 in this window is this account's normal
    }

    // ---- A5 ---------------------------------------------------------------------------------------------------
    private static List<String> payees(int n) { return IntStream.range(0, n).mapToObj(i -> i % 2 == 0 ? "PAYEE ONE" : "PAYEE TWO").toList(); }

    @Test
    void a5_aPayeeSeenBeforeOrOnTheReferenceListIsNormal() {
        assertThat(D.newPayee("PAYEE ONE", payees(10), Optional.empty()).findings()).isEmpty();
        assertThat(D.newPayee("PAYEE ONE", payees(10), Optional.empty()).measurement()).containsEntry("because", "SEEN_BEFORE_FOR_ACCOUNT");
        Result listed = D.newPayee("PAYEE NINE", List.of(), Optional.of(Set.of("PAYEE NINE")));   // on the list: normal even with no history at all
        assertThat(listed.findings()).isEmpty();
        assertThat(listed.assessed()).isTrue();
    }

    @Test
    void a5_aNewPayeeIsAWeakIndicatorAtMost_neverStronger() {
        Result r = D.newPayee("PAYEE NINE", payees(10), Optional.of(Set.of("LISTED ONE")));
        assertThat(code(r)).isEqualTo("NEW_PAYEE_FOR_ACCOUNT");
        assertThat(strength(r)).isEqualTo(Strength.WEAK);
        assertThat(new AnomalyDetectors(props("MODERATE")).newPayee("X", payees(500), Optional.empty()).findings().get(0).strength()).isEqualTo(Strength.WEAK);
        assertThat(r.findings().get(0).detail()).containsEntry("referenceListAvailable", true).containsKey("comparedWith");
        assertThat(D.newPayee("PAYEE NINE", payees(10), Optional.empty()).findings().get(0).detail().get("referenceListAvailable")).isEqualTo(false);
    }

    @Test
    void a5_shortHistoryWithoutAReferenceMatchIsInconclusive() {
        Result r = D.newPayee("PAYEE NINE", payees(9), Optional.of(Set.of("LISTED ONE")));
        assertThat(r.findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
        assertThat(code(r)).isEqualTo("INSUFFICIENT_PAYEE_HISTORY");
        assertThat(r.assessed()).isFalse();
        assertThat(D.newPayee("PAYEE NINE", List.of(), Optional.empty()).findings().get(0).tier()).isEqualTo(Tier.INCONCLUSIVE);
    }

    @Test
    void thePayeeNormalisationUsedByTheDataLayerIgnoresCaseAndSpacing() {
        assertThat(JpaAnomalyData.normalise("  test   Payee\tAlpha ")).isEqualTo("TEST PAYEE ALPHA");
        assertThat(JpaAnomalyData.normalise(null)).isEmpty();
    }

    // ---- shared rules ----------------------------------------------------------------------------------------------
    private List<Finding> everyIndicator() {
        List<Finding> all = new ArrayList<>();
        all.addAll(D.amountOutlier(bd(2000), WIDE).findings());
        all.addAll(D.amountOutlier(bd(0.01), WIDE).findings());
        all.addAll(D.stepChange(bd(5000), same(1000, 5)).findings());
        all.addAll(D.frequencyBurst(START.plusDays(7L * 20), withDays(weekly(12), START.plusDays(7L * 20), 6)).findings());
        all.addAll(D.newPayee("PAYEE NINE", payees(10), Optional.empty()).findings());
        return all;
    }

    @Test
    void everyIndicatorSurvivesTheEvidenceGuardUnchanged_andNoneIsStrong() {
        FraudProperties fp = new FraudProperties(Map.of("ANOMALY", true), new FraudProperties.Patterns(24, 5, 10, 3, 6, 5, 10), new FraudProperties.Tampering("WEAK"), 600);
        List<Finding> all = everyIndicator();
        assertThat(all).hasSize(5).allSatisfy(f -> assertThat(f.tier()).isEqualTo(Tier.SUSPICIOUS_INDICATOR));
        ModuleResult out = new FraudEvidenceGuard(fp).check(new ModuleResult(FraudModule.ANOMALY, ModuleStatus.COMPLETED, null, all, List.of(), Map.of(), 1));
        assertThat(out.findings()).isEqualTo(all);                                // not rewritten, not demoted
        assertThat(out.limitations()).noneMatch(l -> l.startsWith(FraudEvidenceGuard.REWRITTEN));
        assertThat(all).allSatisfy(f -> assertThat(f.strength()).isIn(Strength.WEAK, Strength.MODERATE));
        // the guard itself would cap a STRONG anomaly indicator
        Finding strong = Finding.indicator(FraudModule.ANOMALY, "AMOUNT_HIGH_FOR_ACCOUNT", Strength.STRONG, all.get(0).evidence(), List.of(), List.of(), all.get(0).detail());
        ModuleResult capped = new FraudEvidenceGuard(fp).check(new ModuleResult(FraudModule.ANOMALY, ModuleStatus.COMPLETED, null, List.of(strong), List.of(), Map.of(), 1));
        assertThat(capped.findings().get(0).strength()).isEqualTo(Strength.MODERATE);
    }

    @Test
    void noFindingOrMeasurementCarriesAProbabilityPercentageOrConfidenceScore() {
        List<Result> results = List.of(D.amountOutlier(bd(2000), WIDE), D.amountOutlier(bd(1000), SPREAD), D.amountOutlier(bd(1), same(1, 3)),
                D.stepChange(bd(5000), same(1000, 5)), D.frequencyBurst(START, weekly(12)), D.newPayee("X", payees(10), Optional.empty()));
        for (Result r : results) {
            for (Finding f : r.findings()) assertThat(f.detail().keySet()).noneMatch(k -> k.toLowerCase().matches(".*(probab|percent|score|confidence|likelihood|risk).*"));
            assertThat(r.measurement().keySet()).noneMatch(k -> k.toLowerCase().matches(".*(probab|percent|score|confidence|likelihood|risk).*"));
            assertThat(r.measurement()).containsKey("detector").containsKey("assessed");
        }
    }

    @Test
    void aSingleAnomalyIndicatorNeverReachesHigh_butIndependentModulesStillCan() {
        PriorityCalculator calc = new PriorityCalculator();
        List<Finding> moderate = everyIndicator().stream().filter(f -> f.strength() == Strength.MODERATE).toList();
        assertThat(moderate.size()).isGreaterThanOrEqualTo(3);
        ModuleResult anomalyOnly = new ModuleResult(FraudModule.ANOMALY, ModuleStatus.COMPLETED, null, moderate, List.of(), Map.of(), 1);
        assertThat(calc.calculate(List.of(anomalyOnly)).priority()).isEqualTo(ReviewPriority.ELEVATED);   // several indicators, still ONE module
        ModuleResult patterns = new ModuleResult(FraudModule.PATTERNS, ModuleStatus.COMPLETED, null, List.of(Finding.indicator(FraudModule.PATTERNS, "ACCOUNT_BURST", Strength.MODERATE,
                moderate.get(0).evidence(), List.of(), List.of(), Map.of("comparedWith", "x"))), List.of(), Map.of(), 1);
        assertThat(calc.calculate(List.of(anomalyOnly, patterns)).priority()).isEqualTo(ReviewPriority.HIGH);  // two independent modules
        ModuleResult weakOnly = new ModuleResult(FraudModule.ANOMALY, ModuleStatus.COMPLETED, null, D.amountOutlier(bd(1600), WIDE).findings(), List.of(), Map.of(), 1);
        assertThat(weakOnly.findings()).hasSize(1).allSatisfy(f -> assertThat(f.strength()).isEqualTo(Strength.WEAK));
        assertThat(calc.calculate(List.of(weakOnly)).priority()).isEqualTo(ReviewPriority.NONE_RAISED);   // weak indicators never raise the band
        ModuleResult inconclusive = new ModuleResult(FraudModule.ANOMALY, ModuleStatus.INCONCLUSIVE, "NOTHING_ASSESSABLE", D.amountOutlier(bd(5), List.of()).findings(), List.of(), Map.of(), 1);
        assertThat(calc.calculate(List.of(inconclusive)).priority()).isEqualTo(ReviewPriority.NONE_RAISED);
    }

    @Test
    void theShippedThresholdsAreExactlyTheDocumentedAssumptions() throws Exception {
        org.springframework.beans.factory.config.YamlPropertiesFactoryBean f = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
        for (String file : List.of("src/main/resources/application.yml", "src/test/resources/application.yml")) {
            f.setResources(new org.springframework.core.io.FileSystemResource(file));
            java.util.Properties p = f.getObject();
            Map<String, String> expected = Map.ofEntries(Map.entry("max-strength", "MODERATE"), Map.entry("baseline-limit", "200"), Map.entry("amount.min-history", "10"),
                    Map.entry("amount.deviation-weak", "3.5"), Map.entry("amount.deviation-moderate", "6.0"), Map.entry("amount.relative-scale-floor", "0.05"),
                    Map.entry("step.recent-count", "5"), Map.entry("step.ratio-weak", "3.0"), Map.entry("step.ratio-moderate", "5.0"), Map.entry("frequency.min-history", "10"),
                    Map.entry("frequency.window-days", "7"), Map.entry("frequency.min-burst-count", "4"), Map.entry("frequency.deviation-weak", "3.0"),
                    Map.entry("frequency.deviation-moderate", "5.0"), Map.entry("payee.min-history", "10"));
            expected.forEach((k, v) -> assertThat(p.getProperty("app.anomaly." + k)).as(file + " " + k).isEqualTo(v));
        }
    }
}
