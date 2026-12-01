package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.AccountResolution;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationRule;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 5.2 Account status. Uses only the operator-confirmed account; the OCR account number is a suggestion, never an input. */
@Component
public class AccountStatusRule implements ValidationRule {
    @Override public RuleId id() { return RuleId.ACCOUNT_STATUS; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.ACCOUNT, Input.BANKING_DATA); }

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        AccountResolution a = ctx.account();
        Evidence acct = RuleSupport.account(ctx);
        Map<String, Object> hint = Map.of("suggestionAvailable", a.suggestionAvailable());
        return switch (a.status()) {
            case NOT_CONFIRMED, MARKED_UNREADABLE, AMBIGUOUS, BANKING_UNAVAILABLE ->
                    RuleResult.inconclusive(id(), List.of(a.reasonCode()), List.of(acct), hint);
            case NOT_FOUND -> RuleResult.fail(id(), ctx.failSeverity(id(), true), List.of("ACCOUNT_NOT_FOUND"),
                    List.of(acct, Evidence.ref("accountRecord", EvidenceSource.AUTHORITATIVE_DATA)), List.of(), Map.of());
            case RESOLVED -> {
                List<Evidence> ev = List.of(acct, Evidence.ref("accountRecord", EvidenceSource.AUTHORITATIVE_DATA));
                yield switch (a.account().status()) {
                    case "ACTIVE" -> RuleResult.pass(id(), List.of(), ev, Map.of());
                    case "CLOSED" -> RuleResult.fail(id(), ctx.failSeverity(id(), true), List.of("ACCOUNT_CLOSED"), ev, List.of(), Map.of());
                    case "FROZEN" -> RuleResult.fail(id(), ctx.failSeverity(id(), true), List.of("ACCOUNT_FROZEN"), ev, List.of(), Map.of());
                    default -> RuleResult.error(id());
                };
            }
        };
    }
}
