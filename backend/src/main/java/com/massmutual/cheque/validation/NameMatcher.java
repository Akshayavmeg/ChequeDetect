package com.massmutual.cheque.validation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Payee name similarity in [0,1]. Pure Java, no dependency. Names are never logged or stored. */
public final class NameMatcher {
    private static final Set<String> TITLES = Set.of("MR", "MRS", "MS", "DR", "SHRI", "SMT", "SRI");

    private NameMatcher() {}

    static List<String> tokens(String name) {
        String s = name == null ? "" : name.toUpperCase(Locale.ROOT);
        s = s.replaceAll("\\bM\\s*/\\s*S\\b", " ").replaceAll("\\bOR\\s+(BEARER|ORDER)\\b", " ").replaceAll("\\b(BEARER|ORDER)\\b", " ");
        s = s.replaceAll("[^\\p{L}]+", " ").trim();
        List<String> t = new ArrayList<>();
        for (String p : s.split(" ")) if (!p.isEmpty() && !TITLES.contains(p)) t.add(p);
        return t;
    }

    private static double tokenScore(String a, String b) {
        if (a.equals(b)) return 1.0;
        if ((a.length() == 1 && b.startsWith(a)) || (b.length() == 1 && a.startsWith(b))) return 0.9; // initial vs full name
        int d = lev(a, b);
        return Math.max(0.0, 1.0 - (double) d / Math.max(a.length(), b.length()));
    }

    private static int lev(String a, String b) {
        int[] prev = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] cur = new int[b.length() + 1];
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            prev = cur;
        }
        return prev[b.length()];
    }

    /** Order-tolerant greedy one-to-one token matching, averaged over the larger token count. */
    public static double similarity(String a, String b) {
        List<String> ta = tokens(a), tb = tokens(b);
        if (ta.isEmpty() || tb.isEmpty()) return 0.0;
        List<String> small = ta.size() <= tb.size() ? ta : tb;
        List<String> big = new ArrayList<>(ta.size() <= tb.size() ? tb : ta);
        double sum = 0;
        for (String s : small) {
            int best = -1;
            double bs = -1;
            for (int i = 0; i < big.size(); i++) {
                double sc = tokenScore(s, big.get(i));
                if (sc > bs) { bs = sc; best = i; }
            }
            sum += bs;
            big.remove(best);
        }
        return sum / Math.max(ta.size(), tb.size());
    }
}
