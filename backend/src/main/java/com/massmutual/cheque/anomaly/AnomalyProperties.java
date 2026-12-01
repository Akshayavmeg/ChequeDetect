package com.massmutual.cheque.anomaly;

import com.massmutual.cheque.fraud.Strength;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * M7 detector settings. EVERY value is an unvalidated assumption: there is no labelled data and no base rate behind any threshold.
 * Changing them needs no code change, and enabling the module itself is a separate flag (app.fraud.modules.ANOMALY, false everywhere).
 *
 * @param maxStrength  highest strength an anomaly indicator may carry. MODERATE, so no anomaly indicator is ever STRONG.
 * @param baselineLimit most recent eligible records read for a baseline
 */
@ConfigurationProperties(prefix = "app.anomaly")
public record AnomalyProperties(String maxStrength, int baselineLimit, Amount amount, Step step, Frequency frequency, Payee payee) {

    /** A1: robust deviation of the confirmed amount from the same account's earlier confirmed amounts. */
    public record Amount(int minHistory, double deviationWeak, double deviationModerate, double relativeScaleFloor) {}

    /** A2: ratio of the confirmed amount to the median of the account's most recent confirmed amounts. */
    public record Step(int recentCount, double ratioWeak, double ratioModerate) {}

    /** A4: cheques in a trailing window of confirmed cheque dates, compared with the account's own earlier windows. */
    public record Frequency(int minHistory, int windowDays, int minBurstCount, double deviationWeak, double deviationModerate) {}

    /** A5: confirmed payee not seen before for the account (weak at most). */
    public record Payee(int minHistory) {}

    public Strength cap() { return Strength.valueOf(maxStrength); }
}
