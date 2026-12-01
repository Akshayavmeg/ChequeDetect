package com.massmutual.cheque.anomaly;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Small, deterministic statistics. Pure functions over plain numbers: no database, no randomness, no libraries. */
final class Stats {
    private Stats() {}

    /** Consistency constant that makes MAD comparable to a standard deviation for roughly normal data. */
    static final double MAD_SCALE = 1.4826;

    static double median(List<Double> values) {
        if (values.isEmpty()) throw new IllegalArgumentException("empty");
        double[] a = values.stream().mapToDouble(Double::doubleValue).sorted().toArray();
        int n = a.length;
        return n % 2 == 1 ? a[n / 2] : (a[n / 2 - 1] + a[n / 2]) / 2.0;
    }

    /** Median absolute deviation about the median. */
    static double mad(List<Double> values) {
        double m = median(values);
        return median(values.stream().map(v -> Math.abs(v - m)).toList());
    }

    /**
     * For every date, the number of dates (itself included) inside the trailing window [d - windowDays + 1, d].
     * Used for the account's own history of "how many cheques fall in one window".
     */
    static List<Integer> trailingCounts(List<LocalDate> dates, int windowDays) {
        LocalDate[] sorted = dates.stream().sorted().toArray(LocalDate[]::new);
        List<Integer> out = new ArrayList<>();
        for (LocalDate d : sorted) out.add(countInWindow(sorted, d, windowDays));
        return out;
    }

    /** Dates inside [end - windowDays + 1, end]. */
    static int countInWindow(LocalDate[] dates, LocalDate end, int windowDays) {
        LocalDate start = end.minusDays(windowDays - 1L);
        return (int) Arrays.stream(dates).filter(x -> !x.isBefore(start) && !x.isAfter(end)).count();
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
