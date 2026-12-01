package com.massmutual.cheque.validation;

import com.massmutual.cheque.validation.banking.BankingAccess;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;

/**
 * Shared READ-ONLY facts for one validation run. Each rule interprets them for itself; no rule reads another's result.
 */
public final class ValidationContext {

    public record Confirmed(ConfirmationStatus status, String value, int version) {
        public static final Confirmed NONE = new Confirmed(ConfirmationStatus.UNCONFIRMED, null, 0);
    }

    private final UUID chequeId;
    private final String fileSha256;
    private final OcrView ocr;
    private final Map<ConfirmField, Confirmed> confirmations;
    private final AccountResolution account;
    private final LocalDate businessDate;
    private final ValidationProperties props;
    private final BankingAccess banking;
    private final DuplicateLookup duplicates;

    private ValidationContext(Builder b) {
        this.chequeId = b.chequeId;
        this.fileSha256 = b.fileSha256;
        this.ocr = b.ocr;
        this.confirmations = new EnumMap<>(ConfirmField.class);
        this.confirmations.putAll(b.confirmations);
        this.account = b.account;
        this.businessDate = b.businessDate;
        this.props = b.props;
        this.banking = b.banking;
        this.duplicates = b.duplicates;
    }

    public UUID chequeId() { return chequeId; }
    public String fileSha256() { return fileSha256; }
    public OcrView ocr() { return ocr; }
    public AccountResolution account() { return account; }
    public LocalDate businessDate() { return businessDate; }
    public ValidationProperties props() { return props; }
    public BankingAccess banking() { return banking; }
    public DuplicateLookup duplicates() { return duplicates; }

    public Confirmed confirmation(ConfirmField f) { return confirmations.getOrDefault(f, Confirmed.NONE); }

    public boolean chequeNumberFlagged() { return ocr.chequeNumberFlagged(props.minFieldConfidence()); }
    public boolean ifscFlagged() { return ocr.ifscFlagged(props.minFieldConfidence()); }

    /**
     * Severity of a FAIL (design P4). WARNING unless the rule's business policy is confirmed (all flags ship false) and,
     * for rules that rely on banking data, the source is not the mock. PAYEE_MATCH and IFSC_BANK are never CRITICAL.
     */
    public Severity failSeverity(RuleId rule, boolean usesBankingData) {
        if (rule == RuleId.PAYEE_MATCH || rule == RuleId.IFSC_BANK) return Severity.WARNING;
        boolean policyConfirmed = props.confirmed(rule);
        boolean sourceOk = !usesBankingData || !"MOCK".equals(banking.sourceId());
        return policyConfirmed && sourceOk ? Severity.CRITICAL : Severity.WARNING;
    }

    public Builder toBuilder() {
        Builder b = new Builder();
        b.chequeId = chequeId;
        b.fileSha256 = fileSha256;
        b.ocr = ocr;
        b.confirmations.putAll(confirmations);
        b.account = account;
        b.businessDate = businessDate;
        b.props = props;
        b.banking = banking;
        b.duplicates = duplicates;
        return b;
    }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        UUID chequeId = UUID.randomUUID();
        String fileSha256 = "0".repeat(64);
        OcrView ocr;
        final Map<ConfirmField, Confirmed> confirmations = new EnumMap<>(ConfirmField.class);
        AccountResolution account = AccountResolution.of(AccountResolution.Status.NOT_CONFIRMED);
        LocalDate businessDate;
        ValidationProperties props;
        BankingAccess banking = BankingAccess.none();
        DuplicateLookup duplicates;

        public Builder chequeId(UUID v) { chequeId = v; return this; }
        public Builder fileSha256(String v) { fileSha256 = v; return this; }
        public Builder ocr(OcrView v) { ocr = v; return this; }
        public Builder confirm(ConfirmField f, Confirmed c) { confirmations.put(f, c); return this; }
        public Builder clearConfirmation(ConfirmField f) { confirmations.remove(f); return this; }
        public Builder account(AccountResolution v) { account = v; return this; }
        public Builder businessDate(LocalDate v) { businessDate = v; return this; }
        public Builder props(ValidationProperties v) { props = v; return this; }
        public Builder banking(BankingAccess v) { banking = v; return this; }
        public Builder duplicates(DuplicateLookup v) { duplicates = v; return this; }
        public ValidationContext build() { return new ValidationContext(this); }
    }
}
