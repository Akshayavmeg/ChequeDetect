package com.massmutual.cheque.fraud;

import com.massmutual.cheque.dto.FraudDtos;
import com.massmutual.cheque.dto.FraudDtos.FindingView;
import com.massmutual.cheque.dto.FraudDtos.ModuleView;
import com.massmutual.cheque.dto.FraudDtos.ReferralView;
import com.massmutual.cheque.dto.FraudDtos.RunView;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.ApiException;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import com.massmutual.cheque.validation.OcrSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Orchestrates fraud analysis (design section 3). Reads OCR and M5 data read-only; never writes M1-M5 tables or cheques.status.
 * Produces evidence and a review-priority label only: no decision, no automatic action. Logs and audit rows carry ids, module names, codes.
 */
@Service
public class FraudAnalysisService {
    public static final String RULES_VERSION = "m6.1";
    private static final Logger log = LoggerFactory.getLogger(FraudAnalysisService.class);

    private final FraudRunRepository runs;
    private final FraudModuleResultRepository moduleRows;
    private final FraudFindingRepository findingRows;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final OcrSource ocrSource;
    private final FileStorageService storage;
    private final FraudEngine engine;
    private final PriorityCalculator calculator;
    private final FraudData data;
    private final FraudProperties props;
    private final ObjectMapper mapper;
    private final ThreadPoolExecutor executor;
    private final TransactionTemplate tx;

    public FraudAnalysisService(FraudRunRepository runs, FraudModuleResultRepository moduleRows, FraudFindingRepository findingRows, AuditLogRepository audit,
            UserRepository users, OcrSource ocrSource, FileStorageService storage, FraudEngine engine, PriorityCalculator calculator, FraudData data,
            FraudProperties props, ObjectMapper mapper, ThreadPoolExecutor fraudExecutor, PlatformTransactionManager txManager) {
        this.runs = runs;
        this.moduleRows = moduleRows;
        this.findingRows = findingRows;
        this.audit = audit;
        this.users = users;
        this.ocrSource = ocrSource;
        this.storage = storage;
        this.engine = engine;
        this.calculator = calculator;
        this.data = data;
        this.props = props;
        this.mapper = mapper;
        this.executor = fraudExecutor;
        this.tx = new TransactionTemplate(txManager);
    }

    // ---- start -------------------------------------------------------------------------------------------------
    public RunView start(UUID chequeId, String username, String ip) {
        User user = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).orElseThrow(() -> new InvalidCredentialsException("Unknown user."));
        ocrSource.loadCompleted(chequeId); // 404 / 409 OCR_NOT_COMPLETED
        FraudAnalysisRun run;
        try {
            run = tx.execute(s -> {
                for (FraudAnalysisRun r : runs.findByChequeIdAndStatus(chequeId, "RUNNING")) {
                    if (r.getStartedAt().isBefore(OffsetDateTime.now().minusSeconds(props.staleAfterSeconds()))) { // a crashed worker: release it
                        r.fail("STALE_RUN");
                        runs.saveAndFlush(r);
                    } else {
                        throw new ApiException(HttpStatus.CONFLICT, "FRAUD_ANALYSIS_IN_PROGRESS", "A fraud analysis is already running for this cheque.");
                    }
                }
                int next = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).map(r -> r.getRunNumber() + 1).orElse(1);
                FraudAnalysisRun created = runs.saveAndFlush(new FraudAnalysisRun(chequeId, next, user.getId(), RULES_VERSION, configHash()));
                audit.save(new AuditLog("CHEQUE", chequeId, "FRAUD_ANALYSIS_STARTED", user.getId(), "{\"runNumber\":%d}".formatted(next), ip));
                return created;
            });
        } catch (DataIntegrityViolationException e) { // the database refuses two RUNNING analyses for one cheque
            throw new ApiException(HttpStatus.CONFLICT, "FRAUD_ANALYSIS_IN_PROGRESS", "A fraud analysis is already running for this cheque.");
        }
        UUID runId = run.getId();
        try {
            executor.execute(() -> process(runId, user.getId()));
        } catch (RejectedExecutionException e) {
            fail(runId, user.getId(), "FRAUD_BUSY");
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "FRAUD_BUSY", "Fraud analysis is busy. Please try again shortly.");
        }
        return view(run, List.of(), List.of(), false);
    }

    void process(UUID runId, UUID userId) {
        try {
            FraudAnalysisRun run = runs.findById(runId).orElseThrow();
            UUID chequeId = run.getChequeId();
            List<ModuleResult> results = engine.run(chequeId, data);
            PriorityCalculator.Outcome band = calculator.calculate(results);
            var m5 = data.latestValidation(chequeId);
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("ocrConfidence", data.ocrConfidence(chequeId)); // shown beside the findings, never combined with them
            context.put("validation", m5.map(s -> (Object) Map.of("runNumber", s.runNumber(), "overall", String.valueOf(s.overall()), "criticalFailure", s.criticalFailure(),
                    "manualReviewRequired", s.manualReviewRequired())).orElse(null));
            List<Map<String, String>> notAssessed = results.stream().filter(r -> r.status() == ModuleStatus.NOT_ASSESSED || r.status() == ModuleStatus.ERROR)
                    .map(r -> Map.of("module", r.module().name(), "reason", String.valueOf(r.reasonCode()))).toList();
            OffsetDateTime ocrAt = data.ocrProcessedAt(chequeId);
            UUID m5Id = m5.map(FraudData.M5Snapshot::runId).orElse(null);

            tx.executeWithoutResult(s -> {
                FraudAnalysisRun r = runs.findById(runId).orElseThrow();
                for (ModuleResult m : results) {
                    moduleRows.save(new FraudModuleResultRow(runId, m.module().name(), m.status().name(), m.reasonCode(), (int) m.durationMs(), engine.version(m.module()),
                            mapper.writeValueAsString(m.limitations()), mapper.writeValueAsString(m.measurements())));
                    for (Finding f : m.findings()) {
                        findingRows.save(new FraudFindingRow(runId, f.module().name(), f.tier().name(), f.code(), f.strength() == null ? null : f.strength().name(),
                                mapper.writeValueAsString(f.evidence()), mapper.writeValueAsString(f.regions()), mapper.writeValueAsString(f.references()), mapper.writeValueAsString(f.detail())));
                    }
                }
                r.complete(band.priority().name(), mapper.writeValueAsString(band.contributions()), mapper.writeValueAsString(notAssessed), mapper.writeValueAsString(context), ocrAt, m5Id);
                runs.save(r);
                Map<String, String> statuses = new LinkedHashMap<>();
                results.forEach(m -> statuses.put(m.module().name(), m.status().name()));
                audit.save(new AuditLog("CHEQUE", chequeId, "FRAUD_ANALYSIS_COMPLETED", userId,
                        mapper.writeValueAsString(Map.of("runNumber", r.getRunNumber(), "reviewPriority", band.priority().name(), "modules", statuses)), null));
            });
        } catch (RuntimeException e) {
            log.error("fraud analysis failed run={} type={}", runId, e.getClass().getSimpleName()); // class only, never content
            fail(runId, userId, "FRAUD_ANALYSIS_ERROR");
        }
    }

    private void fail(UUID runId, UUID userId, String code) {
        try {
            tx.executeWithoutResult(s -> runs.findById(runId).ifPresent(r -> {
                r.fail(code);
                runs.save(r);
                audit.save(new AuditLog("CHEQUE", r.getChequeId(), "FRAUD_ANALYSIS_FAILED", userId, "{\"errorCode\":\"%s\"}".formatted(code), null));
            }));
        } catch (RuntimeException e) {
            log.error("could not record fraud analysis failure run={} type={}", runId, e.getClass().getSimpleName());
        }
    }

    // ---- neutral stage status (every role; no indicator, evidence or reason detail) ----------------------------------
    public record StageStatus(String status, String reason) {}

    public record Stages(StageStatus m6, StageStatus m7, boolean autoAfterValidation) {}

    private static final List<FraudModule> M6_MODULES = List.of(FraudModule.TAMPERING, FraudModule.DUPLICATE, FraudModule.SIGNATURE, FraudModule.PATTERNS);

    /** PENDING | PROCESSING | COMPLETED | FAILED | DISABLED | INSUFFICIENT_DATA, derived only from what was stored. Not audited: it carries no evidence. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    public Stages stages(UUID chequeId, boolean autoAfterValidation) {
        ocrSource.cheque(chequeId);
        var run = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).orElse(null);
        List<FraudModuleResultRow> rows = run == null ? List.of() : moduleRows.findByRunId(run.getId());
        List<FraudFindingRow> findings = run == null ? List.of() : findingRows.findByRunId(run.getId());
        return new Stages(stage(M6_MODULES, run, rows, findings), stage(List.of(FraudModule.ANOMALY), run, rows, findings), autoAfterValidation);
    }

    private StageStatus stage(List<FraudModule> group, FraudAnalysisRun run, List<FraudModuleResultRow> rows, List<FraudFindingRow> findings) {
        List<FraudModule> on = group.stream().filter(props::enabled).toList();
        if (on.isEmpty()) return new StageStatus("DISABLED", "MODULE_DISABLED");
        if (run == null) return new StageStatus("PENDING", null);
        if ("RUNNING".equals(run.getStatus())) return new StageStatus("PROCESSING", null);
        if ("FAILED".equals(run.getStatus())) return new StageStatus("FAILED", "FRAUD_ANALYSIS_ERROR");
        List<FraudModuleResultRow> mine = rows.stream().filter(r -> on.stream().anyMatch(m -> m.name().equals(r.getModule()))).toList();
        if (mine.isEmpty()) return new StageStatus("PENDING", "NOT_RUN_SINCE_ENABLED");
        if (mine.stream().anyMatch(r -> "ERROR".equals(r.getStatus()))) return new StageStatus("FAILED", "MODULE_ERROR");
        boolean insufficient = findings.stream().anyMatch(f -> on.stream().anyMatch(m -> m.name().equals(f.getModule())) && f.getCode() != null && f.getCode().startsWith("INSUFFICIENT_"));
        if (insufficient) return new StageStatus("INSUFFICIENT_DATA", "INSUFFICIENT_HISTORY");
        if (mine.stream().noneMatch(r -> "COMPLETED".equals(r.getStatus()))) { // every enabled module was inconclusive or not assessed: never shown as "completed"
            return new StageStatus("NOT_ASSESSED", mine.get(0).getReasonCode() == null ? "INCONCLUSIVE" : mine.get(0).getReasonCode());
        }
        return new StageStatus("COMPLETED", null);
    }

    // ---- reads --------------------------------------------------------------------------------------------------
    /** Detail read: ADMIN/REVIEWER only (enforced in the controller). Every view is audited. */
    public RunView latest(UUID chequeId, String username, String ip) {
        ocrSource.cheque(chequeId);
        auditView(chequeId, username, ip, "FRAUD_EVIDENCE_VIEWED");
        return runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId)
                .map(r -> view(r, moduleRows.findByRunId(r.getId()), findingRows.findByRunId(r.getId()), isStale(r))).orElse(RunView.notRun(chequeId));
    }

    public List<RunView> history(UUID chequeId, String username, String ip) {
        ocrSource.cheque(chequeId);
        auditView(chequeId, username, ip, "FRAUD_EVIDENCE_VIEWED");
        List<FraudAnalysisRun> all = runs.findByChequeIdOrderByRunNumberDesc(chequeId);
        return all.stream().map(r -> view(r, moduleRows.findByRunId(r.getId()), findingRows.findByRunId(r.getId()), r == all.get(0) && isStale(r))).toList();
    }

    /** Neutral status for everyone (including OPERATOR): no indicator, module or reason detail. */
    public ReferralView referral(UUID chequeId) {
        ocrSource.cheque(chequeId);
        FraudAnalysisRun latest = runs.findFirstByChequeIdOrderByRunNumberDesc(chequeId).orElse(null);
        if (latest == null) return new ReferralView(chequeId, "NOT_ANALYSED");
        if ("RUNNING".equals(latest.getStatus())) return new ReferralView(chequeId, "IN_PROGRESS");
        FraudAnalysisRun done = "COMPLETED".equals(latest.getStatus()) ? latest : runs.findFirstByChequeIdAndStatusOrderByRunNumberDesc(chequeId, "COMPLETED").orElse(null);
        if (done == null) return new ReferralView(chequeId, "NOT_ANALYSED");
        boolean anyAssessed = moduleRows.findByRunId(done.getId()).stream().anyMatch(m -> !"NOT_ASSESSED".equals(m.getStatus()));
        if (!anyAssessed) return new ReferralView(chequeId, "NOT_ANALYSED");
        return new ReferralView(chequeId, !"NONE_RAISED".equals(done.getReviewPriority()) ? "REFERRED_FOR_REVIEW" : "ANALYSED");
    }

    public record ImageBytes(byte[] bytes, String contentType, String extension) {}

    /**
     * The original upload, for the fraud evidence view and the OCR field highlighting. ADMIN and REVIEWER may view any cheque; an OPERATOR only a cheque
     * they uploaded themselves ({@code ownUploadsOnly}). Every view is audited, and so is a refused attempt (the audit row is committed before the 403).
     */
    public ImageBytes image(UUID chequeId, String username, String ip, boolean ownUploadsOnly) {
        Cheque c = ocrSource.cheque(chequeId);
        if (ownUploadsOnly) {
            UUID me = users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).map(u -> u.getId()).orElse(null);
            if (me == null || !me.equals(c.getUploadedBy().getId())) {
                auditView(chequeId, username, ip, "CHEQUE_IMAGE_ACCESS_DENIED");
                throw new ApiException(HttpStatus.FORBIDDEN, "IMAGE_ACCESS_DENIED", "You can only view the image of a cheque you uploaded.");
            }
        }
        auditView(chequeId, username, ip, "CHEQUE_IMAGE_VIEWED");
        String ext = c.getContentType().equals("application/pdf") ? "pdf" : c.getContentType().equals("image/png") ? "png" : "jpg";
        return new ImageBytes(storage.read(c.getImagePath()), c.getContentType(), ext);
    }

    private void auditView(UUID chequeId, String username, String ip, String action) {
        users.findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username).ifPresent(u -> audit.save(new AuditLog("CHEQUE", chequeId, action, u.getId(), null, ip)));
    }

    private boolean isStale(FraudAnalysisRun r) {
        if (!"COMPLETED".equals(r.getStatus())) return false;
        UUID currentM5 = data.latestValidation(r.getChequeId()).map(FraudData.M5Snapshot::runId).orElse(null);
        return !Objects.equals(r.getOcrProcessedAt(), data.ocrProcessedAt(r.getChequeId())) || !Objects.equals(r.getM5RunId(), currentM5);
    }

    private RunView view(FraudAnalysisRun r, List<FraudModuleResultRow> modules, List<FraudFindingRow> findings, boolean stale) {
        List<ModuleView> mv = modules.stream().sorted(Comparator.comparing(m -> FraudModule.valueOf(m.getModule())))
                .map(m -> new ModuleView(m.getModule(), m.getStatus(), m.getReasonCode(), json(m.getLimitations()), json(m.getMeasurements()), m.getDurationMs(), m.getModuleVersion())).toList();
        List<FindingView> fv = findings.stream()
                .sorted(Comparator.comparing((FraudFindingRow f) -> FraudModule.valueOf(f.getModule())).thenComparing(FraudFindingRow::getTier).thenComparing(FraudFindingRow::getCode))
                .map(f -> new FindingView(f.getModule(), f.getTier(), f.getCode(), f.getStrength(), json(f.getEvidence()), json(f.getRegions()), json(f.getRefs()), json(f.getDetail()))).toList();
        return new RunView(r.getChequeId(), r.getRunNumber(), r.getStatus(), r.getErrorCode(), r.getReviewPriority(), json(r.getPriorityContributions()), mv, fv,
                json(r.getModulesNotAssessed()), json(r.getContext()), stale, r.getStartedAt(), r.getCompletedAt(), FraudDtos.NOTICE);
    }

    private JsonNode json(String s) { return s == null ? null : mapper.readTree(s); }

    private String configHash() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsString(props).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
