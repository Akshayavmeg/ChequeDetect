package com.massmutual.cheque.admin;

import com.massmutual.cheque.dto.ChequeResponse;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeFieldConfirmationRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.core.env.Environment;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Read-only reporting, audit, user and settings views (nothing here writes, changes a flag or returns a secret).
 * Aggregates are computed by the database over ALL cheques, never over a page.
 */
@RestController
@RequestMapping("/api/v1")
public class AdminApi {
    public record Overview(long totalCheques, Map<String, Long> byStatus, List<Day> uploadsPerDay, int days, Map<String, Long> reviewCasesByStatus,
                           Map<String, Long> fraudChequesByPriority, long fraudRunsTotal, Map<String, Long> decisionChequesByRecommendation, Double avgOcrSeconds, long ocrDurationSamples, String timeZone,
                           Map<String, Boolean> modulesEnabled) {}
    public record Day(LocalDate day, long count) {}
    public record AuditRow(UUID id, String entityType, UUID entityId, String action, String actor, String ipAddress, OffsetDateTime createdAt) {}
    public record AuditPage(List<AuditRow> content, int page, int size, long totalElements, int totalPages, List<String> actions) {}
    public record UserRow(UUID id, String username, String email, String role, boolean active, OffsetDateTime createdAt) {}
    public record Setting(String group, String key, String value) {}
    public record SearchHit(ChequeResponse cheque, String matchedOn) {}

    /** Whitelist: only these keys can ever be shown, so no secret (JWT secret, API keys, DB password) can leak through this endpoint. */
    private static final List<String[]> SETTINGS = List.of(
            new String[] {"Experimental OCR (all ship off)", "app.ocr.dual.enabled"}, new String[] {"Experimental OCR (all ship off)", "app.ocr.yolo.enabled"},
            new String[] {"Experimental OCR (all ship off)", "app.ocr.enhance.enabled"}, new String[] {"Experimental OCR (all ship off)", "app.ocr.enhance.preprocessing-enabled"},
            new String[] {"Experimental OCR (all ship off)", "app.ocr.enhance.tesseract-enabled"},
            new String[] {"Fraud modules (all ship off)", "app.fraud.modules.TAMPERING"}, new String[] {"Fraud modules (all ship off)", "app.fraud.modules.DUPLICATE"},
            new String[] {"Fraud modules (all ship off)", "app.fraud.modules.SIGNATURE"}, new String[] {"Fraud modules (all ship off)", "app.fraud.modules.PATTERNS"},
            new String[] {"Fraud modules (all ship off)", "app.fraud.modules.ANOMALY"},
            new String[] {"Risk recommendation", "app.decision.enabled"}, new String[] {"Risk recommendation", "app.decision.policy-version"},
            new String[] {"Risk recommendation", "app.decision.approval-policy-confirmed"},
            new String[] {"Validation policy", "app.validation.time-zone"}, new String[] {"Validation policy", "app.validation.date-policy.validity-months"},
            new String[] {"Validation policy", "app.validation.min-field-confidence"}, new String[] {"Validation policy", "app.validation.payee-match-threshold"},
            new String[] {"Validation policy", "app.validation.payee-partial-threshold"}, new String[] {"Validation policy", "app.validation.policy-confirmed.CHEQUE_DATE"},
            new String[] {"Validation policy", "app.validation.policy-confirmed.CHEQUE_SERIES"}, new String[] {"Validation policy", "app.validation.policy-confirmed.ACCOUNT_STATUS"},
            new String[] {"Validation policy", "app.validation.policy-confirmed.DUPLICATE"},
            new String[] {"Platform", "app.banking.provider"}, new String[] {"Platform", "app.jwt.expiration-seconds"}, new String[] {"Platform", "app.storage.max-file-bytes"});

    private final EntityManager em;
    private final ChequeRepository cheques;
    private final ChequeFieldConfirmationRepository confirmations;
    private final AuditLogRepository audit;
    private final UserRepository users;
    private final Environment env;

    public AdminApi(EntityManager em, ChequeRepository cheques, ChequeFieldConfirmationRepository confirmations, AuditLogRepository audit, UserRepository users, Environment env) {
        this.em = em; this.cheques = cheques; this.confirmations = confirmations; this.audit = audit; this.users = users; this.env = env;
    }

    private Map<String, Long> grouped(String jpql) {
        Map<String, Long> out = new TreeMap<>();
        for (Object[] r : em.createQuery(jpql, Object[].class).getResultList()) if (r[0] != null) out.put(String.valueOf(r[0]), (Long) r[1]);
        return out;
    }

    @GetMapping("/stats/overview")
    @Transactional(readOnly = true)
    public Overview overview(@RequestParam(defaultValue = "7") int days) {
        int d = Math.min(Math.max(days, 1), 90);
        ZoneId zone = ZoneId.of(env.getProperty("app.validation.time-zone", "UTC"));
        LocalDate today = LocalDate.now(zone);
        Map<LocalDate, Long> perDay = new HashMap<>();
        OffsetDateTime since = today.minusDays(d - 1L).atStartOfDay(zone).toOffsetDateTime();
        for (OffsetDateTime t : em.createQuery("select c.uploadedAt from Cheque c where c.uploadedAt >= :s", OffsetDateTime.class).setParameter("s", since).getResultList())
            perDay.merge(t.atZoneSameInstant(zone).toLocalDate(), 1L, Long::sum);
        List<Day> series = new ArrayList<>();
        for (int i = d - 1; i >= 0; i--) series.add(new Day(today.minusDays(i), perDay.getOrDefault(today.minusDays(i), 0L)));
        Map<String, Long> byStatus = grouped("select c.status, count(c) from Cheque c group by c.status");
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();

        // OCR duration = start of the cheque's latest OCR run to its saved result, successful reads only, newest 1000 cheques. ocr_extractions has one row per cheque and a retry
        // rewrites both timestamps together, so a retried cheque contributes only its latest run (earlier failed attempts are not counted, and nothing is understated).
        long nanos = 0; long n = 0;
        for (Object[] r : em.createQuery("select c.ocrStartedAt, e.processedAt from Cheque c, OcrExtraction e where e.chequeId = c.id and e.errorCode is null and c.ocrStartedAt is not null and e.processedAt is not null order by e.processedAt desc", Object[].class).setMaxResults(1000).getResultList()) {
            Duration dur = Duration.between((OffsetDateTime) r[0], (OffsetDateTime) r[1]);
            if (!dur.isNegative()) { nanos += dur.toNanos(); n++; }
        }
        Map<String, Boolean> modules = new LinkedHashMap<>();
        for (String m : List.of("TAMPERING", "DUPLICATE", "SIGNATURE", "PATTERNS", "ANOMALY")) modules.put(m, env.getProperty("app.fraud.modules." + m, Boolean.class, false));
        modules.put("DECISION", env.getProperty("app.decision.enabled", Boolean.class, false));
        return new Overview(total, byStatus, series, d,
                grouped("select r.status, count(r) from ManualReviewCase r group by r.status"),
                // one count per cheque: the priority of that cheque's latest COMPLETED run (older runs are history, not extra alerts)
                grouped("select r.reviewPriority, count(r) from FraudAnalysisRun r where r.status = 'COMPLETED' and r.runNumber = (select max(r2.runNumber) from FraudAnalysisRun r2 where r2.chequeId = r.chequeId and r2.status = 'COMPLETED') group by r.reviewPriority"),
                em.createQuery("select count(r) from FraudAnalysisRun r where r.status = 'COMPLETED'", Long.class).getSingleResult(),
                grouped("select r.recommendation, count(r) from DecisionRun r where r.status = 'COMPLETED' and r.runNumber = (select max(r2.runNumber) from DecisionRun r2 where r2.chequeId = r.chequeId and r2.status = 'COMPLETED') group by r.recommendation"),
                n == 0 ? null : nanos / n / 1e9, n, zone.getId(), modules);
    }

    @GetMapping("/audit-logs")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public AuditPage auditLogs(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size,
                               @RequestParam(required = false) String action, @RequestParam(required = false) String entityType) {
        Specification<AuditLog> spec = (root, q, cb) -> {
            List<jakarta.persistence.criteria.Predicate> p = new ArrayList<>();
            if (action != null && !action.isBlank()) p.add(cb.equal(root.get("action"), action));
            if (entityType != null && !entityType.isBlank()) p.add(cb.equal(root.get("entityType"), entityType));
            return cb.and(p.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        var result = audit.findAll(spec, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100), Sort.by(Sort.Direction.DESC, "createdAt")));
        Map<UUID, String> names = new HashMap<>();
        for (User u : users.findAllById(result.getContent().stream().map(AuditLog::getPerformedBy).filter(java.util.Objects::nonNull).toList())) names.put(u.getId(), u.getUsername());
        // newValue is deliberately not returned: it can hold financial values; the entity id and action identify the event.
        List<AuditRow> rows = result.getContent().stream().map(a -> new AuditRow(a.getId(), a.getEntityType(), a.getEntityId(), a.getAction(),
                a.getPerformedBy() == null ? null : names.getOrDefault(a.getPerformedBy(), "unknown user"), a.getIpAddress(), a.getCreatedAt())).toList();
        return new AuditPage(rows, result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages(), audit.distinctActions());
    }

    @GetMapping("/admin/users")
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<UserRow> users() { // never includes the password hash
        return users.findAll(Sort.by("username")).stream().map(u -> new UserRow(u.getId(), u.getUsername(), u.getEmail(), u.getRole().name(), u.isActive(), u.getCreatedAt())).toList();
    }

    @GetMapping("/admin/settings")
    @PreAuthorize("hasRole('ADMIN')")
    public List<Setting> settings() {
        return SETTINGS.stream().map(s -> new Setting(s[0], s[1], String.valueOf(env.getProperty(s[1], "not set")))).toList();
    }

    /** By file name, uploader or reference (cheque id) for every role; by confirmed payee or the last digits of a confirmed account only for ADMIN and REVIEWER. */
    @GetMapping("/cheques/search")
    @Transactional(readOnly = true)
    public List<SearchHit> search(@RequestParam String q, Authentication auth) {
        // LIKE wildcards typed by the user are matched literally (file names contain underscores), so escape them rather than strip them
        String term = q.trim().toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        if (term.length() < 2) return List.of();
        boolean financial = auth.getAuthorities().stream().anyMatch(a -> Set.of("ROLE_ADMIN", "ROLE_REVIEWER").contains(a.getAuthority()));
        Map<UUID, SearchHit> hits = new LinkedHashMap<>();
        var limit = PageRequest.of(0, 20);
        for (Cheque c : cheques.search("%" + term + "%", limit)) hits.put(c.getId(), new SearchHit(toResponse(c), "File, uploader or reference"));
        if (financial) {
            List<UUID> ids = new ArrayList<>(confirmations.chequeIdsByConfirmedValue("PAYEE_NAME", "%" + term + "%", limit));
            Set<UUID> payeeIds = Set.copyOf(ids);
            if (term.matches("\\d{4,}")) ids.addAll(confirmations.chequeIdsByConfirmedValue("ACCOUNT_NUMBER", "%" + term, limit));
            ids.removeAll(hits.keySet());
            if (!ids.isEmpty())
                for (Cheque c : cheques.findAllWithUploader(ids)) hits.putIfAbsent(c.getId(), new SearchHit(toResponse(c), payeeIds.contains(c.getId()) ? "Confirmed payee" : "Account ending " + term.substring(Math.max(0, term.length() - 4)).replace("\\", "")));
        }
        return hits.values().stream().limit(20).toList();
    }

    private static ChequeResponse toResponse(Cheque c) {
        return new ChequeResponse(c.getId(), c.getStatus(), c.getOriginalFilename(), c.getContentType(), c.getFileSizeBytes(), c.getUploadedBy().getUsername(), c.getUploadedAt());
    }
}
