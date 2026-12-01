package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.DuplicateLookup;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.Outcome;
import com.massmutual.cheque.validation.OcrView;
import com.massmutual.cheque.validation.Reference;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.Severity;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationRule;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 5.5 Duplicate detection: exactly two checks. (a) exact file SHA-256 against other cheques; (b) cheque reference within
 * this system (bank code + confirmed account + cheque number) against other cheques' latest completed runs.
 * An INCONCLUSIVE (b) never masks a FAIL from (a). Bank-register and perceptual-hash checks are deferred (D-1, D-2).
 */
@Component
public class DuplicateRule implements ValidationRule {
    static final int LIMIT = 10;

    @Override public RuleId id() { return RuleId.DUPLICATE; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.FILE_SHA256, Input.CHEQUE_NUMBER, Input.BANK_NAME, Input.ACCOUNT, Input.BANKING_DATA); }

    /** Result of one sub-check. */
    private record Sub(Outcome outcome, List<String> codes, List<Evidence> evidence, List<Reference> refs, Map<String, Object> detail) {}

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        Sub a = checkFile(ctx);
        Sub b = checkReference(ctx);
        boolean aFail = a.outcome() == Outcome.FAIL, bFail = b.outcome() == Outcome.FAIL;

        List<String> codes = new ArrayList<>(a.codes());
        List<Evidence> ev = new ArrayList<>(a.evidence());
        // a non-contributing sub-check stays visible but informational, so its missing inputs cannot downgrade the other's FAIL
        if (aFail && !bFail) {
            codes.addAll(b.codes());
            b.evidence().forEach(e -> ev.add(e.asInfo()));
        } else {
            codes.addAll(b.codes());
            ev.addAll(b.evidence());
        }
        List<Reference> refs = new ArrayList<>(a.refs());
        refs.addAll(b.refs());
        Map<String, Object> detail = new HashMap<>(a.detail());
        detail.putAll(b.detail());

        if (aFail || bFail) {
            Severity sev = bFail ? ctx.failSeverity(id(), true) : Severity.WARNING; // CRITICAL only for (b), only per P4
            return RuleResult.fail(id(), sev, codes, ev, refs, detail);
        }
        if (b.outcome() == Outcome.INCONCLUSIVE) return RuleResult.inconclusive(id(), codes, ev, detail);
        return RuleResult.pass(id(), codes, ev, detail);
    }

    private Sub checkFile(ValidationContext ctx) {
        List<UUID> same = ctx.duplicates().chequesWithSameSha(ctx.fileSha256(), ctx.chequeId(), LIMIT);
        List<Evidence> ev = List.of(Evidence.in("fileSha256", EvidenceSource.INTERNAL_RECORD), Evidence.ref("otherChequeRecords", EvidenceSource.INTERNAL_RECORD));
        if (same.isEmpty()) return new Sub(Outcome.PASS, List.of(), ev, List.of(), Map.of());
        List<Reference> refs = same.stream().map(id -> new Reference("CHEQUE", id.toString(), "FILE_SHA256")).toList();
        return new Sub(Outcome.FAIL, List.of("DUPLICATE_FILE_SHA256"), ev, refs, Map.of());
    }

    private Sub checkReference(ValidationContext ctx) {
        OcrView.Field num = ctx.ocr().field("chequeNumber");
        List<Evidence> ev = new ArrayList<>(List.of(RuleSupport.chequeNumber(ctx), RuleSupport.account(ctx)));
        List<String> codes = new ArrayList<>();
        if (!num.detected()) codes.add("CHEQUE_NUMBER_MISSING");
        codes.addAll(RuleSupport.accountReason(ctx.account()));
        if (!codes.isEmpty()) return new Sub(Outcome.INCONCLUSIVE, codes, ev, List.of(), Map.of());

        String bankCode = ctx.account().account().bankCode();
        String ref = ctx.account().account().accountRef();
        ev.add(Evidence.in("bankCode", EvidenceSource.AUTHORITATIVE_DATA));
        List<DuplicateLookup.RunMatch> matches = ctx.duplicates().runsWithReference(ctx.chequeId(), bankCode, ref, num.value(), LIMIT);

        if (ctx.chequeNumberFlagged()) { // unreliable number: indicative only
            return new Sub(Outcome.INCONCLUSIVE, List.of("CHEQUE_NUMBER_LOW_RELIABILITY"), ev, List.of(), Map.of("indicativeMatch", !matches.isEmpty()));
        }
        ev.add(Evidence.ref("priorChequeRuns", EvidenceSource.INTERNAL_RECORD));
        List<DuplicateLookup.RunMatch> trusted = matches.stream().filter(DuplicateLookup.RunMatch::reliable).toList();
        if (!trusted.isEmpty()) {
            List<Reference> refs = trusted.stream().map(m -> new Reference("CHEQUE", m.chequeId().toString(), "CHEQUE_REFERENCE")).toList();
            return new Sub(Outcome.FAIL, List.of("DUPLICATE_CHEQUE_REFERENCE"), ev, refs, Map.of());
        }
        if (!matches.isEmpty()) { // only prior runs whose own number was unreliable: untrusted reference
            return new Sub(Outcome.INCONCLUSIVE, List.of("PRIOR_CHEQUE_NUMBER_UNRELIABLE"), ev, List.of(), Map.of("indicativeMatch", true));
        }
        return new Sub(Outcome.PASS, List.of(), ev, List.of(), Map.of());
    }
}
