package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.validation.banking.AccountRecord;
import com.massmutual.cheque.validation.banking.BankingAccess;
import com.massmutual.cheque.validation.banking.BankingDataProvider;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import com.massmutual.cheque.validation.banking.ChequeBook;
import com.massmutual.cheque.validation.banking.IfscRecord;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only cross-check of what was extracted from THIS cheque against reference data that legitimately exists: the banking reference records (account,
 * IFSC/bank, issued cheque series, permitted payees), the operator's expected payee, the configured date policy, and the cheque's own amount in figures.
 * It never writes, never changes an M5 rule or its result, never treats OCR as verified (the basis of every extracted value is stated), and never uses another
 * cheque's amount or payee as an expectation. Where no valid reference exists the answer is NOT_AVAILABLE, never a guess.
 */
@Service
public class FieldComparisonService {

    public enum Result { MATCH, MISMATCH, PARTIAL_MATCH, NOT_AVAILABLE, INCONCLUSIVE }

    public record Row(String field, String extracted, String extractedBasis, String reference, String referenceSource, Result result, String explanation) {}

    public record Comparison(UUID chequeId, String bankingSource, List<Row> rows) {}

    private final OcrSource ocrSource;
    private final ChequeFieldConfirmationRepository confirmations;
    private final ObjectProvider<BankingDataProvider> banking;
    private final ValidationProperties props;
    private final Clock clock;

    public FieldComparisonService(OcrSource ocrSource, ChequeFieldConfirmationRepository confirmations, ObjectProvider<BankingDataProvider> banking,
            ValidationProperties props, Clock clock) {
        this.ocrSource = ocrSource;
        this.confirmations = confirmations;
        this.banking = banking;
        this.props = props;
        this.clock = clock;
    }

    /** The value to compare: the operator's confirmed/corrected value when there is one, else the OCR reading (labelled unconfirmed). */
    record Val(String value, String basis, boolean unreadable) {
        static final Val NONE = new Val(null, "not read", false);
    }

    @Transactional(readOnly = true)
    public Comparison compare(UUID chequeId) {
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        Map<ConfirmField, ChequeFieldConfirmation> conf = new EnumMap<>(ConfirmField.class);
        for (ChequeFieldConfirmation c : confirmations.findByChequeIdAndCurrentTrue(chequeId)) conf.put(ConfirmField.valueOf(c.getField()), c);
        BankingDataProvider p = banking.getIfAvailable();
        BankingAccess bank = p == null ? BankingAccess.none() : new BankingAccess(p);
        String src = bank.sourceId();

        Val account = val(ConfirmField.ACCOUNT_NUMBER, conf, l.view());
        Val ifsc = val(ConfirmField.IFSC, conf, l.view());
        Val bankName = val(ConfirmField.BANK_NAME, conf, l.view());
        Val number = val(ConfirmField.CHEQUE_NUMBER, conf, l.view());
        Val payee = val(ConfirmField.PAYEE_NAME, conf, l.view());
        Val amount = val(ConfirmField.AMOUNT, conf, l.view());
        Val words = val(ConfirmField.AMOUNT_WORDS, conf, l.view());
        Val date = val(ConfirmField.CHEQUE_DATE, conf, l.view());

        // the account record every bank-side comparison hangs off: an exact, unique match of the (confirmed, else OCR) account number
        AccountRecord acct = null;
        Row accountRow;
        if (account.unreadable() || account.value() == null) {
            accountRow = row("Account number", account, null, "Banking reference records (" + src + ")", Result.INCONCLUSIVE, account.unreadable() ? "The operator marked this field as unreadable." : "No account number was read or confirmed.");
        } else {
            try {
                List<AccountRecord> m = bank.findAccountsByNumber(account.value());
                if (m.size() == 1) {
                    acct = m.get(0);
                    accountRow = row("Account number", account, mask(acct.accountNumber()), "Banking reference records (" + src + ")", Result.MATCH,
                            "Exactly one account with this number exists in the reference records" + (account.basis().startsWith("OCR") ? ", but the extracted value is an unconfirmed OCR reading." : "."));
                } else if (m.isEmpty()) {
                    accountRow = row("Account number", account, null, "Banking reference records (" + src + ")", Result.MISMATCH, "No account with this number exists in the reference records.");
                } else {
                    accountRow = row("Account number", account, null, "Banking reference records (" + src + ")", Result.INCONCLUSIVE, "More than one reference account has this number.");
                }
            } catch (BankingDataUnavailableException e) {
                accountRow = row("Account number", account, null, "Banking reference records", Result.NOT_AVAILABLE, "No banking reference data is available, so the account cannot be compared.");
            }
        }

        List<Row> rows = new ArrayList<>();
        rows.add(accountRow);
        rows.add(chequeNumber(number, acct, bank, src));
        rows.add(ifscRow(ifsc, acct, bank, src));
        rows.add(bankRow(bankName, ifsc, acct, bank, src));
        rows.add(payeeRow(payee, conf.get(ConfirmField.EXPECTED_PAYEE), acct, bank, src));
        rows.add(row("Amount (figures)", amount, null, "none", Result.NOT_AVAILABLE,
                "No authorized reference amount exists. A previous cheque's amount is not an expected value, so nothing is compared."));
        rows.add(wordsRow(words, amount));
        rows.add(dateRow(date));
        return new Comparison(chequeId, src, rows);
    }

    // ---- fields -------------------------------------------------------------------------------------------------------------
    private Row chequeNumber(Val n, AccountRecord acct, BankingAccess bank, String src) {
        String ref = "Issued cheque series of the matched account (" + src + ")";
        if (n.unreadable() || n.value() == null) return row("Cheque number", n, null, ref, Result.INCONCLUSIVE, n.unreadable() ? "Marked unreadable by the operator." : "No cheque number was read or confirmed.");
        if (acct == null) return row("Cheque number", n, null, "Issued cheque series", Result.NOT_AVAILABLE, "The account was not matched to a reference record, so no issued series is available.");
        if (!n.value().matches("\\d{6}")) return row("Cheque number", n, null, ref, Result.MISMATCH, "A cheque number is exactly 6 digits.");
        try {
            List<ChequeBook> books = bank.chequeBooks(acct.accountRef());
            Optional<ChequeBook> hit = books.stream().filter(b -> b.contains(n.value())).findFirst();
            if (hit.isEmpty()) return row("Cheque number", n, books.isEmpty() ? null : range(books.get(0)), ref, books.isEmpty() ? Result.NOT_AVAILABLE : Result.MISMATCH,
                    books.isEmpty() ? "No cheque series is recorded for this account." : "This number is outside every series issued to the account.");
            ChequeBook b = hit.get();
            return "ISSUED".equals(b.status()) ? row("Cheque number", n, range(b), ref, Result.MATCH, "The number lies inside an issued series of the account.")
                    : row("Cheque number", n, range(b), ref, Result.MISMATCH, "The number lies inside a series that is " + b.status().toLowerCase(Locale.ROOT) + ".");
        } catch (BankingDataUnavailableException e) {
            return row("Cheque number", n, null, "Issued cheque series", Result.NOT_AVAILABLE, "No banking reference data is available.");
        }
    }

    private Row ifscRow(Val i, AccountRecord acct, BankingAccess bank, String src) {
        if (i.unreadable() || i.value() == null) return row("IFSC code", i, null, "Account's registered IFSC (" + src + ")", Result.INCONCLUSIVE, i.unreadable() ? "Marked unreadable by the operator." : "No IFSC was read or confirmed.");
        String v = i.value().toUpperCase(Locale.ROOT);
        if (acct != null && acct.ifsc() != null) {
            String ref = "Registered IFSC of the matched account (" + src + ")";
            if (acct.ifsc().equalsIgnoreCase(v)) return row("IFSC code", i, acct.ifsc(), ref, Result.MATCH, "Identical to the IFSC registered for the account.");
            if (v.length() >= 4 && acct.ifsc().regionMatches(true, 0, v, 0, 4)) return row("IFSC code", i, acct.ifsc(), ref, Result.PARTIAL_MATCH, "Same bank code, but a different branch from the one registered for the account.");
            return row("IFSC code", i, acct.ifsc(), ref, Result.MISMATCH, "A different bank from the one registered for the account.");
        }
        try {
            Optional<IfscRecord> r = bank.ifscRecord(v);
            if (r.isPresent()) return row("IFSC code", i, r.get().bankCode() + " (" + r.get().bankName() + ")", "Bank reference by IFSC prefix (" + src + ")", Result.PARTIAL_MATCH,
                    "The bank code is a known bank, but no account was matched, so the branch could not be compared.");
        } catch (BankingDataUnavailableException e) {
            // fall through
        }
        return row("IFSC code", i, null, "IFSC reference", Result.NOT_AVAILABLE, "No reference record exists for this IFSC or account.");
    }

    private Row bankRow(Val b, Val ifsc, AccountRecord acct, BankingAccess bank, String src) {
        if (b.unreadable() || b.value() == null) return row("Bank name", b, null, "Bank of the matched IFSC (" + src + ")", Result.INCONCLUSIVE, b.unreadable() ? "Marked unreadable by the operator." : "No bank name was read or confirmed.");
        String code = acct != null && acct.ifsc() != null ? acct.ifsc() : ifsc.value();
        if (code == null) return row("Bank name", b, null, "Bank reference", Result.NOT_AVAILABLE, "No IFSC or account is available to look the bank up.");
        try {
            Optional<IfscRecord> r = bank.ifscRecord(code.toUpperCase(Locale.ROOT));
            if (r.isEmpty()) return row("Bank name", b, null, "Bank reference", Result.NOT_AVAILABLE, "The bank for this IFSC is not in the reference records.");
            String ref = r.get().bankName(), x = norm(b.value()), y = norm(ref);
            String why = " (reference found through the " + (acct != null ? "matched account's IFSC" : "extracted IFSC") + ").";
            if (x.equals(y)) return row("Bank name", b, ref, "Bank reference (" + src + ")", Result.MATCH, "Names are identical after normalisation" + why);
            if (x.contains(y) || y.contains(x)) return row("Bank name", b, ref, "Bank reference (" + src + ")", Result.PARTIAL_MATCH, "One name contains the other" + why);
            return row("Bank name", b, ref, "Bank reference (" + src + ")", Result.MISMATCH, "The extracted bank is not the bank of the IFSC" + why);
        } catch (BankingDataUnavailableException e) {
            return row("Bank name", b, null, "Bank reference", Result.NOT_AVAILABLE, "No banking reference data is available.");
        }
    }

    private Row payeeRow(Val p, ChequeFieldConfirmation expected, AccountRecord acct, BankingAccess bank, String src) {
        if (p.unreadable() || p.value() == null) return row("Payee name", p, null, "Expected / permitted payee", Result.INCONCLUSIVE, p.unreadable() ? "Marked unreadable by the operator." : "No payee was read or confirmed.");
        List<String> refs = new ArrayList<>();
        String source;
        if (expected != null && expected.getConfirmedValue() != null) {
            refs.add(expected.getConfirmedValue());
            source = "Expected payee entered by the operator";
        } else if (acct != null) {
            try { refs.addAll(bank.permittedPayees(acct.accountRef())); } catch (BankingDataUnavailableException e) { /* none */ }
            source = "Permitted payees of the matched account (" + src + ")";
        } else {
            source = "Expected / permitted payee";
        }
        if (refs.isEmpty()) return row("Payee name", p, null, source, Result.NOT_AVAILABLE, "No expected or permitted payee exists. Another cheque's payee is not used as an expectation.");
        String best = null;
        double top = -1;
        for (String r : refs) { double s = NameMatcher.similarity(p.value(), r); if (s > top) { top = s; best = r; } }
        Result res = top >= props.payeeMatchThreshold() ? Result.MATCH : top >= props.payeePartialThreshold() ? Result.PARTIAL_MATCH : Result.MISMATCH;
        return row("Payee name", p, best, source, res, switch (res) {
            case MATCH -> "The names match after normalisation.";
            case PARTIAL_MATCH -> "The names are similar but not the same.";
            default -> "The names differ.";
        });
    }

    private Row wordsRow(Val w, Val a) {
        String src = "Amount in figures on this cheque";
        if (w.unreadable() || w.value() == null) return row("Amount in words", w, null, src, Result.NOT_AVAILABLE, "No amount in words was read or confirmed.");
        if (a.unreadable() || a.value() == null) return row("Amount in words", w, null, src, Result.NOT_AVAILABLE, "There is no amount in figures to compare with.");
        Optional<BigDecimal> parsed = AmountWords.parse(w.value());
        if (parsed.isEmpty()) return row("Amount in words", w, a.value(), src, Result.INCONCLUSIVE, "The words could not be converted to a number.");
        BigDecimal figures;
        try { figures = new BigDecimal(a.value().replace(",", "").trim()); } catch (NumberFormatException e) { return row("Amount in words", w, a.value(), src, Result.INCONCLUSIVE, "The figures are not a number."); }
        boolean same = parsed.get().compareTo(figures) == 0;
        return row("Amount in words", w, a.value() + " (words read as " + parsed.get().toPlainString() + ")", src, same ? Result.MATCH : Result.MISMATCH,
                same ? "The words and the figures state the same amount." : "The words and the figures state different amounts.");
    }

    private Row dateRow(Val d) {
        String ref = "Cheque date policy (" + props.datePolicy().validityMonths() + "-month validity)";
        if (d.unreadable() || d.value() == null) return row("Cheque date", d, null, ref, Result.INCONCLUSIVE, d.unreadable() ? "Marked unreadable by the operator." : "No date was read or confirmed.");
        try {
            LocalDate issue = LocalDate.parse(d.value());
            LocalDate today = LocalDate.now(clock.withZone(ZoneId.of(props.timeZone())));
            if (issue.isAfter(today.plusDays(props.datePolicy().toleranceDays()))) return row("Cheque date", d, "valid up to " + today, ref, Result.MISMATCH, "The date is in the future.");
            if (today.isAfter(issue.plusMonths(props.datePolicy().validityMonths()))) return row("Cheque date", d, "valid until " + issue.plusMonths(props.datePolicy().validityMonths()), ref, Result.MISMATCH, "The cheque is older than the validity period.");
            return row("Cheque date", d, "valid until " + issue.plusMonths(props.datePolicy().validityMonths()), ref, Result.MATCH, "The date is within the validity policy.");
        } catch (DateTimeParseException e) {
            return row("Cheque date", d, null, ref, Result.INCONCLUSIVE, "The date is not written yyyy-mm-dd.");
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------
    private static Val val(ConfirmField f, Map<ConfirmField, ChequeFieldConfirmation> conf, OcrView view) {
        ChequeFieldConfirmation c = conf.get(f);
        if (c != null) {
            ConfirmationStatus s = ConfirmationStatus.valueOf(c.getConfirmationStatus());
            if (s.hasValue()) return new Val(c.getConfirmedValue(), s == ConfirmationStatus.CORRECTED ? "operator-corrected" : "operator-confirmed", false);
            return new Val(null, "marked unreadable", true);
        }
        String key = f.ocrKey().orElse(null);
        OcrView.Field o = key == null ? OcrView.MISSING : view.field(key);
        return o.detected() ? new Val(o.value(), "OCR reading (unconfirmed)", false) : Val.NONE;
    }

    private static Row row(String field, Val v, String reference, String source, Result r, String why) {
        return new Row(field, v.value(), v.basis(), reference, source, r, why);
    }

    private static String norm(String s) { return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""); }

    private static String mask(String n) { return n == null || n.length() < 4 ? "****" : "*".repeat(n.length() - 4) + n.substring(n.length() - 4); }

    private static String range(ChequeBook b) { return b.seriesStart() + "–" + b.seriesEnd() + " (" + b.status().toLowerCase(Locale.ROOT) + ")"; }
}
