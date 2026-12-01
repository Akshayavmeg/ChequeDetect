package com.massmutual.cheque.validation;

import com.massmutual.cheque.validation.ValidationContext.Confirmed;
import com.massmutual.cheque.validation.banking.AccountRecord;
import com.massmutual.cheque.validation.banking.BankingAccess;
import com.massmutual.cheque.validation.banking.BankingDataProvider;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import com.massmutual.cheque.validation.banking.ChequeBook;
import com.massmutual.cheque.validation.banking.IfscRecord;
import com.massmutual.cheque.validation.rule.AccountStatusRule;
import com.massmutual.cheque.validation.rule.ChequeDateRule;
import com.massmutual.cheque.validation.rule.ChequeSeriesRule;
import com.massmutual.cheque.validation.rule.DuplicateRule;
import com.massmutual.cheque.validation.rule.IfscBankRule;
import com.massmutual.cheque.validation.rule.PayeeMatchRule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Test fixtures: invented, fictional values only (no cheque data, no images). */
final class Fx {
    private Fx() {}

    static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
    static final String ACC_OK = "999900000001", ACC_CLOSED = "999900000005", ACC_FROZEN = "999900000006", ACC_BRANCH2 = "999900000007";

    static ValidationProperties props(RuleId... confirmed) {
        Map<String, Boolean> m = new HashMap<>();
        for (RuleId r : List.of(RuleId.CHEQUE_DATE, RuleId.CHEQUE_SERIES, RuleId.ACCOUNT_STATUS, RuleId.DUPLICATE)) m.put(r.name(), false);
        for (RuleId r : confirmed) m.put(r.name(), true);
        return new ValidationProperties("Asia/Kolkata", new ValidationProperties.DatePolicy("IN-DEFAULT-3M", "IN", 3, false, 0), m, 0.90, 0.92, 0.75);
    }

    // ---- OCR view -----------------------------------------------------------------------------------
    static final class Ocr {
        final Map<String, OcrView.Field> f = new HashMap<>();
        final Set<String> reasons = new HashSet<>();

        Ocr put(String key, String value, Double conf, String verification) {
            f.put(key, value == null ? new OcrView.Field(null, null, "NOT_FOUND", verification) : new OcrView.Field(value, conf, "DETECTED", verification));
            return this;
        }
        Ocr number(String v, Double c) { return put("chequeNumber", v, c, "EVALUATED_RULE"); }
        Ocr bank(String v) { f.put("bankName", v == null ? new OcrView.Field(null, null, "UNSUPPORTED", "PROXY_CONSISTENCY") : new OcrView.Field(v, null, "DETECTED", "PROXY_CONSISTENCY")); return this; }
        Ocr ifsc(String v, Double c) { return put("ifsc", v, c, "EVALUATED_RULE"); }
        Ocr account(String v, Double c) { return put("accountNumber", v, c, "UNVERIFIED_HEURISTIC"); }
        Ocr payee(String v, Double c) { return put("payeeName", v, c, "UNVERIFIED_HEURISTIC"); }
        Ocr date(String v, Double c) { return put("chequeDate", v, c, "UNVERIFIED_HEURISTIC"); }
        OcrView view() { return OcrView.of(f, reasons, java.time.OffsetDateTime.parse("2026-11-28T09:00:00Z")); }
    }

    static Ocr goodOcr() {
        return new Ocr().number("100001", 0.97).bank("AXIS BANK").ifsc("UTIB0MOCK01", 0.98).account(ACC_OK, 0.80).payee("Test Payee Alpha", 0.80).date("2026-11-20", 0.80);
    }

    // ---- in-memory banking provider ----------------------------------------------------------------------
    static final class Provider implements BankingDataProvider {
        String source = "MOCK";
        boolean down = false;
        final List<AccountRecord> accounts = new ArrayList<>();
        final Map<String, List<String>> payees = new HashMap<>();
        final Map<String, List<ChequeBook>> books = new HashMap<>();
        final Map<String, IfscRecord> banks = new HashMap<>();

        Provider() {
            acct("ACC1", ACC_OK, "UTIB0MOCK01", "ACTIVE");
            acct("ACC3", "999900000003", "ICIC0MOCK01", "ACTIVE");
            acct("ACC5", ACC_CLOSED, "UTIB0MOCK01", "CLOSED");
            acct("ACC6", ACC_FROZEN, "UTIB0MOCK01", "FROZEN");
            acct("ACC7", ACC_BRANCH2, "UTIB0MOCK02", "ACTIVE");
            payees.put("ACC1", List.of("TEST PAYEE ALPHA", "TEST PAYEE BETA"));
            books.put("ACC1", List.of(new ChequeBook("ACC1", "100001", "100050", "ISSUED"), new ChequeBook("ACC1", "100051", "100060", "CANCELLED")));
            books.put("ACC5", List.of(new ChequeBook("ACC5", "500001", "500050", "ISSUED")));
            books.put("ACC7", List.of(new ChequeBook("ACC7", "700001", "700050", "ISSUED")));
            for (String[] b : new String[][] {{"UTIB", "AXIS BANK"}, {"CNRB", "CANARA BANK"}, {"ICIC", "ICICI BANK"}, {"SYNB", "SYNDICATE BANK"}}) {
                banks.put(b[0], new IfscRecord(b[0] + "0MOCK01", b[0], b[1], "MOCK BRANCH 01"));
            }
        }

        Provider acct(String ref, String number, String ifsc, String status) {
            accounts.add(new AccountRecord(ref, number, ifsc, "MOCK HOLDER", status, LocalDate.of(2020, 1, 1), null));
            return this;
        }

        private void check() { if (down) throw new BankingDataUnavailableException("down"); }

        @Override public String sourceId() { return source; }
        @Override public List<AccountRecord> findAccountsByNumber(String n) { check(); return accounts.stream().filter(a -> a.accountNumber().equals(n)).toList(); }
        @Override public List<String> permittedPayees(String ref) { check(); return payees.getOrDefault(ref, List.of()); }
        @Override public List<ChequeBook> chequeBooks(String ref) { check(); return books.getOrDefault(ref, List.of()); }
        @Override public Optional<IfscRecord> ifscRecord(String ifsc) { check(); return ifsc == null || ifsc.length() < 4 ? Optional.empty() : Optional.ofNullable(banks.get(ifsc.substring(0, 4))); }
    }

    // ---- in-memory duplicate lookup ----------------------------------------------------------------------------
    static final class Dups implements DuplicateLookup {
        final List<UUID> sameSha = new ArrayList<>();
        final List<RunMatch> refMatches = new ArrayList<>();

        @Override public List<UUID> chequesWithSameSha(String sha, UUID exclude, int limit) { return sameSha; }
        @Override public List<RunMatch> runsWithReference(UUID exclude, String bank, String acct, String num, int limit) { return refMatches; }
    }

    // ---- scenario builder ---------------------------------------------------------------------------------------
    static final class Case {
        Ocr ocr = goodOcr();
        final Map<ConfirmField, Confirmed> confirmations = new HashMap<>();
        Provider provider = new Provider();
        Dups dups = new Dups();
        ValidationProperties props = props();
        LocalDate today = TODAY;

        Case confirmAll() {
            confirm(ConfirmField.ACCOUNT_NUMBER, ACC_OK);
            confirm(ConfirmField.PAYEE_NAME, "Test Payee Alpha");
            confirm(ConfirmField.CHEQUE_DATE, "2026-11-20");
            return this;
        }
        Case confirm(ConfirmField f, String value) {
            confirmations.put(f, new Confirmed(ConfirmationStatus.CONFIRMED_AS_READ, value, 1));
            return this;
        }
        Case correct(ConfirmField f, String value) {
            confirmations.put(f, new Confirmed(ConfirmationStatus.CORRECTED, value, 1));
            return this;
        }
        Case unreadable(ConfirmField f) {
            confirmations.put(f, new Confirmed(ConfirmationStatus.MARKED_UNREADABLE, null, 1));
            return this;
        }
        Case unconfirm(ConfirmField f) { confirmations.remove(f); return this; }
        Case ocr(Ocr o) { this.ocr = o; return this; }

        ValidationContext ctx() {
            ValidationContext.Builder b = ValidationContext.builder().ocr(ocr.view()).businessDate(today).props(props)
                    .banking(new BankingAccess(provider)).duplicates(dups).fileSha256("a".repeat(64));
            confirmations.forEach(b::confirm);
            ValidationContext partial = b.build();
            return partial.toBuilder().account(AccountResolver.resolve(partial, new BankingAccess(provider))).build();
        }
    }

    static List<ValidationRule> realRules() {
        return List.of(new ChequeSeriesRule(), new AccountStatusRule(), new ChequeDateRule(), new PayeeMatchRule(), new DuplicateRule(), new IfscBankRule());
    }

    static ValidationEngine engine() { return new ValidationEngine(realRules(), new EvidenceGuard()); }

    static Map<RuleId, RuleResult> run(Case c) {
        Map<RuleId, RuleResult> m = new java.util.EnumMap<>(RuleId.class);
        engine().evaluate(c.ctx()).forEach(r -> m.put(r.rule(), r));
        return m;
    }
}
