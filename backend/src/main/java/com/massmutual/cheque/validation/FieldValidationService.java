package com.massmutual.cheque.validation;

import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.FieldValidationResult;
import com.massmutual.cheque.entity.FieldValidationRun;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.FieldValidationResultRepository;
import com.massmutual.cheque.repository.FieldValidationRunRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.validation.FieldComparisonService.Comparison;
import com.massmutual.cheque.validation.FieldComparisonService.Group;
import com.massmutual.cheque.validation.FieldComparisonService.Result;
import com.massmutual.cheque.validation.FieldComparisonService.Row;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Persists the eight-field comparison as an append-only history. Running it again with unchanged inputs stores nothing new and returns the existing run
 * (idempotent); a changed outcome (new confirmation, new reference data) is stored as the next run. The original OCR and confirmations are never touched.
 * It decides nothing: no approval, rejection, payment or risk score.
 */
@Service
public class FieldValidationService {

    /** assessed = a comparison actually ran (MATCH, MISMATCH, PARTIAL_MATCH or INCONCLUSIVE); unavailable = NOT_AVAILABLE + NOT_APPLICABLE + NOT_ASSESSED. */
    public record Summary(int total, int assessed, int match, int mismatch, int partialMatch, int inconclusive, int unavailable) {}

    public record Response(UUID runId, int runNumber, java.time.OffsetDateTime validatedAt, String bankingSource, boolean reused, Summary summary, List<Row> rows) {}

    private final FieldComparisonService engine;
    private final FieldValidationRunRepository runs;
    private final FieldValidationResultRepository results;
    private final UserRepository users;
    private final AuditLogRepository audit;
    private final ObjectMapper mapper;

    public FieldValidationService(FieldComparisonService engine, FieldValidationRunRepository runs, FieldValidationResultRepository results, UserRepository users,
            AuditLogRepository audit, ObjectMapper mapper) {
        this.engine = engine;
        this.runs = runs;
        this.results = results;
        this.users = users;
        this.audit = audit;
        this.mapper = mapper;
    }

    @Transactional
    public Response run(UUID chequeId, String username, String ip) {
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        Comparison c = engine.compare(chequeId);
        String hash = hash(c);
        Optional<FieldValidationRun> latest = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId);
        if (latest.isPresent() && latest.get().getResultHash().equals(hash)) return toResponse(latest.get(), true);
        FieldValidationRun run = runs.save(new FieldValidationRun(chequeId, latest.map(r -> r.getRunNumber() + 1).orElse(1), c.validatedAt(), user.getId(), c.bankingSource(), hash));
        int ord = 0;
        for (Row r : c.rows()) {
            results.save(new FieldValidationResult(run.getId(), ord++, r.code(), r.group().name(), r.priority(), r.field(), r.extracted(), r.extractedBasis(), r.reference(), r.normalized(),
                    r.referenceSource(), r.referenceProvenance(), r.result().name(), r.explanation(), r.matchType()));
        }
        Summary s = summarise(c.rows());
        audit.save(new AuditLog("CHEQUE", chequeId, "FIELD_VALIDATION_RUN", user.getId(),
                mapper.writeValueAsString(Map.of("runNumber", run.getRunNumber(), "match", s.match(), "mismatch", s.mismatch(), "partialMatch", s.partialMatch(),
                        "inconclusive", s.inconclusive(), "unavailable", s.unavailable())), ip));
        return toResponse(run, false);
    }

    @Transactional(readOnly = true)
    public Optional<Response> latest(UUID chequeId) {
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> toResponse(r, false));
    }

    @Transactional(readOnly = true)
    public List<Response> history(UUID chequeId) {
        return runs.findByChequeIdOrderByRunNumberDesc(chequeId).stream().map(r -> toResponse(r, false)).toList();
    }

    private Response toResponse(FieldValidationRun run, boolean reused) {
        List<Row> rows = new ArrayList<>();
        for (FieldValidationResult r : results.findByRunIdOrderByOrd(run.getId())) {
            rows.add(new Row(r.getCode(), Group.valueOf(r.getGroupCode()), r.getPriority(), r.getLabel(), r.getExtractedValue(), r.getExtractedBasis(), r.getReferenceValue(), r.getNormalizedValue(),
                    r.getReferenceSource(), r.getReferenceProvenance(), Result.valueOf(r.getResult()), r.getExplanation(), r.getMatchType()));
        }
        return new Response(run.getId(), run.getRunNumber(), run.getValidatedAt(), run.getBankingSource(), reused, summarise(rows), rows);
    }

    static Summary summarise(List<Row> rows) {
        int m = 0, x = 0, p = 0, i = 0, u = 0;
        for (Row r : rows) switch (r.result()) {
            case MATCH -> m++;
            case MISMATCH -> x++;
            case PARTIAL_MATCH -> p++;
            case INCONCLUSIVE -> i++;
            default -> u++;
        }
        return new Summary(rows.size(), m + x + p + i, m, x, p, i, u);
    }

    /** Hash of everything except the timestamp, so an unchanged outcome is recognised. */
    private static String hash(Comparison c) {
        StringBuilder sb = new StringBuilder(c.bankingSource() == null ? "" : c.bankingSource());
        for (Row r : c.rows()) sb.append('\u001e').append(r.code()).append('|').append(r.extracted()).append('|').append(r.extractedBasis()).append('|').append(r.reference()).append('|')
                .append(r.normalized()).append('|').append(r.referenceSource()).append('|').append(r.referenceProvenance()).append('|').append(r.result()).append('|').append(r.explanation()).append('|').append(r.matchType());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
