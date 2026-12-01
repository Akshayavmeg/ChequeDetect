package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationStatus;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.PolicyInfo;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationProperties;
import com.massmutual.cheque.validation.ValidationRule;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 5.3 Issue date vs business date. The policy (validity months, future-dated treatment, tolerance) is configuration and,
 * until MassMutual confirms it, a development assumption: FAILs stay WARNING and manual review stays on.
 * Terms: issue date = the confirmed date; business date = clock date; future-dated; expired.
 */
@Component
public class ChequeDateRule implements ValidationRule {
    @Override public RuleId id() { return RuleId.CHEQUE_DATE; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.DATE); }

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        ValidationProperties.DatePolicy p = ctx.props().datePolicy();
        boolean policyConfirmed = ctx.props().confirmed(RuleId.CHEQUE_DATE);
        PolicyInfo policy = new PolicyInfo(p.id(), policyConfirmed ? "CONFIRMED" : "DEVELOPMENT_ASSUMPTION");
        Evidence date = RuleSupport.confirmed(ctx, ConfirmField.CHEQUE_DATE, "chequeDate", "chequeDate");
        Evidence ref = Evidence.ref("datePolicy", EvidenceSource.SYSTEM_CLOCK_CONFIG);
        ValidationContext.Confirmed c = ctx.confirmation(ConfirmField.CHEQUE_DATE);

        RuleResult r;
        if (!c.status().hasValue()) {
            String code = c.status() == ConfirmationStatus.MARKED_UNREADABLE ? "CHEQUE_DATE_MARKED_UNREADABLE" : "CHEQUE_DATE_NOT_CONFIRMED";
            r = RuleResult.inconclusive(id(), List.of(code), List.of(date), Map.of("ocrDateAvailable", ctx.ocr().field("chequeDate").detected()));
        } else {
            LocalDate issue;
            try {
                issue = LocalDate.parse(c.value());
            } catch (DateTimeParseException e) {
                return RuleResult.error(id()).withPolicy(policy);
            }
            LocalDate today = ctx.businessDate();
            boolean future = issue.isAfter(today.plusDays(p.toleranceDays()));
            boolean expired = today.isAfter(issue.plusMonths(p.validityMonths()));
            List<Evidence> ev = List.of(date, ref);
            if (future && !p.futureDatedAllowed()) {
                r = RuleResult.fail(id(), ctx.failSeverity(id(), false), List.of("CHEQUE_FUTURE_DATED"), ev, List.of(), Map.of());
            } else if (expired) {
                r = RuleResult.fail(id(), ctx.failSeverity(id(), false), List.of("CHEQUE_EXPIRED"), ev, List.of(), Map.of());
            } else {
                r = RuleResult.pass(id(), List.of(), ev, Map.of());
            }
        }
        r = r.withPolicy(policy);
        if (!policyConfirmed) { // P5: review stays on while the policy is only an assumption
            List<String> codes = new ArrayList<>(r.codes());
            codes.add("DATE_POLICY_UNCONFIRMED");
            r = new RuleResult(r.rule(), r.outcome(), r.severity(), codes, true, r.evidence(), r.policy(), r.references(), r.detail());
        }
        return r;
    }
}
