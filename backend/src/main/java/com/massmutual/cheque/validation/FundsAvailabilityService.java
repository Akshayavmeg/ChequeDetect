package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.ReferenceChequeRecord;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ReferenceChequeRecordRepository;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Funds availability: the cheque amount against the MOCK reference balance of the record with the SAME cheque number (exact; spaces and hyphens removed, leading zeros kept; never the
 * account number). Read-only: it changes nothing and decides nothing. Insufficient funds is a financial condition, never evidence of fraud, and the balance is project mock data, not a bank balance.
 */
@Service
public class FundsAvailabilityService {

    public static final String NOTICE = "The balance is MOCK reference data from the project dataset, not a live or bank-confirmed balance. Insufficient funds is a financial condition, not evidence of fraud, and nothing is approved, rejected or paid because of it.";

    public record Result(UUID chequeId, String status, String chequeNumber, String referenceChequeNumber, BigDecimal chequeAmount, String amountBasis, Boolean amountLowConfidence,
            BigDecimal availableBalance, BigDecimal difference, BigDecimal shortfall, String referenceSource, OffsetDateTime balanceImportedAt, List<String> reasons, String notice) {}

    private final OcrSource ocrSource;
    private final ChequeFieldConfirmationRepository confirmations;
    private final ReferenceChequeRecordRepository references;
    private final ValidationProperties props;

    public FundsAvailabilityService(OcrSource ocrSource, ChequeFieldConfirmationRepository confirmations, ReferenceChequeRecordRepository references, ValidationProperties props) {
        this.ocrSource = ocrSource;
        this.confirmations = confirmations;
        this.references = references;
        this.props = props;
    }

    @Transactional(readOnly = true)
    public Result evaluate(UUID chequeId) {
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        List<String> reasons = new ArrayList<>();
        String[] number = value(chequeId, l, ConfirmField.CHEQUE_NUMBER, "chequeNumber");
        String[] amountRaw = value(chequeId, l, ConfirmField.AMOUNT, "amountNumeric");
        String key = number[0] == null ? null : number[0].replaceAll("[\\s-]", "");
        if (key != null && key.isEmpty()) key = null;

        BigDecimal amount = null;
        Boolean low = null;
        if (amountRaw[0] == null) reasons.add("The cheque amount is missing or unreadable.");
        else {
            FieldComparisonService.Parsed p = FieldComparisonService.parseFigures(amountRaw[0]);
            if (p.kind() != FieldComparisonService.Kind.VALID) reasons.add("The cheque amount is not a well-formed positive number, so it is not used.");
            else {
                amount = p.value();
                Double conf = amountRaw[1].startsWith("OCR") ? l.view().field("amountNumeric").confidence() : null;
                low = amountRaw[1].startsWith("OCR") && (conf == null || conf < props.minFieldConfidence());
                if (low) reasons.add("The amount is a low-confidence OCR reading (unconfirmed): a person should confirm it before relying on this result.");
            }
        }
        if (key == null) reasons.add("The cheque number is missing or unreadable, so no reference balance can be found.");

        BigDecimal balance = null;
        String refNo = null, source = null;
        OffsetDateTime imported = null;
        boolean ambiguous = false;
        if (key != null) {
            List<ReferenceChequeRecord> recs = references.findByChequeNumber(key);
            if (recs.isEmpty()) reasons.add("No record with this cheque number exists in the reference dataset.");
            else {
                Set<String> balances = new LinkedHashSet<>();
                for (ReferenceChequeRecord r : recs) if (r.getBalance() != null) balances.add(r.getBalance().stripTrailingZeros().toPlainString());
                if (balances.size() > 1) { ambiguous = true; reasons.add("Several reference records share this cheque number with different balances, so none was chosen."); }
                else if (balances.isEmpty()) reasons.add("The reference record for this cheque number has no balance.");
                else {
                    ReferenceChequeRecord r = recs.stream().filter(x -> x.getBalance() != null).findFirst().orElseThrow();
                    balance = r.getBalance();
                    refNo = r.getChequeNumber();
                    source = r.getSourceDataset() + " :: " + r.getSourceFilename() + (recs.size() > 1 ? " (" + recs.size() + " identical-balance records)" : "");
                    imported = r.getImportedAt();
                }
            }
        }
        String status;
        BigDecimal diff = null, shortfall = null;
        if (ambiguous) status = "INCONCLUSIVE";
        else if (amount == null || balance == null) status = "NOT_AVAILABLE";
        else {
            diff = balance.subtract(amount);
            if (amount.compareTo(balance) > 0) { status = "INSUFFICIENT_FUNDS"; shortfall = amount.subtract(balance); }
            else status = "SUFFICIENT_FUNDS";
        }
        return new Result(chequeId, status, key, refNo, amount, amountRaw[1], low, balance, diff, shortfall, source, imported, reasons, NOTICE);
    }

    /** {value or null, basis, ...}: the operator-confirmed value when there is one, else the OCR reading. */
    private String[] value(UUID chequeId, OcrSource.Loaded l, ConfirmField field, String ocrKey) {
        ChequeFieldConfirmation c = confirmations.findByChequeIdAndFieldAndCurrentTrue(chequeId, field.name()).orElse(null);
        if (c != null) {
            return ConfirmationStatus.valueOf(c.getConfirmationStatus()).hasValue() ? new String[] {c.getConfirmedValue(), "operator-confirmed"} : new String[] {null, "marked unreadable"};
        }
        OcrView.Field f = l.view().field(ocrKey);
        return f.detected() ? new String[] {f.value(), "OCR reading (unconfirmed)"} : new String[] {null, "not read"};
    }
}
