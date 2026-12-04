package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import com.massmutual.cheque.validation.banking.AccountRecord;
import com.massmutual.cheque.validation.banking.BankingAccess;
import com.massmutual.cheque.validation.banking.BankingDataProvider;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import com.massmutual.cheque.validation.banking.ChequeBook;
import com.massmutual.cheque.validation.banking.IfscRecord;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The eight-field cheque validation engine (M5). It compares what was extracted from THIS cheque (operator-confirmed value first, else the OCR reading, always
 * labelled) with the reference data that legitimately exists, and says for every check what was compared, against what, with what result and why.
 *
 * <p>Rules it never breaks: no MATCH without a reference or an internal consistency check; a missing reference is NOT_AVAILABLE, never MISMATCH; a low-confidence
 * OCR reading is never evidence (the row becomes INCONCLUSIVE and the would-be result is stated); another cheque's payee or amount is never an expectation; the
 * payee is never compared with the account holder; the 112-cheque workbook is a visual transcription and only ever used for duplicate / historical comparison,
 * labelled with its provenance. It is read-only and deterministic: the same inputs give the same rows (only the timestamp differs).
 */
@Service
public class FieldComparisonService {

    public enum Result { MATCH, MISMATCH, PARTIAL_MATCH, INCONCLUSIVE, NOT_AVAILABLE, NOT_APPLICABLE, NOT_ASSESSED }

    public enum Group { ACCOUNT, CHEQUE_INFO, TRANSACTION, HISTORICAL }

    /**
     * @param extractedBasis where the extracted value comes from (operator-confirmed / operator-corrected / operator-entered / OCR reading (unconfirmed) / ...)
     * @param normalized the comparison value after harmless normalisation (case, spaces, punctuation, grouping)
     * @param matchType how a historical record was matched (EXACT, SAME_CHEQUE_REFERENCE, DUPLICATE_CANDIDATE, ...), null for non-historical rows
     * @param referenceProvenance BANKING source id (MOCK = fictional development data), VISUAL_TRANSCRIPTION, CONFIGURED_POLICY, FORMAT_RULES, THIS_CHEQUE or NONE
     */
    public record Row(String code, Group group, String priority, String field, String extracted, String extractedBasis, String reference, String normalized,
            String referenceSource, String referenceProvenance, Result result, String explanation, String matchType) {}

    public record Comparison(UUID chequeId, String bankingSource, OffsetDateTime validatedAt, List<Row> rows) {}

    private static final Pattern IFSC_FORMAT = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    private static final Pattern CHEQUE_NO = Pattern.compile("\\d{6}");
    private static final Pattern PLAIN_AMOUNT = Pattern.compile("\\d+(\\.\\d{1,2})?");
    private static final Pattern WESTERN_GROUPS = Pattern.compile("\\d{1,3}(,\\d{3})+(\\.\\d{1,2})?");
    private static final Pattern INDIAN_GROUPS = Pattern.compile("\\d{1,2}(,\\d{2})*,\\d{3}(\\.\\d{1,2})?");

    private final OcrSource ocrSource;
    private final ChequeFieldConfirmationRepository confirmations;
    private final ObjectProvider<BankingDataProvider> banking;
    private final ValidationProperties props;
    private final DuplicateLookup duplicates;
    private final ReferenceChequeRecordRepository references;
    private final UploadedAccountLookup uploaded;
    private final HistoricalComparison historical;
    private final Clock clock;

    public FieldComparisonService(OcrSource ocrSource, ChequeFieldConfirmationRepository confirmations, ObjectProvider<BankingDataProvider> banking,
            ValidationProperties props, DuplicateLookup duplicates, ReferenceChequeRecordRepository references, HistoricalComparison historical, UploadedAccountLookup uploaded, Clock clock) {
        this.ocrSource = ocrSource;
        this.confirmations = confirmations;
        this.banking = banking;
        this.props = props;
        this.duplicates = duplicates;
        this.references = references;
        this.historical = historical;
        this.uploaded = uploaded;
        this.clock = clock;
    }

    /** The value to compare. {@code uncertain}: an unconfirmed OCR reading below the configured confidence (never used as evidence). */
    record Val(String value, String basis, boolean unreadable, boolean uncertain) {
        static final Val NONE = new Val(null, "not read", false, false);
    }

    @Transactional(readOnly = true)
    public Comparison compare(UUID chequeId) {
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        Map<ConfirmField, ChequeFieldConfirmation> conf = new EnumMap<>(ConfirmField.class);
        for (ChequeFieldConfirmation c : confirmations.findByChequeIdAndCurrentTrue(chequeId)) conf.put(ConfirmField.valueOf(c.getField()), c);
        BankingDataProvider p = banking.getIfAvailable();
        BankingAccess bank = p == null ? BankingAccess.none() : new BankingAccess(p);
        String src = bank.sourceId();

        Val holder = val(ConfirmField.ACCOUNT_HOLDER_NAME, conf, l.view(), props.minFieldConfidence());
        Val account = val(ConfirmField.ACCOUNT_NUMBER, conf, l.view(), props.minFieldConfidence());
        Val ifsc = val(ConfirmField.IFSC, conf, l.view(), props.minFieldConfidence());
        Val bankName = val(ConfirmField.BANK_NAME, conf, l.view(), props.minFieldConfidence());
        Val number = val(ConfirmField.CHEQUE_NUMBER, conf, l.view(), props.minFieldConfidence());
        Val payee = val(ConfirmField.PAYEE_NAME, conf, l.view(), props.minFieldConfidence());
        Val amount = val(ConfirmField.AMOUNT, conf, l.view(), props.minFieldConfidence());
        Val words = val(ConfirmField.AMOUNT_WORDS, conf, l.view(), props.minFieldConfidence());
        Val date = val(ConfirmField.CHEQUE_DATE, conf, l.view(), props.minFieldConfidence());

        // the account record every bank-side comparison hangs off: an exact, unique match of the (confirmed, else OCR) account number
        AccountRecord acct = null;
        Row accountRow;
        String acctRef = "Banking reference records (" + src + ")";
        if (account.unreadable() || account.value() == null) {
            accountRow = row("ACCOUNT_NUMBER", Group.ACCOUNT, "CRITICAL", "Account number", account, null, null, acctRef, src, Result.INCONCLUSIVE,
                    account.unreadable() ? "The operator marked this field as unreadable." : "No account number was read or confirmed.");
        } else {
            String acctNorm = account.value().replaceAll("[\\s-]", "");
            try {
                List<AccountRecord> m = bank.findAccountsByNumber(acctNorm);
                if (m.size() == 1) {
                    acct = m.get(0);
                    String status = acct.status() == null ? "" : " Account status in the reference records: " + acct.status() + ".";
                    boolean active = acct.status() == null || "ACTIVE".equals(acct.status());
                    accountRow = row("ACCOUNT_NUMBER", Group.ACCOUNT, "CRITICAL", "Account number", account, mask(acct.accountNumber()), acctNorm, acctRef, src,
                            active ? Result.MATCH : Result.PARTIAL_MATCH,
                            "Exactly one account with this number exists in the reference records" + (account.basis().startsWith("OCR") ? ", but the extracted value is an unconfirmed OCR reading." : ".") + status
                                    + (active ? "" : " The account exists but is not active."));
                } else if (m.isEmpty()) {
                    boolean mock = "MOCK".equals(src);
                    accountRow = row("ACCOUNT_NUMBER", Group.ACCOUNT, "CRITICAL", "Account number", account, null, acctNorm, acctRef, src, mock ? Result.NOT_AVAILABLE : Result.MISMATCH,
                            mock ? "This number is not in the development mock banking records. Those records are fictional, so this says nothing about whether the account exists, and no authorized banking reference is available."
                                    : "No account with this number exists in the reference records.");
                } else {
                    accountRow = row("ACCOUNT_NUMBER", Group.ACCOUNT, "CRITICAL", "Account number", account, null, acctNorm, acctRef, src, Result.INCONCLUSIVE, "More than one reference account has this number.");
                }
            } catch (BankingDataUnavailableException e) {
                accountRow = row("ACCOUNT_NUMBER", Group.ACCOUNT, "CRITICAL", "Account number", account, null, acctNorm, "Banking reference records", "NONE", Result.NOT_AVAILABLE,
                        "No banking reference data is available, so the account cannot be compared.");
            }
        }

        // all eight metrics are also compared with the historical dataset by ONE shared service; those rows are kept apart from banking / policy / format checks
        java.util.Map<String, HistoricalComparison.Outcome> hist = new java.util.HashMap<>();
        for (HistoricalComparison.Outcome o : historical.compare(current(holder, account, number, ifsc, bankName, payee, amount, words, date))) hist.put(o.code(), o);
        Val bankPair = new Val(bankName.value() == null ? null : bankName.value() + (ifsc.value() == null ? "" : " · " + ifsc.value()), bankName.basis(), false, bankName.uncertain() || ifsc.uncertain());

        List<Row> rows = new ArrayList<>();
        rows.add(holderRow(holder, acct, src));
        rows.add(hrow(hist.get("ACCOUNT_HOLDER_HISTORICAL"), Group.ACCOUNT, "CRITICAL", holder));
        rows.add(hrow(hist.get("ACCOUNT_NUMBER_HISTORICAL"), Group.ACCOUNT, "CRITICAL", account));
        rows.add(hrow(hist.get("ACCOUNT_STATUS_DATASET"), Group.ACCOUNT, "CRITICAL", account));
        rows.add(hrow(hist.get("DATE_WINDOW_DATASET"), Group.CHEQUE_INFO, "HIGH", new Val(date.value(), date.basis(), date.unreadable(), false))); // the requested rule is exact: applied to the reading as given (basis still shown)
        rows.add(duplicateAccountRow(account, chequeId, l.cheque().getUploadedAt()));
        HistoricalComparison.Outcome pd = hist.get("PAYEE_DATASET");
        if (payee.uncertain() && payee.value() != null && (pd.result() == Result.MATCH || pd.result() == Result.MISMATCH)) { // shown, never presented as confirmed
            pd = new HistoricalComparison.Outcome(pd.code(), pd.label(), pd.result(), pd.reference(), pd.source(), pd.provenance(), pd.matchType(), pd.normalized(),
                    "The extracted payee is a low-confidence OCR reading (unconfirmed): this comparison is shown as given, but a person should confirm the payee. " + pd.explanation());
        }
        rows.add(hrow(pd, Group.TRANSACTION, "HIGH", new Val(payee.value(), payee.basis(), payee.unreadable(), false)));
        rows.add(accountRow);
        rows.add(chequeNumber(number, acct, bank, src));
        rows.add(hrow(hist.get("CHEQUE_NUMBER_HISTORICAL"), Group.CHEQUE_INFO, "HIGH", number));
        rows.add(hrow(hist.get("CHEQUE_SERIES_DATASET"), Group.CHEQUE_INFO, "HIGH", number));
        rows.add(dateRow(date));
        rows.add(hrow(hist.get("CHEQUE_DATE_HISTORICAL"), Group.CHEQUE_INFO, "HIGH", date));
        rows.add(bankRow(bankName, ifsc, acct, bank, src));
        rows.add(ifscRow(ifsc, acct, bank, src));
        rows.add(hrow(hist.get("BANK_IFSC_HISTORICAL"), Group.CHEQUE_INFO, "CRITICAL", bankPair));
        rows.add(payeeRow(payee, conf.get(ConfirmField.EXPECTED_PAYEE), acct, bank, src));
        HistoricalComparison.Outcome ph = hist.get("PAYEE_HISTORICAL");
        if (acct != null && acct.holderName() != null && !acct.holderName().isBlank() && ph.result() != Result.NOT_APPLICABLE && ph.result() != Result.NOT_ASSESSED) {
            // the payee and the account holder are separate people: say that a holder record exists, never compare them
            ph = new HistoricalComparison.Outcome(ph.code(), ph.label(), ph.result(), ph.reference(), ph.source(), ph.provenance(), ph.matchType(), ph.normalized(),
                    ph.explanation() + " A bank account-holder record exists for this account; the payee is kept separate and is not compared with it.");
        }
        rows.add(hrow(ph, Group.TRANSACTION, "HIGH", payee));
        rows.add(figuresRow(amount));
        rows.add(hrow(hist.get("AMOUNT_FIGURES_HISTORICAL"), Group.TRANSACTION, "CRITICAL", amount));
        rows.add(wordsRow(words));
        rows.add(hrow(hist.get("AMOUNT_WORDS_HISTORICAL"), Group.TRANSACTION, "CRITICAL", words));
        rows.add(figuresVsWordsRow(amount, words));
        rows.add(repeatedRow(l.cheque().getFileSha256(), chequeId));
        rows.add(duplicateRow(number, account, acct, ifsc, chequeId));
        rows.add(historicalRow(number, account, bankName, ifsc, date, payee, amount, words));
        return new Comparison(chequeId, src, OffsetDateTime.now(clock), rows);
    }

    // ---- A. account verification --------------------------------------------------------------------------------------------
    private Row holderRow(Val h, AccountRecord acct, String src) {
        String label = "Account holder name";
        String source = "Account-holder record of the matched bank account (" + src + ")";
        if (h.unreadable() || h.value() == null) return row("ACCOUNT_HOLDER_NAME", Group.ACCOUNT, "CRITICAL", label, h, null, null, source, "NONE", Result.NOT_AVAILABLE,
                "No account holder name has been entered. The OCR service does not extract it, and the payee is never used in its place.");
        if (acct == null) return row("ACCOUNT_HOLDER_NAME", Group.ACCOUNT, "CRITICAL", label, h, null, null, "Account-holder record", "NONE", Result.NOT_AVAILABLE,
                "The account was not matched to a bank reference record, so there is no verified account-holder name to compare with.");
        if (acct.holderName() == null || acct.holderName().isBlank()) return row("ACCOUNT_HOLDER_NAME", Group.ACCOUNT, "CRITICAL", label, h, null, null, source, src, Result.NOT_AVAILABLE,
                "The matched account record has no account-holder name.");
        double s = NameMatcher.similarity(h.value(), acct.holderName());
        Result r = s >= 1.0 ? Result.MATCH : s >= props.payeePartialThreshold() ? Result.PARTIAL_MATCH : Result.MISMATCH;
        String why = switch (r) {
            case MATCH -> "Identical after normalising case, spaces and punctuation.";
            case PARTIAL_MATCH -> "Similar but not identical (possible spelling variation, initials or word order); it is not treated as a confirmed match.";
            default -> "The names differ.";
        };
        return row("ACCOUNT_HOLDER_NAME", Group.ACCOUNT, "CRITICAL", label, h, acct.holderName(), nameNorm(h.value(), acct.holderName()), source, src, r,
                why + " The name on the cheque is compared only with the bank's account-holder record; a name printed near the signature is not proof of ownership.");
    }


    // ---- B. cheque information ----------------------------------------------------------------------------------------------
    private Row chequeNumber(Val n, AccountRecord acct, BankingAccess bank, String src) {
        String ref = "Issued cheque series of the matched account (" + src + ")";
        if (n.unreadable() || n.value() == null) return row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, null, null, ref, "NONE", Result.INCONCLUSIVE,
                n.unreadable() ? "Marked unreadable by the operator." : "No cheque number was read or confirmed.");
        if (!CHEQUE_NO.matcher(n.value()).matches()) return row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, null, n.value(), "Cheque number format", "FORMAT_RULES", Result.MISMATCH,
                "A cheque number is exactly 6 digits (leading zeros kept).");
        if (acct == null) return row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, null, n.value(), "Issued cheque series", "NONE", Result.NOT_AVAILABLE,
                "The format is valid (6 digits), but the account was not matched to a reference record, so no issued series is available.");
        try {
            List<ChequeBook> books = bank.chequeBooks(acct.accountRef());
            Optional<ChequeBook> hit = books.stream().filter(b -> b.contains(n.value())).findFirst();
            if (hit.isEmpty()) return row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, books.isEmpty() ? null : range(books.get(0)), n.value(), ref, src,
                    books.isEmpty() ? Result.NOT_AVAILABLE : Result.MISMATCH,
                    books.isEmpty() ? "The format is valid, but no cheque series is recorded for this account." : "This number is outside every series issued to the account.");
            ChequeBook b = hit.get();
            return "ISSUED".equals(b.status()) ? row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, range(b), n.value(), ref, src, Result.MATCH, "The number lies inside an issued series of the account.")
                    : row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, range(b), n.value(), ref, src, Result.MISMATCH, "The number lies inside a series that is " + b.status().toLowerCase(Locale.ROOT) + ".");
        } catch (BankingDataUnavailableException e) {
            return row("CHEQUE_NUMBER", Group.CHEQUE_INFO, "HIGH", "Cheque number", n, null, n.value(), "Issued cheque series", "NONE", Result.NOT_AVAILABLE, "No banking reference data is available.");
        }
    }

    private Row dateRow(Val d) {
        String policy = props.datePolicy().validityMonths() + "-month validity, configured policy " + props.datePolicy().id();
        String ref = "Cheque date policy (" + policy + ")";
        String caveat = props.confirmed(RuleId.CHEQUE_DATE) ? "" : " This is a configured development assumption, not a verified bank policy.";
        if (d.unreadable() || d.value() == null) return row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, null, null, ref, "CONFIGURED_POLICY", Result.INCONCLUSIVE,
                d.unreadable() ? "Marked unreadable by the operator." : "No date was read or confirmed.");
        if (!d.value().matches("\\d{4}-\\d{2}-\\d{2}")) return row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, null, null, ref, "CONFIGURED_POLICY", Result.INCONCLUSIVE,
                "The date is not written yyyy-mm-dd, so its day, month and year are ambiguous. It is not guessed.");
        LocalDate issue;
        try {
            issue = LocalDate.parse(d.value());
        } catch (DateTimeParseException e) {
            return row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, null, d.value(), ref, "CONFIGURED_POLICY", Result.MISMATCH, "This is not a real calendar date (impossible day or month).");
        }
        LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(props.timeZone())));
        LocalDate until = issue.plusMonths(props.datePolicy().validityMonths());
        if (issue.isAfter(today.plusDays(props.datePolicy().toleranceDays()))) {
            return props.datePolicy().futureDatedAllowed()
                    ? row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, "valid from " + issue, issue.toString(), ref, "CONFIGURED_POLICY", Result.PARTIAL_MATCH, "The cheque is post-dated; the configured policy allows future-dated cheques." + caveat)
                    : row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, "valid from " + issue, issue.toString(), ref, "CONFIGURED_POLICY", Result.MISMATCH, "The cheque is post-dated: its date is after today." + caveat);
        }
        if (today.isAfter(until)) return row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, "valid until " + until, issue.toString(), ref, "CONFIGURED_POLICY", Result.MISMATCH,
                "The cheque is stale-dated: it is older than the configured validity period." + caveat);
        return row("CHEQUE_DATE", Group.CHEQUE_INFO, "HIGH", "Cheque date", d, "valid until " + until, issue.toString(), ref, "CONFIGURED_POLICY", Result.MATCH, "The date is a real date within the configured validity period." + caveat);
    }

    private Row ifscRow(Val i, AccountRecord acct, BankingAccess bank, String src) {
        String reg = "Account's registered IFSC (" + src + ")";
        if (i.unreadable() || i.value() == null) return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, null, null, reg, "NONE", Result.INCONCLUSIVE, i.unreadable() ? "Marked unreadable by the operator." : "No IFSC was read or confirmed.");
        String v = i.value().replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (!IFSC_FORMAT.matcher(v).matches()) return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, null, v, "IFSC format", "FORMAT_RULES", Result.MISMATCH,
                "An IFSC is 11 characters: 4 letters, the digit 0, then 6 letters or digits.");
        if (acct != null && acct.ifsc() != null) {
            String ref = "Registered IFSC of the matched account (" + src + ")";
            String note = " A valid IFSC does not prove that the account exists or who owns it.";
            if (acct.ifsc().equalsIgnoreCase(v)) return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, acct.ifsc(), v, ref, src, Result.MATCH, "Identical to the IFSC registered for the account." + note);
            if (acct.ifsc().regionMatches(true, 0, v, 0, 4)) return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, acct.ifsc(), v, ref, src, Result.PARTIAL_MATCH, "Same bank code, but a different branch from the one registered for the account.");
            return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, acct.ifsc(), v, ref, src, Result.MISMATCH, "A different bank from the one registered for the account.");
        }
        try {
            Optional<IfscRecord> r = bank.ifscRecord(v);
            if (r.isPresent()) return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, r.get().bankCode() + " (" + r.get().bankName() + ")", v, "Bank reference by IFSC prefix (" + src + ")", src, Result.PARTIAL_MATCH,
                    "The format is valid and the bank code is a known bank, but no account was matched, so the branch could not be compared.");
        } catch (BankingDataUnavailableException e) {
            // fall through
        }
        return row("IFSC", Group.CHEQUE_INFO, "CRITICAL", "IFSC code", i, null, v, "IFSC reference", "NONE", Result.NOT_AVAILABLE, "The format is valid, but no reference record exists for this IFSC or account.");
    }

    private Row bankRow(Val b, Val ifsc, AccountRecord acct, BankingAccess bank, String src) {
        String refName = "Bank of the matched IFSC (" + src + ")";
        if (b.unreadable() || b.value() == null) return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, null, null, refName, "NONE", Result.INCONCLUSIVE, b.unreadable() ? "Marked unreadable by the operator." : "No bank name was read or confirmed.");
        String code = acct != null && acct.ifsc() != null ? acct.ifsc() : ifsc.value();
        if (code == null) return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, null, norm(b.value()), "Bank reference", "NONE", Result.NOT_AVAILABLE, "No IFSC or account is available to look the bank up.");
        try {
            Optional<IfscRecord> r = bank.ifscRecord(code.replaceAll("\\s", "").toUpperCase(Locale.ROOT));
            if (r.isEmpty()) return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, null, norm(b.value()), "Bank reference", "NONE", Result.NOT_AVAILABLE, "The bank for this IFSC is not in the reference records.");
            String ref = r.get().bankName(), x = norm(b.value()), y = norm(ref);
            String why = " (reference found through the " + (acct != null ? "matched account's IFSC" : "extracted IFSC") + ").";
            String n = x + " ⇄ " + y;
            if (x.equals(y)) return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, ref, n, "Bank reference (" + src + ")", src, Result.MATCH, "Names are identical after normalisation" + why);
            if (x.contains(y) || y.contains(x)) return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, ref, n, "Bank reference (" + src + ")", src, Result.PARTIAL_MATCH, "One name contains the other" + why);
            return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, ref, n, "Bank reference (" + src + ")", src, Result.MISMATCH, "The extracted bank is not the bank of the IFSC" + why);
        } catch (BankingDataUnavailableException e) {
            return row("BANK_NAME", Group.CHEQUE_INFO, "CRITICAL", "Bank name", b, null, norm(b.value()), "Bank reference", "NONE", Result.NOT_AVAILABLE, "No banking reference data is available.");
        }
    }

    // ---- C. transaction ----------------------------------------------------------------------------------------------------
    private Row payeeRow(Val p, ChequeFieldConfirmation expected, AccountRecord acct, BankingAccess bank, String src) {
        String label = "Payee name";
        if (p.unreadable() || p.value() == null) return row("PAYEE_NAME", Group.TRANSACTION, "HIGH", label, p, null, null, "Expected / permitted payee", "NONE", Result.INCONCLUSIVE,
                p.unreadable() ? "Marked unreadable by the operator." : "No payee was read or confirmed.");
        String bare = norm(p.value());
        if (List.of("SELF", "BEARER", "CASH").contains(bare)) return row("PAYEE_NAME", Group.TRANSACTION, "HIGH", label, p, null, bare, "Payee comparison", "NONE", Result.NOT_APPLICABLE,
                "A self / bearer / cash cheque has no named payee to compare.");
        List<String> refs = new ArrayList<>();
        String source, prov;
        if (expected != null && expected.getConfirmedValue() != null) {
            refs.add(expected.getConfirmedValue());
            source = "Expected payee entered by the operator";
            prov = "OPERATOR_CONFIRMED";
        } else if (acct != null) {
            try { refs.addAll(bank.permittedPayees(acct.accountRef())); } catch (BankingDataUnavailableException e) { /* none */ }
            source = "Permitted payees of the matched account (" + src + ")";
            prov = src;
        } else {
            source = "Expected / permitted payee";
            prov = "NONE";
        }
        if (refs.isEmpty()) return row("PAYEE_NAME", Group.TRANSACTION, "HIGH", label, p, null, nameNorm(p.value(), null), source, "NONE", Result.NOT_AVAILABLE,
                "No authorized expected or permitted payee exists. Another cheque's payee, and the account holder, are not used as an expectation.");
        String best = null;
        double top = -1;
        for (String r : refs) { double s = NameMatcher.similarity(p.value(), r); if (s > top) { top = s; best = r; } }
        Result res = top >= 1.0 ? Result.MATCH : top >= props.payeePartialThreshold() ? Result.PARTIAL_MATCH : Result.MISMATCH;
        String why = switch (res) {
            case MATCH -> "The names are identical after normalising case, spaces and punctuation.";
            case PARTIAL_MATCH -> top >= props.payeeMatchThreshold() ? "A close spelling variation of the reference name; it is not treated as a confirmed match." : "The names are similar but not the same.";
            default -> "The names differ.";
        };
        return row("PAYEE_NAME", Group.TRANSACTION, "HIGH", label, p, best, nameNorm(p.value(), best), source, prov, res, why);
    }

    private Row figuresRow(Val a) {
        String ref = "Amount format rules (Indian or plain digits, at most 2 decimals)";
        if (a.unreadable() || a.value() == null) return row("AMOUNT_FIGURES", Group.TRANSACTION, "CRITICAL", "Amount in figures", a, null, null, ref, "FORMAT_RULES", Result.INCONCLUSIVE,
                a.unreadable() ? "Marked unreadable by the operator." : "No amount in figures was read or confirmed.");
        Parsed parsed = parseFigures(a.value());
        String kind = switch (parsed.kind()) { case VALID -> null; case AMBIGUOUS -> "ambiguous"; case NON_POSITIVE -> "non-positive"; default -> "malformed"; };
        if (kind == null) return row("AMOUNT_FIGURES", Group.TRANSACTION, "CRITICAL", "Amount in figures", a, "valid rupee amount", parsed.value().toPlainString(), ref, "FORMAT_RULES", Result.MATCH,
                "A well-formed amount of " + parsed.value().toPlainString() + " (original text kept unchanged). This checks the format only; no authorized reference amount exists to compare it with.");
        return row("AMOUNT_FIGURES", Group.TRANSACTION, "CRITICAL", "Amount in figures", a, null, null, ref, "FORMAT_RULES", "ambiguous".equals(kind) ? Result.INCONCLUSIVE : Result.MISMATCH,
                switch (kind) {
                    case "ambiguous" -> "The digit grouping is neither Indian (12,34,567) nor Western (1,234,567), so the amount is ambiguous and is not guessed.";
                    case "non-positive" -> "An amount must be more than zero.";
                    default -> "The amount is malformed or incomplete (only digits, grouping commas, one decimal point and an optional currency mark are allowed).";
                });
    }

    private Row wordsRow(Val w) {
        String ref = "Indian numbering conventions (lakh, crore)";
        if (w.unreadable() || w.value() == null) return row("AMOUNT_WORDS", Group.TRANSACTION, "CRITICAL", "Amount in words", w, null, null, ref, "FORMAT_RULES", Result.NOT_AVAILABLE,
                w.unreadable() ? "Marked unreadable by the operator." : "No amount in words was read or confirmed.");
        Optional<BigDecimal> parsed = AmountWords.parse(w.value());
        if (parsed.isEmpty()) return row("AMOUNT_WORDS", Group.TRANSACTION, "CRITICAL", "Amount in words", w, null, null, ref, "FORMAT_RULES", Result.INCONCLUSIVE,
                "The words could not be converted to a number: a word is missing, misspelled or not understood. The spelling is not silently corrected.");
        return row("AMOUNT_WORDS", Group.TRANSACTION, "CRITICAL", "Amount in words", w, "interpretable", parsed.get().toPlainString(), ref, "FORMAT_RULES", Result.MATCH,
                "The words were read as " + parsed.get().toPlainString() + " (original wording kept unchanged). This shows the words are interpretable; whether they agree with the figures is the next check.");
    }

    private Row figuresVsWordsRow(Val a, Val w) {
        String src = "Amount in figures on this cheque (internal consistency)";
        boolean un = a.uncertain() || w.uncertain();
        Val both = new Val(w.value(), w.basis(), false, un);
        if (a.value() == null || w.value() == null) return row("FIGURES_VS_WORDS", Group.TRANSACTION, "CRITICAL", "Figures versus words", both, a.value(), null, src, "THIS_CHEQUE", Result.NOT_ASSESSED,
                "Not assessed: both the amount in figures and the amount in words are needed.");
        Parsed f = parseFigures(a.value());
        Optional<BigDecimal> wd = AmountWords.parse(w.value());
        if (f.kind() != Kind.VALID || wd.isEmpty()) return row("FIGURES_VS_WORDS", Group.TRANSACTION, "CRITICAL", "Figures versus words", both, a.value(), null, src, "THIS_CHEQUE", Result.INCONCLUSIVE,
                f.kind() != Kind.VALID ? "The amount in figures is not a well-formed number, so it cannot be compared." : "The amount in words could not be interpreted, so it cannot be compared.");
        boolean same = wd.get().compareTo(f.value()) == 0;
        return row("FIGURES_VS_WORDS", Group.TRANSACTION, "CRITICAL", "Figures versus words", both, a.value() + " (figures read as " + f.value().toPlainString() + ")", wd.get().toPlainString() + " ⇄ " + f.value().toPlainString(), src, "THIS_CHEQUE",
                same ? Result.MATCH : Result.MISMATCH, same ? "The words and the figures state the same amount." : "The words state " + wd.get().toPlainString() + " but the figures state " + f.value().toPlainString() + ". Neither is assumed correct and nothing is reconciled.");
    }

    // ---- D. duplicate and historical -----------------------------------------------------------------------------------------
    private Row repeatedRow(String sha, UUID chequeId) {
        String src = "Other cheques uploaded to this system (identical file hash)";
        if (sha == null || sha.isBlank()) return row("REPEATED_SUBMISSION", Group.HISTORICAL, "HIGH", "Repeated submission", Val.NONE, null, null, src, "NONE", Result.NOT_AVAILABLE, "This cheque has no stored file hash, so identical re-uploads cannot be detected.");
        List<UUID> same = duplicates.chequesWithSameSha(sha, chequeId, 10);
        Val v = new Val("file hash " + sha.substring(0, 12) + "…", "stored upload record", false, false);
        return same.isEmpty()
                ? row("REPEATED_SUBMISSION", Group.HISTORICAL, "HIGH", "Repeated submission", v, "no other upload with this hash", null, src, "INTERNAL_RECORD", Result.MATCH, "No other cheque in this system has an identical image file.")
                : row("REPEATED_SUBMISSION", Group.HISTORICAL, "HIGH", "Repeated submission", v, same.size() + " other cheque(s) with this hash", null, src, "INTERNAL_RECORD", Result.MISMATCH,
                        "The identical image file was uploaded " + same.size() + " other time(s). This is a repeat submission of the same file, which is not by itself proof of fraud.");
    }

    private Row duplicateRow(Val number, Val account, AccountRecord acct, Val ifsc, UUID chequeId) {
        String src = "This system's validated cheques and the historical dataset";
        String chq = number.value() != null && CHEQUE_NO.matcher(number.value()).matches() ? number.value() : null;
        String accNorm = account.value() == null ? null : account.value().replaceAll("[\\s-]", "");
        String bankCode = acct != null ? acct.bankCode() : ifsc.value() != null && IFSC_FORMAT.matcher(ifsc.value().replaceAll("\\s", "").toUpperCase(Locale.ROOT)).matches() ? ifsc.value().substring(0, 4).toUpperCase(Locale.ROOT) : null;
        Val v = new Val(chq == null ? null : chq + (accNorm == null ? "" : " / account " + mask(accNorm)), number.basis(), false, number.uncertain() || account.uncertain());
        if (chq == null || accNorm == null || bankCode == null) return row("DUPLICATE_CHEQUE", Group.HISTORICAL, "HIGH", "Duplicate cheque", v, null, null, src, "NONE", Result.NOT_ASSESSED,
                "Not assessed: a duplicate check needs the bank, the account and a valid 6-digit cheque number.");
        int exact = 0, similar = 0;
        StringBuilder where = new StringBuilder();
        if (acct != null) {
            for (DuplicateLookup.RunMatch m : duplicates.runsWithReference(chequeId, bankCode, acct.accountRef(), chq, 10)) {
                if (m.reliable()) exact++; else similar++;
            }
            if (exact + similar > 0) where.append(" in this system's validated cheques");
        }
        for (ReferenceChequeRecord r : references.findByAccountNumberAndChequeNumber(accNorm, chq)) {
            if (r.getIfsc() == null || r.getIfsc().regionMatches(true, 0, bankCode, 0, 4)) { exact++; where.append(" in the historical dataset (").append(r.getSourceFilename()).append(", ").append(r.getProvenance()).append(")"); }
        }
        for (ReferenceChequeRecord r : references.findByAccountNumber(accNorm)) if (r.getChequeNumber() != null && oneDigitApart(r.getChequeNumber(), chq)) similar++;
        for (ReferenceChequeRecord r : references.findByChequeNumber(chq)) if (!accNorm.equals(r.getAccountNumber()) && r.getIfsc() != null && r.getIfsc().regionMatches(true, 0, bankCode, 0, 4)) similar++;
        if (exact > 0) return row("DUPLICATE_CHEQUE", Group.HISTORICAL, "HIGH", "Duplicate cheque", v, exact + " exact reference(s)", null, src, "INTERNAL_RECORD", Result.MISMATCH,
                "The same bank, account and cheque number appear" + where + ". This may be the same physical cheque or a resubmission; it is not by itself proof of fraud.");
        if (similar > 0) return row("DUPLICATE_CHEQUE", Group.HISTORICAL, "HIGH", "Duplicate cheque", v, similar + " similar reference(s)", null, src, "INTERNAL_RECORD", Result.PARTIAL_MATCH,
                "No exact duplicate, but " + similar + " similar reference(s) exist (same account with a cheque number one digit apart, or the same cheque number at the same bank for another account). Similar is not identical.");
        long historical = references.count();
        return row("DUPLICATE_CHEQUE", Group.HISTORICAL, "HIGH", "Duplicate cheque", v, "no exact or similar reference", null, src, "INTERNAL_RECORD", Result.MATCH,
                "No exact or similar reference was found among this system's validated cheques" + (historical > 0 ? " and " + historical + " historical dataset records." : "; no historical dataset has been imported."));
    }

    private Row historicalRow(Val number, Val account, Val bankName, Val ifsc, Val date, Val payee, Val amount, Val words) {
        String src = "Historical cheque dataset";
        String chq = number.value() != null && CHEQUE_NO.matcher(number.value()).matches() ? number.value() : null;
        String accNorm = account.value() == null ? null : account.value().replaceAll("[\\s-]", "");
        Val v = new Val(chq, number.basis(), false, number.uncertain() || account.uncertain());
        if (chq == null || accNorm == null) return row("HISTORICAL_REFERENCE", Group.HISTORICAL, "HIGH", "Historical reference", v, null, null, src, "NONE", Result.NOT_ASSESSED,
                "Not assessed: a valid 6-digit cheque number and an account number are needed to look for a historical record.");
        List<ReferenceChequeRecord> hits = new ArrayList<>(references.findByAccountNumberAndChequeNumber(accNorm, chq));
        hits.sort(Comparator.comparing(ReferenceChequeRecord::getSourceFilename));
        if (hits.isEmpty()) return row("HISTORICAL_REFERENCE", Group.HISTORICAL, "HIGH", "Historical reference", v, null, null, src, "NONE", Result.NOT_AVAILABLE,
                "No historical record exists for this account and cheque number.");
        ReferenceChequeRecord h = hits.get(0);
        List<String> same = new ArrayList<>(), diff = new ArrayList<>();
        cmp("bank name", bankName.value(), h.getBankName(), (a, b) -> norm(a).contains(norm(b)) || norm(b).contains(norm(a)), same, diff);
        cmp("IFSC", ifsc.value(), h.getIfsc(), String::equalsIgnoreCase, same, diff);
        cmp("cheque date", date.value(), h.getChequeDate(), String::equals, same, diff);
        cmp("payee", payee.value(), h.getPayeeName(), (a, b) -> NameMatcher.similarity(a, b) >= 1.0, same, diff);
        cmp("amount in figures", amount.value(), h.getAmountFigures(), (a, b) -> eqAmount(a, b), same, diff);
        cmp("amount in words", words.value(), h.getAmountWords(), (a, b) -> norm(a).equals(norm(b)), same, diff);
        String ref = h.getSourceFilename() + " · " + h.getDatasetSplit() + " · " + h.getProvenance();
        String note = " The historical record is a " + h.getProvenance().toLowerCase(Locale.ROOT).replace('_', ' ') + " (not bank-verified); it is a comparison point, never the expected value."
                + (hits.size() > 1 ? " " + hits.size() + " historical records share this reference; the first is shown." : "");
        int comparable = same.size() + diff.size();
        Result r = comparable == 0 ? Result.INCONCLUSIVE : diff.isEmpty() ? Result.MATCH : same.isEmpty() ? Result.MISMATCH : Result.PARTIAL_MATCH;
        String why = comparable == 0 ? "A historical record exists for this reference, but none of its values is usable (uncertain or missing in the source)."
                : "Agree: " + (same.isEmpty() ? "none" : String.join(", ", same)) + ". Differ: " + (diff.isEmpty() ? "none" : String.join(", ", diff)) + ".";
        return row("HISTORICAL_REFERENCE", Group.HISTORICAL, "HIGH", "Historical reference", v, same.size() + " of " + comparable + " comparable fields agree", null, src + " (" + ref + ")", h.getProvenance(), r, why + note);
    }

    private static void cmp(String name, String extracted, String historical, java.util.function.BiPredicate<String, String> eq, List<String> same, List<String> diff) {
        if (extracted == null || extracted.isBlank() || historical == null || historical.isBlank()) return; // uncertain/missing on either side is never compared
        (eq.test(extracted.trim(), historical.trim()) ? same : diff).add(name);
    }

    private static boolean eqAmount(String a, String b) {
        Parsed x = parseFigures(a), y = parseFigures(b);
        return x.kind() == Kind.VALID && y.kind() == Kind.VALID && x.value().compareTo(y.value()) == 0;
    }

    private static boolean oneDigitApart(String a, String b) {
        if (a.length() != b.length() || a.equals(b)) return false;
        int d = 0;
        for (int i = 0; i < a.length(); i++) if (a.charAt(i) != b.charAt(i)) d++;
        return d == 1;
    }

    // ---- amount figures -----------------------------------------------------------------------------------------------------
    enum Kind { VALID, AMBIGUOUS, NON_POSITIVE, MALFORMED }

    record Parsed(Kind kind, BigDecimal value) {}

    /** Strips only a currency mark, spaces and a trailing "/-"; then accepts plain digits or Indian / Western comma grouping. Never repairs or guesses digits. */
    static Parsed parseFigures(String raw) {
        String s = raw.trim().replaceFirst("^(?i)(₹|rs\\.?|inr)\\s*", "").replaceAll("\\s+", "").replaceFirst("/-$", "").replaceFirst("/$", "");
        if (s.isEmpty()) return new Parsed(Kind.MALFORMED, null);
        boolean ok = PLAIN_AMOUNT.matcher(s).matches() || WESTERN_GROUPS.matcher(s).matches() || INDIAN_GROUPS.matcher(s).matches();
        if (!ok) return new Parsed(s.matches("[0-9,.]+") && s.contains(",") && !s.contains(",,") && !s.startsWith(",") && !s.endsWith(",") ? Kind.AMBIGUOUS : Kind.MALFORMED, null);
        BigDecimal d = new BigDecimal(s.replace(",", ""));
        return d.signum() <= 0 ? new Parsed(Kind.NON_POSITIVE, d) : new Parsed(Kind.VALID, d);
    }


    /** Duplicate account: does a previously uploaded cheque of THIS application carry the same account number? Never the historical dataset; never proof of a duplicate cheque or fraud. */
    private Row duplicateAccountRow(Val account, UUID chequeId, OffsetDateTime uploadedAt) {
        String src = "Previously uploaded cheques in this application";
        String norm = account.value() == null ? null : account.value().replaceAll("[\\s-]", "");
        if (account.unreadable() || norm == null || norm.isEmpty()) return new Row("DUPLICATE_ACCOUNT", Group.HISTORICAL, "HIGH", "Duplicate cheque: account number", account.value(), account.basis(), null, null, src, "NONE", Result.NOT_AVAILABLE,
                "The account number is missing or unreadable.", null);
        int n = uploaded.countPrevious(norm, chequeId, uploadedAt);
        String note = " One account can legitimately issue many cheques, so this is not proof of a duplicate cheque or fraud, and nothing is approved or rejected because of it.";
        return n == 0 ? new Row("DUPLICATE_ACCOUNT", Group.HISTORICAL, "HIGH", "Duplicate cheque: account number", account.value(), account.basis(), "no previous cheque with this account number", norm, src, "INTERNAL_RECORD", Result.MATCH,
                        "VALID: no previously uploaded cheque has this account number." + note, "NO_MATCH")
                : new Row("DUPLICATE_ACCOUNT", Group.HISTORICAL, "HIGH", "Duplicate cheque: account number", account.value(), account.basis(), n + " previous cheque" + (n == 1 ? "" : "s") + " with this account number", norm, src, "INTERNAL_RECORD", Result.MISMATCH,
                        "DUPLICATE: " + n + " previously uploaded cheque" + (n == 1 ? " has" : "s have") + " the same account number." + note, "EXACT");
    }

    /** The current cheque's usable values for the historical search (null when absent, unreadable or not in a comparable form). */
    private HistoricalComparison.Cur current(Val holder, Val account, Val number, Val ifsc, Val bankName, Val payee, Val amount, Val words, Val date) {
        String acc = account.value() == null ? null : account.value().replaceAll("[\\s-]", "");
        String chq = number.value() != null && CHEQUE_NO.matcher(number.value()).matches() ? number.value() : null;
        String ifscNorm = ifsc.value() == null ? null : ifsc.value().replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (ifscNorm != null && !IFSC_FORMAT.matcher(ifscNorm).matches()) ifscNorm = null;
        String seriesNo = number.value() == null ? null : number.value().replaceAll("[\s-]", "");
        if (seriesNo != null && seriesNo.isEmpty()) seriesNo = null;
        String iso = null;
        if (date.value() != null && date.value().matches("\\d{4}-\\d{2}-\\d{2}")) {
            try { iso = LocalDate.parse(date.value()).toString(); } catch (DateTimeParseException e) { iso = null; }
        }
        return new HistoricalComparison.Cur(acc, chq, ifscNorm, bankName.value(), payee.value(), holder.value(), amount.value(), words.value(), iso, seriesNo);
    }

    /** A historical-dataset row: same shape as every other row, so it is stored, hashed and shown the same way. An uncertain OCR reading is still never evidence. */
    private static Row hrow(HistoricalComparison.Outcome o, Group g, String priority, Val v) {
        Row r = row(o.code(), g, priority, o.label(), v, o.reference(), o.normalized(), o.source(), o.provenance(), o.result(), o.explanation());
        return new Row(r.code(), r.group(), r.priority(), r.field(), r.extracted(), r.extractedBasis(), r.reference(), r.normalized(), r.referenceSource(), r.referenceProvenance(), r.result(), r.explanation(), o.matchType());
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------
    private static Val val(ConfirmField f, Map<ConfirmField, ChequeFieldConfirmation> conf, OcrView view, double minConfidence) {
        ChequeFieldConfirmation c = conf.get(f);
        if (c != null) {
            ConfirmationStatus s = ConfirmationStatus.valueOf(c.getConfirmationStatus());
            if (s.hasValue()) return new Val(c.getConfirmedValue(), f == ConfirmField.ACCOUNT_HOLDER_NAME || f == ConfirmField.EXPECTED_PAYEE ? "operator-entered"
                    : s == ConfirmationStatus.CORRECTED ? "operator-corrected" : "operator-confirmed", false, false);
            return new Val(null, "marked unreadable", true, false);
        }
        String key = f.ocrKey().orElse(null);
        OcrView.Field o = key == null ? OcrView.MISSING : view.field(key);
        if (!o.detected()) return Val.NONE;
        boolean low = o.confidence() == null || o.confidence() < minConfidence;
        return new Val(o.value(), low ? "OCR reading (unconfirmed, low confidence)" : "OCR reading (unconfirmed)", false, low);
    }

    /** The one place a row is built: an uncertain OCR reading can never produce MATCH / PARTIAL_MATCH / MISMATCH. */
    private static Row row(String code, Group g, String priority, String field, Val v, String reference, String normalized, String source, String provenance, Result r, String why) {
        Result out = r;
        String text = why;
        if (v.uncertain() && (r == Result.MATCH || r == Result.MISMATCH || r == Result.PARTIAL_MATCH)) {
            out = Result.INCONCLUSIVE;
            text = "The extracted value is a low-confidence OCR reading, so it is not used as evidence. Without that caveat the result would be " + r + ". " + why;
        }
        return new Row(code, g, priority, field, v.value(), v.basis(), reference, normalized, source, provenance, out, text, null);
    }

    private static String nameNorm(String a, String b) {
        String x = String.join(" ", NameMatcher.tokens(a));
        return b == null ? x : x + " ⇄ " + String.join(" ", NameMatcher.tokens(b));
    }

    private static String norm(String s) { return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""); }

    private static String mask(String n) { return n == null || n.length() < 4 ? "****" : "*".repeat(n.length() - 4) + n.substring(n.length() - 4); }

    private static String range(ChequeBook b) { return b.seriesStart() + "–" + b.seriesEnd() + " (" + b.status().toLowerCase(Locale.ROOT) + ")"; }
}
