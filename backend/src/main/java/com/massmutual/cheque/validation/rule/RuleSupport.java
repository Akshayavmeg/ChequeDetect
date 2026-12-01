package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.AccountResolution;
import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationStatus;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.OcrView;
import com.massmutual.cheque.validation.ValidationContext;
import java.util.ArrayList;
import java.util.List;

/** Evidence builders shared by the rules. Evidence names an input and its source, never its value. */
final class RuleSupport {
    private RuleSupport() {}

    /** The OCR cheque number as evidence: tested rule, flagged when unreliable (design 3.2). */
    static Evidence chequeNumber(ValidationContext ctx) {
        OcrView.Field f = ctx.ocr().field("chequeNumber");
        if (!f.detected()) return Evidence.in("chequeNumber", EvidenceSource.NOT_AVAILABLE);
        return Evidence.in("chequeNumber", EvidenceSource.OCR_EVALUATED_RULE).withConfidence(f.confidence()).flagged(ctx.chequeNumberFlagged());
    }

    static Evidence ifsc(ValidationContext ctx) {
        OcrView.Field f = ctx.ocr().field("ifsc");
        if (!f.detected()) return Evidence.in("ifsc", EvidenceSource.NOT_AVAILABLE);
        return Evidence.in("ifsc", EvidenceSource.OCR_EVALUATED_RULE).withConfidence(f.confidence()).flagged(ctx.ifscFlagged());
    }

    /** Account number as evidence: only an operator-confirmed value is qualified; the OCR reading is unverified. */
    static Evidence confirmed(ValidationContext ctx, ConfirmField field, String name, String ocrKey) {
        ConfirmationStatus st = ctx.confirmation(field).status();
        if (st.hasValue()) return Evidence.in(name, EvidenceSource.OPERATOR_CONFIRMED);
        OcrView.Field f = ocrKey == null ? OcrView.MISSING : ctx.ocr().field(ocrKey);
        if (st == ConfirmationStatus.UNCONFIRMED && f.detected()) return Evidence.in(name, EvidenceSource.OCR_UNVERIFIED).withConfidence(f.confidence());
        return Evidence.in(name, EvidenceSource.NOT_AVAILABLE);
    }

    static Evidence account(ValidationContext ctx) {
        return confirmed(ctx, ConfirmField.ACCOUNT_NUMBER, "accountNumber", "accountNumber");
    }

    /** Codes explaining why the account is not usable (empty if resolved). */
    static List<String> accountReason(AccountResolution a) {
        List<String> l = new ArrayList<>();
        if (!a.resolved()) l.add(a.reasonCode());
        return l;
    }

    static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
}
