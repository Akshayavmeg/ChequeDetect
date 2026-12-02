package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import com.massmutual.cheque.validation.FieldComparisonService.Result;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import org.springframework.stereotype.Service;

/**
 * One shared cross-record search of the current cheque against the imported historical cheque dataset (the 112-cheque IDRBT workbook), used by all eight
 * validation metrics instead of eight unrelated searches. The dataset is a VISUAL TRANSCRIPTION (a research reference), not a bank database, so:
 * <ul>
 * <li>only usable values take part: the importer stores UNCERTAIN / NOT_VISIBLE values as null, and a record's printed holder name counts only when its role is established;</li>
 * <li>account and cheque numbers match exactly (leading zeros kept, only spaces and hyphens removed); names use normalised text matching;</li>
 * <li>amounts, words and dates are compared only against a record of the SAME cheque reference (same account and cheque number): another cheque's amount or date is never an expectation;</li>
 * <li>every result names the matching source cheques and splits (kept in the stored result), carries the record's provenance and says what it does NOT prove;</li>
 * <li>a missing historical match is NOT_AVAILABLE, never a mismatch, and nothing here is banking verification.</li>
 * </ul>
 * It is read-only and deterministic (records are ordered by split then file name), so repeating it gives the same outcomes.
 */
@Service
public class HistoricalComparison {

    public static final String DATASET = "IDRBT Cheque Image Dataset";

    /** The current cheque's usable values: null = absent, unreadable or not in a comparable form. Names, words and text are kept as written. */
    public record Cur(String account, String chequeNumber, String ifsc, String bankName, String payee, String holder, String figures, String words, String date, String seriesNumber) {}

    /** One comparison result; the engine turns it into a stored row. {@code matchType} says how the record was matched (EXACT, SAME_CHEQUE_REFERENCE, ...). */
    public record Outcome(String code, String label, Result result, String reference, String source, String provenance, String matchType, String normalized, String explanation) {}

    private final ReferenceChequeRecordRepository repo;
    private final ValidationProperties props;

    public HistoricalComparison(ReferenceChequeRecordRepository repo, ValidationProperties props) {
        this.repo = repo;
        this.props = props;
    }

    /** All eight metrics in one pass over the same record set. */
    public List<Outcome> compare(Cur c) {
        List<ReferenceChequeRecord> all = new ArrayList<>(repo.findAll());
        all.sort(Comparator.comparing(ReferenceChequeRecord::getDatasetSplit).thenComparing(ReferenceChequeRecord::getSourceFilename)); // DEVELOPMENT before SEALED_TEST, stable
        long unusableAccounts = repo.countByUncertainFieldsContaining("Account Number");
        List<ReferenceChequeRecord> sameRef = c.account() == null || c.chequeNumber() == null ? List.of()
                : all.stream().filter(r -> c.account().equals(r.getAccountNumber()) && c.chequeNumber().equals(r.getChequeNumber())).toList();
        return List.of(dateWindow(c, all), payeeDataset(c, all), accountStatus(c, all), series(c, all), holder(c, all), account(c, all, unusableAccounts), number(c, all), date(c, sameRef), bankAndIfsc(c, all), payee(c, all, sameRef), figures(c, sameRef), words(c, sameRef));
    }

    // ---- cheque date window: exactly the requested rule, VALID when the account number exists in the supplied dataset, NOT_VALID when it does not -------------
    private Outcome dateWindow(Cur c, List<ReferenceChequeRecord> all) {
        String code = "DATE_WINDOW_DATASET", label = "Cheque date window: supplied dataset";
        String note = " This follows the requested rule only (no date threshold is applied) and is not confirmed by a bank.";
        if (c.account() != null) {
            List<ReferenceChequeRecord> hits = filter(all, r -> c.account().equals(r.getAccountNumber()));
            if (!hits.isEmpty()) return out(code, label, Result.MATCH, "Account number found in the supplied dataset", hits, "EXACT", c.account(), "VALID: the account number exists in the supplied dataset." + note);
        }
        return new Outcome(code, label, Result.MISMATCH, null, DATASET, "NONE", "NO_MATCH", c.account(),
                "NOT_VALID: " + (c.account() == null ? "the account number is missing or unreadable." : "the account number does not exist in the supplied dataset.") + note);
    }

    // ---- payee: the reference payee is the one recorded for the SAME CHEQUE NUMBER (exact, spaces/hyphens removed, leading zeros kept; never the account number) ------
    /** Trim, collapse repeated spaces, case-insensitive; nothing else is changed. */
    static String payeeNorm(String s) { return s.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT); }

    private static String chequeKey(String s) { return s == null ? null : s.replaceAll("[\\s-]", ""); }

    private Outcome payeeDataset(Cur c, List<ReferenceChequeRecord> all) {
        String code = "PAYEE_DATASET", label = "Payee: supplied dataset (by cheque number)";
        String note = " A match means the extracted name agrees with the supplied cheque-specific reference; it does not establish beneficiary authorization or bank confirmation, and a mismatch is not evidence of fraud.";
        if (c.payee() == null || c.payee().isBlank()) return none(code, label, Result.NOT_AVAILABLE, "NOT_AVAILABLE", "The payee is missing or unreadable.");
        String key = chequeKey(c.seriesNumber());
        if (key == null || key.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NOT_AVAILABLE", "The cheque number is missing or unreadable, so no reference record can be found.", payeeNorm(c.payee()));
        List<ReferenceChequeRecord> byNumber = filter(all, r -> key.equals(chequeKey(r.getChequeNumber())));
        if (byNumber.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "No record with this cheque number exists in the supplied dataset.", payeeNorm(c.payee()));
        List<ReferenceChequeRecord> recs = filter(byNumber, r -> r.getPayeeName() != null && !r.getPayeeName().isBlank());
        if (recs.isEmpty()) return out(code, label, Result.NOT_AVAILABLE, null, byNumber, "NO_MATCH", payeeNorm(c.payee()), "The dataset record for this cheque number has no usable payee (uncertain in the source)." + note);
        java.util.Map<String, ReferenceChequeRecord> distinct = new java.util.LinkedHashMap<>();
        for (ReferenceChequeRecord r : recs) distinct.putIfAbsent(payeeNorm(r.getPayeeName()), r);  // duplicate records with the same payee collapse to one reference
        if (distinct.size() > 1) return out(code, label, Result.NOT_AVAILABLE, null, recs, "CONFLICT", payeeNorm(c.payee()),
                "The dataset gives " + distinct.size() + " different payee names for this cheque number, so no single reference payee can be chosen." + note);
        ReferenceChequeRecord ref = recs.get(0);
        boolean same = payeeNorm(c.payee()).equals(payeeNorm(ref.getPayeeName()));
        return out(code, label, same ? Result.MATCH : Result.MISMATCH, ref.getPayeeName(), recs, same ? "EXACT" : "NO_MATCH", payeeNorm(c.payee()) + " ⇄ " + payeeNorm(ref.getPayeeName()),
                (same ? "VALID: the payee matches the reference payee recorded for this cheque number." : "INVALID: the payee differs from the reference payee recorded for this cheque number.") + note);
    }

    // ---- account status: the status column of the supplied dataset, looked up by the exact normalised account number -------------
    /** Exact account-number lookup (spaces / hyphens removed, leading zeros kept; never partial, never by cheque frequency). One status for all records of the account = that status; none, or conflicting statuses = NOT_AVAILABLE. */
    private Outcome accountStatus(Cur c, List<ReferenceChequeRecord> all) {
        String code = "ACCOUNT_STATUS_DATASET", label = "Account status: supplied dataset";
        if (c.account() == null) return none(code, label, Result.NOT_AVAILABLE, "NOT_AVAILABLE", "The account number is missing or unreadable.");
        List<ReferenceChequeRecord> recs = filter(all, r -> c.account().equals(r.getAccountNumber()) && r.getAccountStatus() != null);
        String note = " Taken from the supplied dataset; this is not confirmed by a bank and is not evidence of fraud.";
        if (recs.isEmpty()) return new Outcome(code, label, Result.NOT_AVAILABLE, null, DATASET, "NONE", "NO_MATCH", c.account(), "This account number has no status in the supplied dataset." + note);
        java.util.Set<String> statuses = new java.util.TreeSet<>();
        for (ReferenceChequeRecord r : recs) statuses.add(r.getAccountStatus());
        if (statuses.size() > 1) return out(code, label, Result.NOT_AVAILABLE, null, recs, "CONFLICT", c.account(),
                "The dataset gives this account number conflicting statuses (" + String.join(", ", statuses) + "), so no single status can be shown." + note);
        String s = statuses.iterator().next();
        return out(code, label, "ACTIVE".equals(s) ? Result.MATCH : Result.MISMATCH /* INACTIVE, CLOSED, BLOCKED: not active (descriptive, never fraud) */, s, recs, "EXACT", c.account(), "The supplied dataset lists this account as " + s + "." + note);
    }

    // ---- cheque series: is the OCR cheque number among the dataset's cheque numbers? ------------------------------------------
    /** Exact match of the normalised number (spaces / hyphens removed, digits and leading zeros kept) against the usable cheque numbers of the supplied historical dataset. Not a bank-issued series check. */
    private Outcome series(Cur c, List<ReferenceChequeRecord> all) {
        String code = "CHEQUE_SERIES_DATASET", label = "Cheque series: supplied dataset";
        if (c.seriesNumber() == null) return none(code, label, Result.NOT_AVAILABLE, "NOT_AVAILABLE", "The cheque number is missing or unreadable.");
        List<ReferenceChequeRecord> hits = filter(all, r -> c.seriesNumber().equals(r.getChequeNumber()));
        String note = " This is a match against the supplied historical dataset, not verification against a bank-issued cheque series.";
        if (hits.isEmpty()) return new Outcome(code, label, Result.MISMATCH, null, DATASET, "NONE", "NO_MATCH", c.seriesNumber(),
                (all.isEmpty() ? "No historical dataset has been imported." : "This cheque number is not among the cheque numbers of the supplied dataset.") + note + " It does not mean the cheque is invalid.");
        return out(code, label, Result.MATCH, hits.get(0).getChequeNumber(), hits, "EXACT", c.seriesNumber(),
                "This cheque number is found in the supplied historical dataset (" + hits.size() + " record" + (hits.size() == 1 ? "" : "s") + ")." + note);
    }

    // ---- 1. account holder name --------------------------------------------------------------------------------------------
    /** A printed name counts as an account holder only when the record says so; "printed under the signature area" is not ownership. */
    static boolean holderRoleEstablished(String text) {
        if (text == null || text.isBlank()) return false;
        String t = text.toLowerCase(Locale.ROOT);
        return !(t.contains("signature") || t.contains("printed under") || t.contains("uncertain") || t.contains("not_visible"));
    }

    private Outcome holder(Cur c, List<ReferenceChequeRecord> all) {
        String code = "ACCOUNT_HOLDER_HISTORICAL", label = "Account holder name: historical dataset";
        if (c.holder() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "No account holder name has been entered.");
        if (c.account() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "An account number is needed to look for an account holder.");
        List<ReferenceChequeRecord> forAccount = filter(all, r -> c.account().equals(r.getAccountNumber()));
        List<ReferenceChequeRecord> established = filter(forAccount, r -> holderRoleEstablished(r.getAccountHolder()));
        if (established.isEmpty()) {
            long printed = forAccount.stream().filter(r -> r.getAccountHolder() != null).count();
            return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", printed > 0
                    ? "No reliable account-holder reference: the only names on file for this account are printed near the signature, and their role as account holder is not established."
                    : "No reliable account-holder reference: no historical cheque for this account names a holder.");
        }
        ReferenceChequeRecord best = null;
        double top = -1;
        for (ReferenceChequeRecord r : established) { double s = NameMatcher.similarity(c.holder(), r.getAccountHolder()); if (s > top) { top = s; best = r; } }
        Result res = top >= 1.0 ? Result.MATCH : top >= props.payeePartialThreshold() ? Result.PARTIAL_MATCH : Result.MISMATCH;
        String type = res == Result.MATCH ? "EXACT" : res == Result.PARTIAL_MATCH ? "PARTIAL" : "NO_MATCH";
        return out(code, label, res, best.getAccountHolder(), List.of(best), type, nameNorm(c.holder(), best.getAccountHolder()),
                (res == Result.MATCH ? "Same holder name on a historical cheque for this account." : res == Result.PARTIAL_MATCH ? "Similar to the holder name on a historical cheque for this account (possible spelling variation)." : "Differs from the holder name on a historical cheque for this account.")
                        + " Not verified ownership.");
    }

    // ---- 2. account number -------------------------------------------------------------------------------------------------
    private Outcome account(Cur c, List<ReferenceChequeRecord> all, long unusable) {
        String code = "ACCOUNT_NUMBER_HISTORICAL", label = "Account number: historical dataset";
        if (c.account() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: no account number was read or confirmed.");
        List<ReferenceChequeRecord> hits = filter(all, r -> c.account().equals(r.getAccountNumber()));
        String ignored = unusable > 0 ? " " + unusable + " dataset record(s) were ignored because their account number was uncertain or not visible." : "";
        if (hits.isEmpty()) {
            return new Outcome(code, label, Result.NOT_AVAILABLE, null, DATASET, "NONE", "NO_MATCH", c.account(),
                    (all.isEmpty() ? "No historical cheque dataset has been imported." : "No reliable historical reference: no readable account number in the historical cheque dataset equals this one.") + ignored + " This is not a bank verification either way.");
        }
        long dev = hits.stream().filter(h -> "DEVELOPMENT".equals(h.getDatasetSplit())).count(), sealed = hits.size() - dev;
        return out(code, label, Result.MATCH, hits.get(0).getAccountNumber(), hits, "EXACT", c.account(),
                "Exact account number found in the IDRBT historical cheque dataset: " + hits.size() + " cheque" + (hits.size() == 1 ? "" : "s") + " (" + dev + " development, " + sealed
                        + " sealed test). This confirms a historical image reference only; account ownership and banking status are not verified." + (sealed > 0 ? SEALED_NOTE : "") + ignored);
    }

    // ---- 7. cheque number --------------------------------------------------------------------------------------------------
    private Outcome number(Cur c, List<ReferenceChequeRecord> all) {
        String code = "CHEQUE_NUMBER_HISTORICAL", label = "Cheque number: historical dataset";
        if (c.chequeNumber() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: a valid 6-digit cheque number is needed.");
        List<ReferenceChequeRecord> same = filter(all, r -> c.chequeNumber().equals(r.getChequeNumber()));
        if (same.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "No historical cheque has this number.", c.chequeNumber());
        List<ReferenceChequeRecord> sameAccount = c.account() == null ? List.of() : filter(same, r -> c.account().equals(r.getAccountNumber()));
        if (!sameAccount.isEmpty()) {
            return out(code, label, Result.MISMATCH, c.chequeNumber(), sameAccount, "DUPLICATE_CANDIDATE", c.chequeNumber(),
                    "Duplicate candidate: " + sameAccount.size() + " historical cheque" + (sameAccount.size() == 1 ? "" : "s") + " with the same account and cheque number. This may be the same cheque or a resubmission; it is not proof of fraud.");
        }
        return out(code, label, Result.PARTIAL_MATCH, c.chequeNumber(), same, "SAME_NUMBER_OTHER_ACCOUNT", c.chequeNumber(),
                "This number also appears on " + same.size() + " historical cheque" + (same.size() == 1 ? "" : "s") + " of "
                        + (c.account() == null ? "another or unknown account" : "other accounts") + ". Not a duplicate: the account differs.");
    }

    // ---- 6. cheque date ----------------------------------------------------------------------------------------------------
    private Outcome date(Cur c, List<ReferenceChequeRecord> sameRef) {
        String code = "CHEQUE_DATE_HISTORICAL", label = "Cheque date: historical dataset";
        if (c.date() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: no readable, unambiguous date.");
        if (sameRef.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "No historical record of this cheque reference, and another cheque's date is not an expected value.", c.date());
        List<ReferenceChequeRecord> usable = filter(sameRef, r -> r.getChequeDate() != null);
        if (usable.isEmpty()) return out(code, label, Result.INCONCLUSIVE, null, sameRef, "SAME_CHEQUE_REFERENCE", c.date(), "The historical record of this cheque has no usable date (uncertain in the source).");
        List<ReferenceChequeRecord> equal = filter(usable, r -> c.date().equals(r.getChequeDate()));
        if (!equal.isEmpty()) return out(code, label, Result.MATCH, equal.get(0).getChequeDate(), equal, "SAME_CHEQUE_REFERENCE", c.date(), "Same date as the historical record of this cheque.");
        return out(code, label, Result.MISMATCH, usable.get(0).getChequeDate(), usable, "SAME_CHEQUE_REFERENCE", c.date() + " ⇄ " + usable.get(0).getChequeDate(),
                "The historical record of this same cheque has a different date. Neither is assumed correct.");
    }

    // ---- 8. bank name and IFSC ---------------------------------------------------------------------------------------------
    private Outcome bankAndIfsc(Cur c, List<ReferenceChequeRecord> all) {
        String code = "BANK_IFSC_HISTORICAL", label = "Bank name and IFSC: historical dataset";
        if (c.ifsc() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: a valid IFSC is needed (format AAAA0XXXXXX).");
        if (c.bankName() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: a bank name is needed to compare the pair.");
        List<ReferenceChequeRecord> sameIfsc = filter(all, r -> c.ifsc().equalsIgnoreCase(r.getIfsc()) && r.getBankName() != null);
        List<ReferenceChequeRecord> agree = filter(sameIfsc, r -> bankAgrees(c.bankName(), r.getBankName()));
        String ref = c.ifsc();
        if (!agree.isEmpty()) return out(code, label, Result.MATCH, agree.get(0).getBankName() + " · " + agree.get(0).getIfsc(), agree, "EXACT", norm(c.bankName()) + " + " + c.ifsc(),
                "This bank and IFSC pair appears on " + agree.size() + " historical cheque" + (agree.size() == 1 ? "" : "s") + ". It does not prove an active branch or account.");
        if (!sameIfsc.isEmpty()) return out(code, label, Result.MISMATCH, sameIfsc.get(0).getBankName() + " · " + sameIfsc.get(0).getIfsc(), sameIfsc, "CONFLICT", norm(c.bankName()) + " ⇄ " + norm(sameIfsc.get(0).getBankName()),
                "This IFSC appears in the historical dataset with a different bank name.");
        List<ReferenceChequeRecord> sameBank = filter(all, r -> r.getBankName() != null && r.getIfsc() != null && bankAgrees(c.bankName(), r.getBankName()));
        if (!sameBank.isEmpty()) return out(code, label, Result.PARTIAL_MATCH, sameBank.get(0).getBankName() + " · " + sameBank.get(0).getIfsc(), sameBank, "PARTIAL", ref,
                "The bank name appears historically, but with a different IFSC (another branch or a misread).");
        return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "Neither this IFSC nor this bank name appears in the historical dataset.", ref);
    }

    // ---- 3. payee name -----------------------------------------------------------------------------------------------------
    private Outcome payee(Cur c, List<ReferenceChequeRecord> all, List<ReferenceChequeRecord> sameRef) {
        String code = "PAYEE_HISTORICAL", label = "Payee name: historical dataset";
        if (c.payee() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: no payee was read or confirmed.");
        String bare = norm(c.payee());
        if (List.of("SELF", "BEARER", "CASH").contains(bare)) return none(code, label, Result.NOT_APPLICABLE, "NOT_APPLICABLE", "A self / bearer / cash cheque has no named payee to look up.");
        List<ReferenceChequeRecord> refPayees = filter(sameRef, r -> r.getPayeeName() != null);
        if (!refPayees.isEmpty()) {
            List<ReferenceChequeRecord> equal = filter(refPayees, r -> NameMatcher.similarity(c.payee(), r.getPayeeName()) >= 1.0);
            if (!equal.isEmpty()) return out(code, label, Result.MATCH, equal.get(0).getPayeeName(), equal, "SAME_CHEQUE_REFERENCE", nameNorm(c.payee(), equal.get(0).getPayeeName()),
                    "The historical record of this same cheque has the same payee.");
            return out(code, label, Result.MISMATCH, refPayees.get(0).getPayeeName(), refPayees, "SAME_CHEQUE_REFERENCE", nameNorm(c.payee(), refPayees.get(0).getPayeeName()),
                    "The historical record of this same cheque lists a different payee. Neither is assumed correct.");
        }
        List<ReferenceChequeRecord> named = filter(all, r -> r.getPayeeName() != null);
        List<ReferenceChequeRecord> exact = filter(named, r -> NameMatcher.similarity(c.payee(), r.getPayeeName()) >= 1.0);
        if (!exact.isEmpty()) {
            long sameAccount = c.account() == null ? 0 : exact.stream().filter(r -> c.account().equals(r.getAccountNumber())).count();
            return out(code, label, Result.MATCH, exact.get(0).getPayeeName(), exact, "EXACT", nameNorm(c.payee(), exact.get(0).getPayeeName()),
                    "This payee name appears on " + exact.size() + " historical cheque" + (exact.size() == 1 ? "" : "s") + (sameAccount > 0 ? " (" + sameAccount + " drawn on the same account)" : "")
                            + ". This is a historical match only, not an authorization: payee authorization is not available, and the payee is kept separate from the account holder.");
        }
        ReferenceChequeRecord best = null;
        double top = -1;
        for (ReferenceChequeRecord r : named) { double s = NameMatcher.similarity(c.payee(), r.getPayeeName()); if (s > top) { top = s; best = r; } }
        if (best != null && top >= props.payeePartialThreshold()) return out(code, label, Result.PARTIAL_MATCH, best.getPayeeName(), List.of(best), "PARTIAL", nameNorm(c.payee(), best.getPayeeName()),
                "A similar payee name appears on a historical cheque (possible spelling variation); it is not treated as a confirmed match, and it is not an authorization.");
        return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "This payee name does not appear in the historical dataset.", nameNorm(c.payee(), null));
    }

    // ---- 4. amount in figures ----------------------------------------------------------------------------------------------
    private Outcome figures(Cur c, List<ReferenceChequeRecord> sameRef) {
        String code = "AMOUNT_FIGURES_HISTORICAL", label = "Amount in figures: historical dataset";
        FieldComparisonService.Parsed cur = c.figures() == null ? null : FieldComparisonService.parseFigures(c.figures());
        if (cur == null || cur.kind() != FieldComparisonService.Kind.VALID) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: the amount in figures is missing or not well formed.");
        if (sameRef.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "No historical record of this cheque reference, and another cheque's amount is not an expected value.", cur.value().toPlainString());
        List<ReferenceChequeRecord> usable = filter(sameRef, r -> r.getAmountFigures() != null && FieldComparisonService.parseFigures(r.getAmountFigures()).kind() == FieldComparisonService.Kind.VALID);
        if (usable.isEmpty()) return out(code, label, Result.INCONCLUSIVE, null, sameRef, "SAME_CHEQUE_REFERENCE", cur.value().toPlainString(), "The historical record of this cheque has no usable amount (uncertain in the source).");
        List<ReferenceChequeRecord> equal = filter(usable, r -> FieldComparisonService.parseFigures(r.getAmountFigures()).value().compareTo(cur.value()) == 0);
        if (!equal.isEmpty()) return out(code, label, Result.MATCH, equal.get(0).getAmountFigures(), equal, "SAME_CHEQUE_REFERENCE", cur.value().toPlainString(), "Same amount as the historical record of this cheque.");
        return out(code, label, Result.MISMATCH, usable.get(0).getAmountFigures(), usable, "SAME_CHEQUE_REFERENCE", cur.value().toPlainString() + " ⇄ " + FieldComparisonService.parseFigures(usable.get(0).getAmountFigures()).value().toPlainString(),
                "The historical record of this same cheque has a different amount. Neither is assumed correct.");
    }

    // ---- 5. amount in words ------------------------------------------------------------------------------------------------
    private Outcome words(Cur c, List<ReferenceChequeRecord> sameRef) {
        String code = "AMOUNT_WORDS_HISTORICAL", label = "Amount in words: historical dataset";
        if (c.words() == null) return none(code, label, Result.NOT_ASSESSED, "NOT_ASSESSED", "Not assessed: no amount in words was read or confirmed.");
        if (sameRef.isEmpty()) return none(code, label, Result.NOT_AVAILABLE, "NO_MATCH", "No historical record of this cheque reference, and another cheque's wording is not an expected value.");
        List<ReferenceChequeRecord> usable = filter(sameRef, r -> r.getAmountWords() != null);
        if (usable.isEmpty()) return out(code, label, Result.INCONCLUSIVE, null, sameRef, "SAME_CHEQUE_REFERENCE", null, "The historical record of this cheque has no usable amount in words (uncertain in the source).");
        List<ReferenceChequeRecord> same = filter(usable, r -> norm(r.getAmountWords()).equals(norm(c.words())));
        if (!same.isEmpty()) return out(code, label, Result.MATCH, same.get(0).getAmountWords(), same, "SAME_CHEQUE_REFERENCE", norm(c.words()), "Same wording as the historical record of this cheque.");
        Optional<BigDecimal> now = AmountWords.parse(c.words());
        for (ReferenceChequeRecord r : usable) {
            Optional<BigDecimal> then = AmountWords.parse(r.getAmountWords());
            if (now.isPresent() && then.isPresent() && now.get().compareTo(then.get()) == 0) return out(code, label, Result.PARTIAL_MATCH, r.getAmountWords(), List.of(r), "SAME_CHEQUE_REFERENCE", now.get().toPlainString(),
                    "The wording differs from the historical record of this cheque but states the same amount.");
        }
        return out(code, label, Result.MISMATCH, usable.get(0).getAmountWords(), usable, "SAME_CHEQUE_REFERENCE", norm(c.words()) + " ⇄ " + norm(usable.get(0).getAmountWords()),
                "The wording differs from the historical record of this same cheque. Nothing is reconciled.");
    }

    // ---- helpers -----------------------------------------------------------------------------------------------------------
    private static final String SEALED_NOTE = " Sealed-test records are included for disclosure; they were not used to tune any rule.";

    private static List<ReferenceChequeRecord> filter(List<ReferenceChequeRecord> in, Predicate<ReferenceChequeRecord> p) { return in.stream().filter(p).toList(); }

    /** Both names contain the other after removing case and punctuation: "AXIS BANK" agrees with "Axis Bank Ltd (Mehdipatnam branch)". */
    private static boolean bankAgrees(String a, String b) { String x = norm(a), y = norm(b); return x.contains(y) || y.contains(x); }

    private static String norm(String s) { return s.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""); }

    private static String nameNorm(String a, String b) {
        String x = String.join(" ", NameMatcher.tokens(a));
        return b == null ? x : x + " ⇄ " + String.join(" ", NameMatcher.tokens(b));
    }

    private static String splitText(String split) { return "SEALED_TEST".equals(split) ? "Sealed Test" : "DEVELOPMENT".equals(split) ? "Development" : split; }

    /** "IDRBT Cheque Image Dataset :: file | Split; ...; +N more; splits=Development 64, Sealed Test 23" (up to three files; the stored evidence, not shown in full in the UI). */
    private static String source(List<ReferenceChequeRecord> hits) {
        long dev = hits.stream().filter(h -> "DEVELOPMENT".equals(h.getDatasetSplit())).count(), sealed = hits.size() - dev;
        List<String> shown = new ArrayList<>();
        for (ReferenceChequeRecord h : hits.subList(0, Math.min(3, hits.size()))) shown.add(h.getSourceFilename() + " | " + splitText(h.getDatasetSplit()));
        if (hits.size() > 3) shown.add("+" + (hits.size() - 3) + " more");
        shown.add("splits=" + (dev > 0 ? "Development " + dev : "") + (dev > 0 && sealed > 0 ? ", " : "") + (sealed > 0 ? "Sealed Test " + sealed : ""));
        return DATASET + " :: " + String.join("; ", shown);
    }

    private static Outcome out(String code, String label, Result r, String reference, List<ReferenceChequeRecord> hits, String type, String normalized, String why) {
        boolean sealed = hits.stream().anyMatch(h -> "SEALED_TEST".equals(h.getDatasetSplit()));
        String text = why.contains("Sealed-test records") ? why : why + (sealed ? SEALED_NOTE : "");
        return new Outcome(code, label, r, reference, source(hits), hits.get(0).getProvenance(), type, normalized, text);
    }

    private static Outcome none(String code, String label, Result r, String type, String why) { return none(code, label, r, type, why, null); }

    private static Outcome none(String code, String label, Result r, String type, String why, String normalized) {
        return new Outcome(code, label, r, null, DATASET, "NONE", type, normalized, why);
    }
}
