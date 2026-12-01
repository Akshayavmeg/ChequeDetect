package com.massmutual.cheque.validation;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** English / Indian-system amount in words -> number ("two thousand five hundred and fifty paise only" style). Empty when any word is not understood. */
final class AmountWords {
    private AmountWords() {}

    private static final Map<String, Integer> SMALL = Map.ofEntries(Map.entry("zero", 0), Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4),
            Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11),
            Map.entry("twelve", 12), Map.entry("thirteen", 13), Map.entry("fourteen", 14), Map.entry("fifteen", 15), Map.entry("sixteen", 16), Map.entry("seventeen", 17),
            Map.entry("eighteen", 18), Map.entry("nineteen", 19), Map.entry("twenty", 20), Map.entry("thirty", 30), Map.entry("forty", 40), Map.entry("fifty", 50),
            Map.entry("sixty", 60), Map.entry("seventy", 70), Map.entry("eighty", 80), Map.entry("ninety", 90));
    private static final Map<String, Long> SCALE = Map.of("thousand", 1_000L, "lakh", 100_000L, "lakhs", 100_000L, "lac", 100_000L, "crore", 10_000_000L, "crores", 10_000_000L);

    static Optional<BigDecimal> parse(String text) {
        String[] t = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", " ").trim().split("\\s+");
        long total = 0, current = 0, paise = 0;
        boolean inPaise = false, any = false;
        for (String w : t) {
            if (w.isEmpty() || w.equals("and") || w.equals("only") || w.equals("rupees") || w.equals("rupee") || w.equals("rs")) { if (w.startsWith("rupee") || w.equals("rs")) { total += current; current = 0; } continue; }
            if (w.equals("paise") || w.equals("paisa")) { paise = current; current = 0; inPaise = true; continue; }
            Integer s = SMALL.get(w);
            if (s != null) { current += s; any = true; }
            else if (w.equals("hundred")) { current = (current == 0 ? 1 : current) * 100; any = true; }
            else if (SCALE.containsKey(w)) { total += (current == 0 ? 1 : current) * SCALE.get(w); current = 0; any = true; }
            else return Optional.empty();
        }
        if (!any) return Optional.empty();
        if (!inPaise) total += current;
        return Optional.of(BigDecimal.valueOf(total).add(BigDecimal.valueOf(paise, 2)));
    }
}
