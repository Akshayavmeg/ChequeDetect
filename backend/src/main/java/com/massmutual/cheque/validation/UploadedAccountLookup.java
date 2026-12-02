package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.OcrExtraction;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.OcrExtractionRepository;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Counts OTHER cheques uploaded to this application before the current one whose account number equals the given one. The application's own records only (never the historical
 * dataset). A cheque's account number is the operator-confirmed value when there is one, else its OCR reading. Spaces and hyphens are the only normalisation (leading zeros kept).
 * Read-only.
 */
@Component
public class UploadedAccountLookup {

    private final ChequeRepository cheques;
    private final OcrExtractionRepository extractions;
    private final ChequeFieldConfirmationRepository confirmations;
    private final ObjectMapper mapper;

    public UploadedAccountLookup(ChequeRepository cheques, OcrExtractionRepository extractions, ChequeFieldConfirmationRepository confirmations, ObjectMapper mapper) {
        this.cheques = cheques;
        this.extractions = extractions;
        this.confirmations = confirmations;
        this.mapper = mapper;
    }

    public int countPrevious(String normalisedAccount, UUID currentId, OffsetDateTime currentUploadedAt) {
        int n = 0;
        for (OcrExtraction e : extractions.findAll()) {
            if (e.getChequeId().equals(currentId) || e.getPayload() == null) continue;
            Cheque c = cheques.findById(e.getChequeId()).orElse(null);
            if (c == null || (currentUploadedAt != null && c.getUploadedAt() != null && !c.getUploadedAt().isBefore(currentUploadedAt))) continue; // only cheques uploaded before this one
            String acct = account(e);
            if (acct != null && acct.equals(normalisedAccount)) n++;
        }
        return n;
    }

    private String account(OcrExtraction e) {
        ChequeFieldConfirmation conf = confirmations.findByChequeIdAndFieldAndCurrentTrue(e.getChequeId(), ConfirmField.ACCOUNT_NUMBER.name()).orElse(null);
        String v = null;
        if (conf != null) {
            if (ConfirmationStatus.valueOf(conf.getConfirmationStatus()).hasValue()) v = conf.getConfirmedValue();
            else return null; // the operator marked it unreadable
        } else {
            try {
                JsonNode f = mapper.readTree(e.getPayload()).get("fields").get("accountNumber");
                if (f != null && "DETECTED".equals(f.get("status").asString()) && !f.get("value").isNull()) v = f.get("value").asString();
            } catch (RuntimeException ex) {
                return null;
            }
        }
        return v == null ? null : v.replaceAll("[\\s-]", "");
    }
}
