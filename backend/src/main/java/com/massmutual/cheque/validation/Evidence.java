package com.massmutual.cheque.validation;

/** One consequential input or reference of a result, with its source. Never carries the value itself. */
public record Evidence(String input, EvidenceSource source, EvidenceRole role, Double ocrConfidence, boolean reliabilityFlagged) {

    public static Evidence in(String input, EvidenceSource source) { return new Evidence(input, source, EvidenceRole.INPUT, null, false); }
    public static Evidence ref(String input, EvidenceSource source) { return new Evidence(input, source, EvidenceRole.REFERENCE, null, false); }
    public static Evidence info(String input, EvidenceSource source) { return new Evidence(input, source, EvidenceRole.INFORMATIONAL, null, false); }

    public Evidence withConfidence(Double c) { return new Evidence(input, source, role, c, reliabilityFlagged); }
    public Evidence flagged(boolean f) { return new Evidence(input, source, role, ocrConfidence, f); }
    public Evidence asInfo() { return new Evidence(input, source, EvidenceRole.INFORMATIONAL, ocrConfidence, reliabilityFlagged); }

    /** An input that may not support PASS/FAIL. */
    public boolean unqualifiedInput() { return role == EvidenceRole.INPUT && (!source.qualified() || reliabilityFlagged); }
}
