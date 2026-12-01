package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.OcrView;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationRule;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import com.massmutual.cheque.validation.banking.ChequeBook;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** 5.1 Cheque number against the cheque books issued to the operator-confirmed account. */
@Component
public class ChequeSeriesRule implements ValidationRule {
    @Override public RuleId id() { return RuleId.CHEQUE_SERIES; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.CHEQUE_NUMBER, Input.BANK_NAME, Input.ACCOUNT, Input.BANKING_DATA); }

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        OcrView.Field num = ctx.ocr().field("chequeNumber");
        List<Evidence> ev = new ArrayList<>(List.of(RuleSupport.chequeNumber(ctx), RuleSupport.account(ctx)));

        List<String> codes = new ArrayList<>();
        if (!num.detected()) codes.add("CHEQUE_NUMBER_MISSING");
        codes.addAll(RuleSupport.accountReason(ctx.account()));
        if (!codes.isEmpty()) return RuleResult.inconclusive(id(), codes, ev, Map.of());

        List<ChequeBook> books;
        try {
            books = ctx.banking().chequeBooks(ctx.account().account().accountRef());
        } catch (BankingDataUnavailableException e) {
            return RuleResult.inconclusive(id(), List.of("BANKING_DATA_UNAVAILABLE"), ev, Map.of());
        }
        ev.add(Evidence.ref("chequeBooks", EvidenceSource.AUTHORITATIVE_DATA));
        String n = num.value();
        boolean cancelled = books.stream().anyMatch(b -> "CANCELLED".equals(b.status()) && b.contains(n));
        boolean issued = books.stream().anyMatch(b -> "ISSUED".equals(b.status()) && b.contains(n));

        if (ctx.chequeNumberFlagged()) { // unreliable number: indicative only, never PASS/FAIL
            return RuleResult.inconclusive(id(), List.of("CHEQUE_NUMBER_LOW_RELIABILITY"), ev, Map.of("inRange", issued && !cancelled));
        }
        if (cancelled) return RuleResult.fail(id(), ctx.failSeverity(id(), true), List.of("CHEQUE_SERIES_CANCELLED"), ev, List.of(), Map.of());
        if (issued) return RuleResult.pass(id(), List.of(), ev, Map.of());
        return RuleResult.fail(id(), ctx.failSeverity(id(), true), List.of("CHEQUE_NUMBER_OUT_OF_SERIES"), ev, List.of(), Map.of());
    }
}
