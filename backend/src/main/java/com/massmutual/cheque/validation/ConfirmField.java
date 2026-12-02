package com.massmutual.cheque.validation;

import java.util.Optional;

public enum ConfirmField {
    ACCOUNT_NUMBER("accountNumber"),
    PAYEE_NAME("payeeName"),
    CHEQUE_DATE("chequeDate"),
    EXPECTED_PAYEE(null), // operator-entered only: there is no OCR counterpart
    /** M7: operator-confirmed amount (rupees assumed, 2 decimals). No M5 rule consumes it. */
    AMOUNT("amountNumeric"),
    /** Operator-correctable OCR fields without a validation rule behind them (V14). Kept out of RULE_INPUTS. */
    AMOUNT_WORDS("amountWords"),
    BANK_NAME("bankName"),
    CHEQUE_NUMBER("chequeNumber"),
    IFSC("ifsc"),
    /** Operator-entered printed account-holder name (V17). No OCR counterpart. Compared only with a bank account-holder record; never with the payee. */
    ACCOUNT_HOLDER_NAME(null);

    /** The fields the M5 rules read. Staleness and run snapshots use exactly these, so confirming AMOUNT never changes M5 behaviour. */
    public static final java.util.List<ConfirmField> RULE_INPUTS = java.util.List.of(ACCOUNT_NUMBER, PAYEE_NAME, CHEQUE_DATE, EXPECTED_PAYEE);

    private final String ocrKey;

    ConfirmField(String ocrKey) { this.ocrKey = ocrKey; }

    public Optional<String> ocrKey() { return Optional.ofNullable(ocrKey); }
}
