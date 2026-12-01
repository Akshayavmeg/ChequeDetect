package com.massmutual.cheque.validation;

/** Where an input or reference came from (design 3.2). Qualified sources may support PASS/FAIL. */
public enum EvidenceSource {
    OPERATOR_CONFIRMED(true),
    OPERATOR_PROVIDED(true),
    AUTHORITATIVE_DATA(true),
    INTERNAL_RECORD(true),
    SYSTEM_CLOCK_CONFIG(true),
    OCR_EVALUATED_RULE(true), // qualified unless reliability-flagged
    OCR_PROXY(false),
    OCR_UNVERIFIED(false),
    NOT_AVAILABLE(false); // the input does not exist (nothing read, nothing confirmed)

    private final boolean qualified;

    EvidenceSource(boolean qualified) { this.qualified = qualified; }

    public boolean qualified() { return qualified; }
}
