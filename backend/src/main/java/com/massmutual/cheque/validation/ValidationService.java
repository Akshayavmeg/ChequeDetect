package com.massmutual.cheque.validation;

import com.massmutual.cheque.dto.ValidationRunResponse;
import com.massmutual.cheque.dto.ValidationRunResponse.RuleResultDto;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.ChequeFieldConfirmation;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.entity.ValidationResultRow;
import com.massmutual.cheque.entity.ValidationRun;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.repository.ValidationResultRepository;
import com.massmutual.cheque.repository.ValidationRunRepository;
import jakarta.persistence.EntityManager;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import javax.sql.DataSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs and stores validation (design sections 3, 7, 9). Spring Boot is the sole authority. Extraction only feeds inputs;
 * the result is descriptive (no approve/reject). Stores codes and ids only - never OCR or confirmed values - and never logs them.
 */
@Service
public class ValidationService {
    public static final String RULES_VERSION = "m5.final";

    private static final ReentrantLock[] STRIPES = new ReentrantLock[64];
    static {
        for (int i = 0; i < STRIPES.length; i++) STRIPES[i] = new ReentrantLock();
    }

    private final OcrSource ocrSource;
    private final ValidationContextBuilder contextBuilder;
    private final ValidationEngine engine;
    private final ValidationRunRepository runs;
    private final ValidationResultRepository results;
    private final ChequeFieldConfirmationRepository confirmations;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final ObjectMapper mapper;
    private final ValidationProperties props;
    private final EntityManager em;
    private final DataSource dataSource;
    private final TransactionTemplate tx;
    private volatile Boolean postgres;

    public ValidationService(OcrSource ocrSource, ValidationContextBuilder contextBuilder, ValidationEngine engine, ValidationRunRepository runs,
            ValidationResultRepository results, ChequeFieldConfirmationRepository confirmations, AuditLogRepository audit, UserRepository users,
            ObjectMapper mapper, ValidationProperties props, EntityManager em, DataSource dataSource, PlatformTransactionManager txManager) {
        this.ocrSource = ocrSource;
        this.contextBuilder = contextBuilder;
        this.engine = engine;
        this.runs = runs;
        this.results = results;
        this.confirmations = confirmations;
        this.audit = audit;
        this.users = users;
        this.mapper = mapper;
        this.props = props;
        this.em = em;
        this.dataSource = dataSource;
        this.tx = new TransactionTemplate(txManager);
    }

    public ValidationRunResponse run(UUID chequeId, String username, String ip) {
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        OcrSource.Loaded loaded = ocrSource.loadCompleted(chequeId); // 404 / 409 OCR_NOT_COMPLETED
        ValidationContext ctx = contextBuilder.build(loaded);

        // Runs for one account are serialised so two concurrent uploads of the same cheque cannot both pass (design 5.5).
        String lockKey = ctx.account().resolved() ? "acct:" + ctx.account().account().accountRef() : "cheque:" + chequeId;
        ReentrantLock jvmLock = STRIPES[Math.floorMod(lockKey.hashCode(), STRIPES.length)];
        jvmLock.lock();
        try {
            ValidationRunResponse out = tx.execute(status -> {
                advisoryLock(lockKey);
                // re-read inside the lock: a concurrent run may have committed since the context was built
                OcrSource.Loaded fresh = ocrSource.loadCompleted(chequeId);
                ValidationContext c = contextBuilder.build(fresh);
                return persist(c, fresh, user, ip);
            });
            return out;
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "VALIDATION_IN_PROGRESS", "Another validation run for this cheque is in progress.");
        } finally {
            jvmLock.unlock();
        }
    }

    private ValidationRunResponse persist(ValidationContext ctx, OcrSource.Loaded l, User user, String ip) {
        List<RuleResult> rr = engine.evaluate(ctx);
        RunSummary sum = RunSummary.of(rr);
        int runNumber = runs.findFirstByChequeIdOrderByRunNumberDesc(ctx.chequeId()).map(r -> r.getRunNumber() + 1).orElse(1);
        ValidationRun run = new ValidationRun(ctx.chequeId(), runNumber, RULES_VERSION, user.getId());

        AccountResolution acct = ctx.account();
        boolean numberUsable = ctx.ocr().field("chequeNumber").detected();
        run.complete(sum.overall(), sum.criticalFailure(), sum.manualReviewRequired(), ctx.banking().sourceId(),
                props.datePolicy().id(), props.confirmed(RuleId.CHEQUE_DATE) ? "CONFIRMED" : "DEVELOPMENT_ASSUMPTION", l.view().processedAt(),
                snapshotJson(ctx), acct.resolved() ? acct.account().accountRef() : null,
                acct.resolved() && numberUsable ? ctx.ocr().field("chequeNumber").value() : null,
                acct.resolved() ? acct.account().bankCode() : null,
                acct.resolved() && numberUsable && !ctx.chequeNumberFlagged());
        runs.saveAndFlush(run);

        for (RuleResult r : rr) {
            results.save(new ValidationResultRow(run.getId(), r.rule().name(), r.outcome().name(), r.severity().name(), r.manualReview(),
                    mapper.writeValueAsString(r.codes()), mapper.writeValueAsString(r.evidence()),
                    r.policy() == null ? null : mapper.writeValueAsString(r.policy()),
                    mapper.writeValueAsString(r.references()), mapper.writeValueAsString(r.detail())));
        }
        Map<String, String> outcomes = new LinkedHashMap<>();
        rr.forEach(r -> outcomes.put(r.rule().name(), r.outcome().name()));
        audit.save(new AuditLog("CHEQUE", ctx.chequeId(), "VALIDATION_COMPLETED", user.getId(),
                mapper.writeValueAsString(Map.of("runNumber", runNumber, "overall", sum.overall(), "criticalFailure", sum.criticalFailure(), "outcomes", outcomes)), ip));
        return toResponse(run, results.findByRunId(run.getId()), false);
    }

    @Transactional(readOnly = true)
    public ValidationRunResponse latest(UUID chequeId) {
        ocrSource.cheque(chequeId);
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> toResponse(r, results.findByRunId(r.getId()), isStale(r))).orElse(ValidationRunResponse.notRun(chequeId));
    }

    @Transactional(readOnly = true)
    public List<ValidationRunResponse> history(UUID chequeId) {
        ocrSource.cheque(chequeId);
        List<ValidationRun> all = runs.findByChequeIdOrderByRunNumberDesc(chequeId);
        return all.stream().map(r -> toResponse(r, results.findByRunId(r.getId()), r == all.get(0) && isStale(r))).toList();
    }

    /** True when confirmations (or the OCR result) changed since the run used them. */
    private boolean isStale(ValidationRun run) {
        try {
            JsonNode snap = mapper.readTree(run.getInputsSnapshot());
            for (ConfirmField f : ConfirmField.RULE_INPUTS) {
                int used = snap.has(f.name()) ? snap.get(f.name()).get("version").asInt() : 0;
                int now = confirmations.findByChequeIdAndFieldAndCurrentTrue(run.getChequeId(), f.name()).map(ChequeFieldConfirmation::getVersion).orElse(0);
                if (used != now) return true;
            }
            return false;
        } catch (RuntimeException e) {
            return true;
        }
    }

    private String snapshotJson(ValidationContext ctx) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (ConfirmField f : ConfirmField.RULE_INPUTS) {
            ValidationContext.Confirmed c = ctx.confirmation(f);
            m.put(f.name(), Map.of("version", c.version(), "status", c.status().name())); // no values
        }
        return mapper.writeValueAsString(m);
    }

    private ValidationRunResponse toResponse(ValidationRun r, List<ValidationResultRow> rows, boolean stale) {
        List<RuleResultDto> dtos = rows.stream()
                .sorted(java.util.Comparator.comparing(x -> RuleId.valueOf(x.getRule())))
                .map(x -> new RuleResultDto(x.getRule(), x.getOutcome(), x.getSeverity(), x.isManualReview(), json(x.getCodes()), json(x.getEvidence()),
                        json(x.getPolicy()), json(x.getRefs()), json(x.getDetail())))
                .toList();
        return new ValidationRunResponse(r.getChequeId(), r.getRunNumber(), r.getStatus(), stale, r.getOverall(), r.isCriticalFailure(),
                r.isManualReviewRequired(), r.getBankingSource(), r.getOcrProcessedAt(), r.getRulesVersion(), dtos);
    }

    private JsonNode json(String s) {
        return s == null ? null : mapper.readTree(s);
    }

    /** Transaction-level advisory lock on PostgreSQL (multi-instance safe); the JVM stripe lock covers a single instance and H2 tests. */
    private void advisoryLock(String key) {
        if (isPostgres()) {
            em.createNativeQuery("select pg_advisory_xact_lock(hashtext(?1))").setParameter(1, key).getSingleResult();
        }
    }

    private boolean isPostgres() {
        if (postgres == null) {
            try (var c = dataSource.getConnection()) {
                postgres = c.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres");
            } catch (Exception e) {
                postgres = false;
            }
        }
        return postgres;
    }
}
