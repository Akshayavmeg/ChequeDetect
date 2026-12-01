package com.massmutual.cheque.fraud;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Fixtures: invented values only. No cheque image, evaluation-dataset file or real cheque content is used anywhere in the fraud tests. */
final class FraudFx {
    private FraudFx() {}

    static final UUID CHEQUE = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    static final UUID OTHER = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
    static final UUID OTHER2 = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    static FraudProperties props() { return props(false, false, false, false); }

    static FraudProperties props(boolean tampering, boolean duplicate, boolean signature, boolean patterns) {
        return new FraudProperties(Map.of("TAMPERING", tampering, "DUPLICATE", duplicate, "SIGNATURE", signature, "PATTERNS", patterns),
                new FraudProperties.Patterns(24, 5, 10, 3, 6, 5, 10), new FraudProperties.Tampering("WEAK"), 600);
    }

    static FraudProperties all() { return props(true, true, true, true); }

    /** In-memory FraudData. Deliberately has no uploader, IP, amount or signature-reference data to give. */
    static final class Data implements FraudData {
        M5Snapshot m5;
        final Map<String, String> confirmed = new HashMap<>();
        int burst, payeeReuse, dateCluster;
        byte[] file = new byte[] {1, 2, 3};
        List<Region> boxes = List.of(new Region(1, List.of(10, 10, 100, 40)));
        final List<String> calls = new ArrayList<>();

        static M5Snapshot snapshot(String account, DuplicateRef... refs) {
            return new M5Snapshot(UUID.randomUUID(), 2, "NEEDS_REVIEW", false, true, account, refs.length > 0 ? "FAIL" : "PASS", List.of(refs), OffsetDateTime.now());
        }

        @Override public Optional<M5Snapshot> latestValidation(UUID id) { return Optional.ofNullable(m5); }
        @Override public byte[] fileBytes(UUID id) { calls.add("file"); return file; }
        @Override public List<Region> ocrBoxes(UUID id) { return boxes; }
        @Override public OffsetDateTime ocrProcessedAt(UUID id) { return OffsetDateTime.parse("2026-11-28T09:00:00Z"); }
        @Override public Double ocrConfidence(UUID id) { return 0.9; }
        @Override public int otherChequesForAccountSince(UUID id, String acct, OffsetDateTime since) { return burst; }
        @Override public Optional<String> confirmedValue(UUID id, String field) { return Optional.ofNullable(confirmed.get(field)); }
        @Override public int otherChequesSamePayeeOtherAccounts(UUID id, String acct, String payee) { return payeeReuse; }
        @Override public int otherChequesSameAccountSameDate(UUID id, String acct, String date) { return dateCluster; }
    }

    /** Scripted AI service. */
    static final class Ai implements FraudAiClient {
        String integrity = INTEGRITY_WITH_STRONG_INDICATOR;
        String signature = SIGNATURE_LOCATED;
        RuntimeException failure;
        int integrityCalls, signatureCalls;
        String lastBoxes;

        @Override public String integrity(byte[] file) { integrityCalls++; if (failure != null) throw failure; return integrity; }
        @Override public String signatureAssess(byte[] file, String boxes) { signatureCalls++; lastBoxes = boxes; if (failure != null) throw failure; return signature; }
    }

    static final String INTEGRITY_WITH_STRONG_INDICATOR = """
        {"applicable":true,"reasons":[],
         "facts":[{"code":"SOFTWARE_TAG_PRESENT","detail":{"present":true}},{"code":"EDITOR_SOFTWARE_TAG","detail":{"editorFamily":"photoshop"}}],
         "indicators":[{"code":"NOISE_LEVEL_INCONSISTENCY","strength":"STRONG","regions":[{"page":1,"bbox":[10,20,100,200]}],
                        "detail":{"comparedWith":"flat background blocks of the same page","blocks":9,"peakRobustZ":72.5}}],
         "limitations":["UNCALIBRATED_THRESHOLDS","NO_EVALUATION_DATA"],"pagesAnalysed":1}""";

    static final String INTEGRITY_CLEAN = """
        {"applicable":true,"reasons":[],"facts":[],"indicators":[],"limitations":["UNCALIBRATED_THRESHOLDS"],"pagesAnalysed":1}""";

    static final String INTEGRITY_NOT_APPLICABLE = """
        {"applicable":false,"reasons":["PAGE1_IMAGE_TOO_SMALL"],"facts":[],"indicators":[],"limitations":["UNCALIBRATED_THRESHOLDS"],"pagesAnalysed":1}""";

    static final String SIGNATURE_LOCATED = """
        {"located":true,"region":{"page":1,"bbox":[1100,600,1400,690]},"locatorSupport":"MEDIUM",
         "quality":{"usable":true,"flags":[],"measures":{"widthPx":300,"heightPx":90,"inkRatio":0.12,"sharpness":80.5,"lineShare":0.0}},
         "comparisonPerformed":false,"limitations":["UNCALIBRATED_HEURISTICS","NO_SIGNATURE_COMPARISON_IN_THIS_RELEASE"]}""";

    static final String SIGNATURE_NOT_LOCATED = """
        {"located":false,"region":null,"locatorSupport":null,"quality":null,"comparisonPerformed":false,"limitations":["UNCALIBRATED_HEURISTICS"]}""";
}
