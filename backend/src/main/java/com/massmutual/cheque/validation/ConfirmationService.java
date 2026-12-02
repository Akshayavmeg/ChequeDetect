package com.massmutual.cheque.validation;

import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationRequest;
import com.massmutual.cheque.dto.ConfirmationDtos.ConfirmationsResponse;
import com.massmutual.cheque.dto.ConfirmationDtos.Current;
import com.massmutual.cheque.dto.ConfirmationDtos.FieldState;
import com.massmutual.cheque.dto.ConfirmationDtos.HistoryEntry;
import com.massmutual.cheque.dto.ConfirmationDtos.OcrSnapshot;
import com.massmutual.cheque.dto.ConfirmationDtos.Suggestion;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.validation.banking.AccountRecord;
import com.massmutual.cheque.validation.banking.BankingDataProvider;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Operator confirmation of OCR-read fields (design section 4). Append-only: each action adds a version and keeps the
 * original OCR snapshot. Values are never logged and never written to audit rows. Does not touch OCR data or cheques.status.
 */
@Service
public class ConfirmationService {

    private static final Pattern ACCOUNT = Pattern.compile("\\d{9,18}");
    private static final Pattern AMOUNT_FORMAT = Pattern.compile("\\d{1,12}(\\.\\d{1,2})?");
    private static final Pattern CHEQUE_NO = Pattern.compile("\\d{6}"); // the OCR contract's cheque-number shape (OcrResponseValidator)
    private static final Pattern IFSC_CODE = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}"); // same rule as IfscBankRule / OcrResponseValidator
    private static final Pattern WORDS = Pattern.compile("[\\p{L} .,'&\\-]{3,200}");
    private static final Pattern BANK = Pattern.compile("[\\p{L}0-9 .,'&()\\-]{2,100}");
    private static final Pattern NAME = Pattern.compile("[\\p{L} .'\\-]{2,100}");

    private final OcrSource ocrSource;
    private final ChequeFieldConfirmationRepository repo;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final Clock clock;
    private final ObjectProvider<BankingDataProvider> banking;

    /** Largest accepted amount (rupees). Configurable; the default is 99,99,99,999.99 (999999999.99). */
    @Value("${app.confirmation.max-amount:999999999.99}")
    private BigDecimal maxAmount = new BigDecimal("999999999.99");

    public ConfirmationService(OcrSource ocrSource, ChequeFieldConfirmationRepository repo, AuditLogRepository audit, UserRepository users,
            Clock clock, ObjectProvider<BankingDataProvider> banking) {
        this.ocrSource = ocrSource;
        this.repo = repo;
        this.audit = audit;
        this.users = users;
        this.clock = clock;
        this.banking = banking;
    }

    @Transactional(readOnly = true)
    public ConfirmationsResponse get(UUID chequeId) {
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        List<FieldState> states = new ArrayList<>();
        for (ConfirmField f : ConfirmField.values()) {
            states.add(state(chequeId, f, l.view(), repo.findByChequeIdAndFieldAndCurrentTrue(chequeId, f.name()).orElse(null)));
        }
        return new ConfirmationsResponse(chequeId, states);
    }

    @Transactional
    public FieldState put(UUID chequeId, ConfirmField field, ConfirmationRequest req, String username, String ip) {
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        if (req == null || req.action() == null || req.expectedVersion() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_ACTION_INVALID", "An action and expectedVersion are required.");
        }
        ConfirmationStatus status = switch (req.action()) {
            case "CONFIRM_AS_READ" -> ConfirmationStatus.CONFIRMED_AS_READ;
            case "CORRECT" -> ConfirmationStatus.CORRECTED;
            case "MARK_UNREADABLE" -> ConfirmationStatus.MARKED_UNREADABLE;
            default -> throw new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_ACTION_INVALID", "Unknown action.");
        };
        ChequeFieldConfirmation current = repo.findByChequeIdAndFieldAndCurrentTrue(chequeId, field.name()).orElse(null);
        int currentVersion = current == null ? 0 : current.getVersion();
        if (req.expectedVersion() != currentVersion) {
            throw new ApiException(HttpStatus.CONFLICT, "CONFIRMATION_CONFLICT", "This field was changed by someone else. Reload and try again.");
        }

        OcrView.Field ocr = field.ocrKey().map(l.view()::field).orElse(null);
        String value = null;
        switch (status) {
            case CONFIRMED_AS_READ -> {
                if (ocr == null || !ocr.detected()) { // the server copies the OCR value; there must be one
                    throw new ApiException(HttpStatus.CONFLICT, "NO_OCR_VALUE_TO_CONFIRM", "There is no OCR reading to confirm for this field.");
                }
                value = normalise(field, ocr.value());
            }
            case CORRECTED -> {
                if (req.value() == null || req.value().isBlank()) throw invalidValue("Enter a value to save, or use Cannot read.");
                value = normalise(field, req.value());
            }
            default -> { /* MARKED_UNREADABLE stores no value */ }
        }

        if (current != null) {
            current.retire();
            repo.saveAndFlush(current); // free the "one current row" slot before inserting the next version
        }
        ChequeFieldConfirmation next = new ChequeFieldConfirmation(chequeId, field.name(), currentVersion + 1,
                ocr != null && ocr.detected() ? ocr.value() : null, ocr == null ? null : ocr.confidence(), ocr == null ? null : ocr.status(),
                ocr == null ? null : ocr.verification(), l.view().processedAt(), status.name(), value, user.getId());
        try {
            repo.saveAndFlush(next);
        } catch (DataIntegrityViolationException e) { // a concurrent writer won the race
            throw new ApiException(HttpStatus.CONFLICT, "CONFIRMATION_CONFLICT", "This field was changed by someone else. Reload and try again.");
        }
        String action = switch (status) {
            case CONFIRMED_AS_READ -> "FIELD_CONFIRMED";
            case CORRECTED -> "FIELD_CORRECTED";
            default -> "FIELD_MARKED_UNREADABLE";
        };
        audit.save(new AuditLog("CHEQUE", chequeId, action, user.getId(),
                "{\"field\":\"%s\",\"version\":%d,\"status\":\"%s\"}".formatted(field.name(), next.getVersion(), status.name()), ip));
        return state(chequeId, field, l.view(), next);
    }

    @Transactional(readOnly = true)
    public List<HistoryEntry> history(UUID chequeId, ConfirmField field) {
        ocrSource.cheque(chequeId);
        return repo.findByChequeIdAndFieldOrderByVersionDesc(chequeId, field.name()).stream()
                .map(c -> new HistoryEntry(c.getVersion(), c.isCurrent(), c.getConfirmationStatus(),
                        new OcrSnapshot(c.getOcrValue(), c.getOcrConfidence(), c.getOcrFieldStatus(), c.getOcrVerification()),
                        c.getConfirmedValue(), username(c.getConfirmedBy()), c.getConfirmedAt()))
                .toList();
    }

    private FieldState state(UUID chequeId, ConfirmField f, OcrView view, ChequeFieldConfirmation cur) {
        OcrSnapshot snap = null;
        if (f.ocrKey().isPresent()) {
            OcrView.Field o = view.field(f.ocrKey().get());
            snap = new OcrSnapshot(o.value(), o.confidence(), o.status(), o.verification());
        }
        Current current = cur == null ? null : new Current(cur.getVersion(), cur.getConfirmationStatus(), cur.getConfirmedValue(),
                username(cur.getConfirmedBy()), cur.getConfirmedAt());
        Suggestion suggestion = null;
        if (f == ConfirmField.ACCOUNT_NUMBER && (cur == null || !ConfirmationStatus.valueOf(cur.getConfirmationStatus()).hasValue())) {
            suggestion = suggest(view.field("accountNumber"));
        }
        return new FieldState(f.name(), snap, current, suggestion);
    }

    /** Masked hint when the OCR reading exactly matches exactly one provider account. Never used by any rule. */
    private Suggestion suggest(OcrView.Field ocr) {
        BankingDataProvider p = banking.getIfAvailable();
        if (p == null || !ocr.detected()) return null;
        try {
            List<AccountRecord> m = p.findAccountsByNumber(ocr.value());
            if (m.size() != 1) return null;
            String n = m.get(0).accountNumber();
            return new Suggestion("*".repeat(Math.max(0, n.length() - 4)) + n.substring(Math.max(0, n.length() - 4)));
        } catch (BankingDataUnavailableException e) {
            return null;
        }
    }

    private String username(UUID id) {
        return users.findById(id).map(User::getUsername).orElse("unknown");
    }

    private String normalise(ConfirmField f, String raw) {
        String v = raw.trim();
        return switch (f) {
            case AMOUNT -> canonicalAmount(v);
            case ACCOUNT_NUMBER -> require(ACCOUNT.matcher(v).matches(), v, "Account number must be 9 to 18 digits only (no spaces or letters).");
            case PAYEE_NAME -> require(NAME.matcher(v).matches(), v, "Payee name must be 2 to 100 characters: letters, spaces, dots, apostrophes or hyphens.");
            case EXPECTED_PAYEE -> require(NAME.matcher(v).matches(), v, "Expected payee must be 2 to 100 characters: letters, spaces, dots, apostrophes or hyphens.");
            case ACCOUNT_HOLDER_NAME -> require(NAME.matcher(v).matches(), v, "Account holder name must be 2 to 100 characters: letters, spaces, dots, apostrophes or hyphens.");
            case CHEQUE_DATE -> require(validDate(v), v, "Cheque date must be a real date written yyyy-mm-dd, within the last 20 years and not more than a year ahead.");
            case CHEQUE_NUMBER -> require(CHEQUE_NO.matcher(v).matches(), v, "Cheque number must be exactly 6 digits (leading zeros kept).");
            case IFSC -> {
                String u = v.toUpperCase(java.util.Locale.ROOT);
                yield require(IFSC_CODE.matcher(u).matches(), u, "IFSC must be 11 characters: 4 letters, the digit 0, then 6 letters or digits (for example UTIB0001234).");
            }
            case AMOUNT_WORDS -> require(WORDS.matcher(v).matches(), v, "Amount in words must be 3 to 200 characters of letters, spaces, hyphens or commas (no digits).");
            case BANK_NAME -> require(BANK.matcher(v).matches(), v, "Bank name must be 2 to 100 characters of letters, digits, spaces or . , & ( ) - '.");
        };
    }

    private static String require(boolean ok, String value, String message) {
        if (!ok) throw invalidValue(message);
        return value;
    }

    /** Plain decimal only (no sign, comma, exponent or space), more than zero, within the configured maximum; stored with exactly 2 decimals. */
    private String canonicalAmount(String v) {
        if (!AMOUNT_FORMAT.matcher(v).matches()) throw invalidValue("Amount must be a plain number with at most 2 decimals: no commas, currency sign, spaces or sign (for example 250.75).");
        BigDecimal d = new BigDecimal(v);
        if (d.signum() <= 0) throw invalidValue("Amount must be more than zero.");
        if (d.compareTo(maxAmount) > 0) throw invalidValue("Amount must not exceed " + maxAmount.toPlainString() + ".");
        return d.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    private boolean validDate(String v) {
        try {
            LocalDate d = LocalDate.parse(v);
            LocalDate today = LocalDate.now(clock);
            return !d.isBefore(today.minusYears(20)) && !d.isAfter(today.plusYears(1));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static ApiException invalidValue(String message) { // says what is wrong, never echoes the value
        return new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_VALUE_INVALID", message);
    }

    /** Used by validation: current confirmations of a cheque by field. */
    Optional<ChequeFieldConfirmation> current(UUID chequeId, ConfirmField f) {
        return repo.findByChequeIdAndFieldAndCurrentTrue(chequeId, f.name());
    }
}
