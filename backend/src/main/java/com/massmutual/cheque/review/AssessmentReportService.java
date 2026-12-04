package com.massmutual.cheque.review;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.Role;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.NotFoundException;
import com.massmutual.cheque.fraud.FraudAnalysisService;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.signature.SignatureAnalysisService;
import com.massmutual.cheque.validation.FieldValidationService;
import com.massmutual.cheque.validation.FundsAvailabilityService;
import com.massmutual.cheque.validation.OcrSource;
import com.massmutual.cheque.validation.ValidationService;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The Operator's complete cheque assessment, stored as an immutable snapshot (one row per submission, never updated) and linked to the review case. The Reviewer and Admin read exactly this
 * snapshot, so later changes to a cheque never rewrite what the Operator submitted. A module that is unavailable or was never run is written into the report as such, never omitted.
 * The report makes no decision: it records facts, indicators and warnings for a person.
 */
@Service
public class AssessmentReportService {

    static final Set<String> FIVE_RULES = Set.of("CHEQUE_SERIES_DATASET", "ACCOUNT_STATUS_DATASET", "DATE_WINDOW_DATASET", "PAYEE_DATASET", "DUPLICATE_ACCOUNT");

    public record Summary(UUID reportId, UUID chequeId, UUID caseId, int version, String submittedBy, OffsetDateTime submittedAt, String operatorComment) {}
    public record Full(Summary summary, JsonNode report) {}

    private final AssessmentReportRepository reports;
    private final OcrSource ocrSource;
    private final ValidationService validation;
    private final FieldValidationService fieldValidation;
    private final FraudAnalysisService fraud;
    private final SignatureAnalysisService signature;
    private final FundsAvailabilityService funds;
    private final ManualReviewService review;
    private final UserRepository users;
    private final AuditLogRepository audit;
    private final ObjectMapper mapper;

    public AssessmentReportService(AssessmentReportRepository reports, OcrSource ocrSource, ValidationService validation, FieldValidationService fieldValidation, FraudAnalysisService fraud,
            SignatureAnalysisService signature, FundsAvailabilityService funds, ManualReviewService review, UserRepository users, AuditLogRepository audit, ObjectMapper mapper) {
        this.reports = reports;
        this.ocrSource = ocrSource;
        this.validation = validation;
        this.fieldValidation = fieldValidation;
        this.fraud = fraud;
        this.signature = signature;
        this.funds = funds;
        this.review = review;
        this.users = users;
        this.audit = audit;
        this.mapper = mapper;
    }

    private User user(String name) {
        return users.findByUsernameIgnoreCaseOrEmailIgnoreCase(name, name).orElseThrow(() -> new NotFoundException("User not found."));
    }

    /** Operator only, and only for a cheque they uploaded. Builds and stores a new immutable version and opens (or reuses) the review case. */
    public Summary submit(UUID chequeId, String comment, String username, String ip) {
        User u = user(username);
        if (u.getRole() != Role.OPERATOR) throw new ApiException(HttpStatus.FORBIDDEN, "OPERATOR_ONLY", "Only an operator can submit an assessment report.");
        OcrSource.Loaded l = ocrSource.loadCompleted(chequeId);
        if (!l.cheque().getUploadedBy().getId().equals(u.getId())) throw new ApiException(HttpStatus.FORBIDDEN, "NOT_UPLOADER", "Only the operator who uploaded this cheque can submit its report.");
        if (comment != null && comment.length() > 2000) throw new ApiException(HttpStatus.BAD_REQUEST, "COMMENT_TOO_LONG", "The comment is limited to 2000 characters.");

        List<String> warnings = new ArrayList<>();
        ObjectNode r = mapper.createObjectNode();
        r.put("schema", "assessment-report.v1");
        r.put("generatedAt", OffsetDateTime.now().toString());
        r.put("notice", "A record of what the system found for a person to review. It approves, rejects and pays nothing. Insufficient funds is not fraud, a signature mismatch is not proof of fraud, and the balance is mock data.");
        Cheque c = l.cheque();
        ObjectNode ch = r.putObject("cheque");
        ch.put("chequeId", c.getId().toString()).put("file", c.getOriginalFilename()).put("uploadedBy", c.getUploadedBy().getUsername()).put("uploadedAt", String.valueOf(c.getUploadedAt()));

        // OCR: the stored extraction, unchanged, with confidences
        ObjectNode ocr = r.putObject("ocr");
        try {
            JsonNode payload = mapper.readTree(l.extraction().getPayload());
            ocr.set("fields", payload.has("fields") ? payload.get("fields") : mapper.createObjectNode());
            for (String k : new String[] {"overallConfidence", "manualReviewRecommended", "warnings"}) if (payload.has(k)) ocr.set(k, payload.get(k));
            payload.path("fields").propertyNames().forEach(k -> {
                JsonNode f = payload.get("fields").get(k);
                if (f.hasNonNull("confidence") && f.get("confidence").asDouble() < 0.90) warnings.add("LOW_OCR_CONFIDENCE:" + k);
            });
        } catch (RuntimeException e) {
            ocr.put("status", "UNAVAILABLE");
            warnings.add("OCR_PAYLOAD_UNREADABLE");
        }

        // validation: the M5 run and the five rule rows
        ObjectNode val = r.putObject("validation");
        try { val.set("m5", mapper.valueToTree(validation.latest(chequeId))); } catch (RuntimeException e) { val.put("m5Status", "UNAVAILABLE"); }
        var fv = fieldValidation.latest(chequeId);
        if (fv.isEmpty()) { val.put("fiveRules", "NOT_RUN"); warnings.add("VALIDATION_NOT_RUN"); }
        else {
            JsonNode tree = mapper.valueToTree(fv.get());
            ArrayNode five = val.putArray("fiveRules");
            for (JsonNode row : tree.path("rows")) if (FIVE_RULES.contains(row.path("code").asString())) five.add(row);
            val.put("runNumber", tree.path("runNumber").asInt()).put("validatedAt", tree.path("validatedAt").asString());
        }

        // fraud: the four modules (anomaly detection is not part of this view)
        ObjectNode fr = r.putObject("fraud");
        try {
            JsonNode run = mapper.valueToTree(fraud.latest(chequeId, username, ip));
            if ("NOT_RUN".equals(run.path("status").asString())) { fr.put("status", "NOT_RUN"); warnings.add("FRAUD_CHECKS_NOT_RUN"); }
            else {
                fr.put("status", run.path("status").asString()).put("runNumber", run.path("runNumber").asInt());
                ArrayNode mods = fr.putArray("modules");
                for (JsonNode m : run.path("modules")) if (!"ANOMALY".equals(m.path("module").asString())) mods.add(m);
                ArrayNode fs = fr.putArray("findings");
                for (JsonNode f : run.path("findings")) if (!"ANOMALY".equals(f.path("module").asString())) fs.add(f);
                if (run.path("stale").asBoolean(false)) warnings.add("FRAUD_RESULT_STALE");
            }
        } catch (RuntimeException e) { fr.put("status", "UNAVAILABLE"); warnings.add("FRAUD_CHECKS_UNAVAILABLE"); }

        // signature: real reference lookup by cheque number and, when trained weights exist, the Siamese comparison; otherwise the reason is recorded
        try {
            ObjectNode s = signature.analyze(chequeId, username, ip, true);
            r.set("signature", s);
            if (!"MATCH".equals(s.path("comparison").path("status").asString()) && !"MISMATCH".equals(s.path("comparison").path("status").asString())) warnings.add("SIGNATURE_COMPARISON_" + s.path("comparison").path("status").asString("UNAVAILABLE"));
        } catch (RuntimeException e) {
            ObjectNode s = r.putObject("signature");
            s.put("status", "UNAVAILABLE").put("reason", e instanceof ApiException a ? a.getErrorCode() : "SIGNATURE_ANALYSIS_FAILED");
            warnings.add("SIGNATURE_UNAVAILABLE");
        }

        ObjectNode pat = r.putObject("unusualPatterns");
        pat.put("status", "IDLE").put("note", "Coming soon. This module is intentionally idle: no anomaly detection was run and no pattern score exists.");

        try {
            JsonNode f = mapper.valueToTree(funds.evaluate(chequeId));
            r.set("fundsAvailability", f);
            if ("INSUFFICIENT_FUNDS".equals(f.path("status").asString())) warnings.add("INSUFFICIENT_FUNDS (a financial condition, not fraud)");
            if ("NOT_AVAILABLE".equals(f.path("status").asString()) || "INCONCLUSIVE".equals(f.path("status").asString())) warnings.add("FUNDS_" + f.path("status").asString());
        } catch (RuntimeException e) { r.putObject("fundsAvailability").put("status", "UNAVAILABLE"); warnings.add("FUNDS_UNAVAILABLE"); }

        ArrayNode w = r.putArray("warnings");
        warnings.forEach(w::add);
        r.put("operatorComment", comment == null || comment.isBlank() ? null : comment.strip());

        UUID caseId;
        try { caseId = review.open(chequeId, "OPERATOR_REFERRAL", username, ip).caseId(); }
        catch (ApiException e) {
            if (!"REVIEW_ALREADY_OPEN".equals(e.getErrorCode())) throw e;
            caseId = review.openCaseId(chequeId).orElse(null); // an existing open case keeps its place; the new version is simply linked to it
        }
        int version = reports.findFirstByChequeIdOrderByVersionDesc(chequeId).map(x -> x.getVersion() + 1).orElse(1);
        r.put("version", version);
        AssessmentReport saved = reports.saveAndFlush(new AssessmentReport(chequeId, caseId, version, u.getId(), comment == null || comment.isBlank() ? null : comment.strip(), mapper.writeValueAsString(r)));
        audit.save(new AuditLog("CHEQUE", chequeId, "ASSESSMENT_REPORT_SUBMITTED", u.getId(), "{\"version\":%d}".formatted(version), ip));
        return summary(saved, u.getUsername());
    }

    public List<Summary> list(UUID chequeId, String username, String ip) {
        access(chequeId, username);
        return reports.findByChequeIdOrderByVersionDesc(chequeId).stream().map(x -> summary(x, name(x.getSubmittedBy()))).toList();
    }

    public Full get(UUID chequeId, int version, String username, String ip) {
        User u = access(chequeId, username);
        AssessmentReport x = reports.findByChequeIdAndVersion(chequeId, version).orElseThrow(() -> new NotFoundException("Report not found."));
        audit.save(new AuditLog("CHEQUE", chequeId, "ASSESSMENT_REPORT_VIEWED", u.getId(), "{\"version\":%d}".formatted(version), ip));
        return new Full(summary(x, name(x.getSubmittedBy())), mapper.readTree(x.getSnapshot()));
    }

    /** ADMIN and REVIEWER may read any report; an OPERATOR only the reports of a cheque they uploaded. A deleted cheque is "not found" for everyone. */
    private User access(UUID chequeId, String username) {
        User u = user(username);
        Cheque c = ocrSource.cheque(chequeId);
        if (u.getRole() == Role.OPERATOR && !c.getUploadedBy().getId().equals(u.getId())) throw new ApiException(HttpStatus.FORBIDDEN, "REPORT_ACCESS_DENIED", "You can only view reports of cheques you uploaded.");
        return u;
    }

    private String name(UUID id) { return users.findById(id).map(User::getUsername).orElse("unknown"); }

    private static Summary summary(AssessmentReport x, String by) { return new Summary(x.getId(), x.getChequeId(), x.getCaseId(), x.getVersion(), by, x.getSubmittedAt(), x.getOperatorComment()); }
}
