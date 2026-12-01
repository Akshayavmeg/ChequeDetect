package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.ConfirmField;
import com.massmutual.cheque.validation.ConfirmationStatus;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.NameMatcher;
import com.massmutual.cheque.validation.OcrView;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationRule;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * 5.4 Payee match. Expected payees come only from the operator and/or the account's permitted-payee list - never invented.
 * Only an operator-confirmed cheque payee can PASS/FAIL; an unconfirmed OCR payee yields INCONCLUSIVE with an indicative score.
 * Never CRITICAL. Names are never stored or logged, only the similarity score.
 */
@Component
public class PayeeMatchRule implements ValidationRule {
    @Override public RuleId id() { return RuleId.PAYEE_MATCH; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.PAYEE, Input.EXPECTED_PAYEE, Input.ACCOUNT, Input.BANKING_DATA); }

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        List<String> expected = new ArrayList<>();
        List<Evidence> ev = new ArrayList<>();
        Map<String, Object> detail = new HashMap<>();

        ValidationContext.Confirmed exp = ctx.confirmation(ConfirmField.EXPECTED_PAYEE);
        if (exp.status().hasValue()) {
            expected.add(exp.value());
            ev.add(Evidence.ref("expectedPayee", EvidenceSource.OPERATOR_PROVIDED));
        }
        if (ctx.account().resolved()) {
            try {
                List<String> permitted = ctx.banking().permittedPayees(ctx.account().account().accountRef());
                if (!permitted.isEmpty()) {
                    expected.addAll(permitted);
                    ev.add(Evidence.ref("permittedPayees", EvidenceSource.AUTHORITATIVE_DATA));
                }
            } catch (BankingDataUnavailableException e) {
                detail.put("permittedListUnavailable", true); // the operator's expected payee (if any) is still used
            }
        }
        if (expected.isEmpty()) {
            return RuleResult.notApplicable(id(), List.of("PAYEE_NO_EXPECTED_VALUE"), List.of()).withManualReview(false);
        }

        ValidationContext.Confirmed payee = ctx.confirmation(ConfirmField.PAYEE_NAME);
        Evidence payeeEv = RuleSupport.confirmed(ctx, ConfirmField.PAYEE_NAME, "payeeName", "payeeName");
        ev.add(0, payeeEv);

        if (payee.status().hasValue()) {
            double sim = expected.stream().mapToDouble(e -> NameMatcher.similarity(payee.value(), e)).max().orElse(0);
            detail.put("similarity", RuleSupport.round2(sim));
            if (sim >= ctx.props().payeeMatchThreshold()) return RuleResult.pass(id(), List.of(), ev, detail);
            String code = sim >= ctx.props().payeePartialThreshold() ? "PAYEE_PARTIAL_MATCH" : "PAYEE_MISMATCH";
            return RuleResult.fail(id(), ctx.failSeverity(id(), false), List.of(code), ev, List.of(), detail);
        }
        if (payee.status() == ConfirmationStatus.MARKED_UNREADABLE) {
            return RuleResult.inconclusive(id(), List.of("PAYEE_MARKED_UNREADABLE"), ev, detail);
        }
        // unconfirmed: the OCR reading is only indicative
        List<String> codes = new ArrayList<>(List.of("PAYEE_NOT_CONFIRMED"));
        OcrView.Field o = ctx.ocr().field("payeeName");
        if (o.detected()) {
            double sim = expected.stream().mapToDouble(e -> NameMatcher.similarity(o.value(), e)).max().orElse(0);
            detail.put("indicativeSimilarity", RuleSupport.round2(sim));
            if (sim < ctx.props().payeePartialThreshold()) codes.add("PAYEE_POSSIBLE_MISMATCH_UNCONFIRMED");
        }
        return RuleResult.inconclusive(id(), codes, ev, detail);
    }
}
