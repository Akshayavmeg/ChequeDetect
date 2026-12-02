package com.massmutual.cheque.signature;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.fraud.FraudAnalysisService;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationStatus;
import com.massmutual.cheque.validation.OcrSource;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs the AI service's signature analysis for one cheque. It reuses what already exists: the stored cheque image (same access rule and audit as the evidence view) and the
 * cheque number (the reference lookup key) and the account number (display only) from the OCR pipeline (the operator-confirmed value when there is one, else the OCR reading). It never changes OCR data, validation results or the cheque, makes no
 * decision and stores nothing but an audit entry.
 */
@Service
public class SignatureAnalysisService {

    private final OcrSource ocrSource;
    private final ChequeFieldConfirmationRepository confirmations;
    private final FraudAnalysisService images;
    private final SignatureClient client;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ObjectMapper mapper;

    public SignatureAnalysisService(OcrSource ocrSource, ChequeFieldConfirmationRepository confirmations, FraudAnalysisService images, SignatureClient client, AuditLogRepository audit,
            UserRepository users, ObjectMapper mapper) {
        this.ocrSource = ocrSource;
        this.confirmations = confirmations;
        this.images = images;
        this.client = client;
        this.audit = audit;
        this.users = users;
        this.mapper = mapper;
    }

    public ObjectNode analyze(UUID chequeId, String username, String ip, boolean ownUploadsOnly) {
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        String[] cheque = value(chequeId, l, ConfirmField.CHEQUE_NUMBER, "chequeNumber");
        String[] account = value(chequeId, l, ConfirmField.ACCOUNT_NUMBER, "accountNumber");
        FraudAnalysisService.ImageBytes img = images.image(chequeId, username, ip, ownUploadsOnly); // access rule + audit of the image view
        ObjectNode out = (ObjectNode) mapper.readTree(client.analyze(img.bytes(), cheque[0], account[0]));
        out.put("chequeId", chequeId.toString());
        out.put("chequeNumberBasis", cheque[1]);
        out.put("accountBasis", account[1]);
        users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).ifPresent(u -> audit.save(new AuditLog("CHEQUE", chequeId, "SIGNATURE_ANALYSIS_RUN", u.getId(),
                mapper.writeValueAsString(java.util.Map.of("extraction", text(out, "extraction"), "reference", text(out, "reference"), "comparison", text(out, "comparison"))), ip)));
        return out;
    }

    /** {account number or null, basis}. */
    private String[] value(UUID chequeId, OcrSource.Loaded l, ConfirmField field, String ocrKey) {
        ChequeFieldConfirmation c = confirmations.findByChequeIdAndFieldAndCurrentTrue(chequeId, field.name()).orElse(null);
        if (c != null) {
            return ConfirmationStatus.valueOf(c.getConfirmationStatus()).hasValue() ? new String[] {c.getConfirmedValue(), "operator-confirmed"} : new String[] {null, "marked unreadable"};
        }
        var f = l.view().field(ocrKey);
        return f.detected() ? new String[] {f.value(), "OCR reading (unconfirmed)"} : new String[] {null, "not read"};
    }

    private static String text(JsonNode n, String key) {
        JsonNode x = n.get(key);
        return x == null ? null : x.has("status") ? x.get("status").asString() : null;
    }
}
