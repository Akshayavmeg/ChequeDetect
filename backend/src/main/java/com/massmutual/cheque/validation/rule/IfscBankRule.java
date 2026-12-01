package com.massmutual.cheque.validation.rule;

import com.massmutual.cheque.validation.AccountResolution;
import com.massmutual.cheque.validation.Evidence;
import com.massmutual.cheque.validation.EvidenceSource;
import com.massmutual.cheque.validation.Input;
import com.massmutual.cheque.validation.OcrView;
import com.massmutual.cheque.validation.RuleId;
import com.massmutual.cheque.validation.RuleResult;
import com.massmutual.cheque.validation.ValidationContext;
import com.massmutual.cheque.validation.ValidationRule;
import com.massmutual.cheque.validation.banking.BankingDataUnavailableException;
import com.massmutual.cheque.validation.banking.IfscRecord;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * 5.6 IFSC reference and consistency. Strict format only (never the relaxed rule). Never CRITICAL. The OCR bank-name
 * proxy is informational: it can add BANK_NAME_NOT_CORROBORATED but never produces PASS or FAIL.
 */
@Component
public class IfscBankRule implements ValidationRule {
    private static final Pattern STRICT = Pattern.compile("[A-Z]{4}0[A-Z0-9]{6}");
    private static final Map<String, String> BANK_CODE = Map.of("AXIS BANK", "UTIB", "CANARA BANK", "CNRB", "ICICI BANK", "ICIC", "SYNDICATE BANK", "SYNB");

    @Override public RuleId id() { return RuleId.IFSC_BANK; }
    @Override public Set<Input> requiredInputs() { return Set.of(Input.IFSC, Input.BANK_NAME, Input.ACCOUNT, Input.BANKING_DATA); }

    @Override
    public RuleResult evaluate(ValidationContext ctx) {
        OcrView.Field f = ctx.ocr().field("ifsc");
        List<Evidence> ev = new ArrayList<>(List.of(RuleSupport.ifsc(ctx)));
        if (!f.detected()) return RuleResult.inconclusive(id(), List.of("IFSC_MISSING"), ev, Map.of());
        String ifsc = f.value();
        if (!STRICT.matcher(ifsc).matches()) return RuleResult.error(id()); // data anomaly: the backend validator already enforces this
        if (ctx.ifscFlagged()) return RuleResult.inconclusive(id(), List.of("IFSC_LOW_RELIABILITY"), ev, Map.of());

        List<String> info = new ArrayList<>();
        OcrView.Field bank = ctx.ocr().field("bankName");
        if (bank.detected()) {
            ev.add(Evidence.info("bankName", EvidenceSource.OCR_PROXY));
            if (!ifsc.substring(0, 4).equals(BANK_CODE.get(bank.value()))) info.add("BANK_NAME_NOT_CORROBORATED");
        }

        AccountResolution a = ctx.account();
        if (a.status() == AccountResolution.Status.BANKING_UNAVAILABLE) {
            return RuleResult.inconclusive(id(), List.of("BANKING_DATA_UNAVAILABLE"), ev, Map.of());
        }
        if (a.resolved()) {
            ev.add(RuleSupport.account(ctx));
            ev.add(Evidence.ref("registeredIfsc", EvidenceSource.AUTHORITATIVE_DATA));
            String registered = a.account().ifsc();
            if (registered.equals(ifsc)) return RuleResult.pass(id(), info, ev, Map.of());
            String code = registered.substring(0, 4).equals(ifsc.substring(0, 4)) ? "IFSC_ACCOUNT_MISMATCH" : "IFSC_BANK_CODE_MISMATCH";
            List<String> codes = new ArrayList<>(List.of(code));
            codes.addAll(info);
            return RuleResult.fail(id(), ctx.failSeverity(id(), true), codes, ev, List.of(), Map.of());
        }

        // account not usable: reference-only check against the IFSC reference list
        Optional<IfscRecord> rec;
        try {
            rec = ctx.banking().ifscRecord(ifsc);
        } catch (BankingDataUnavailableException e) {
            return RuleResult.inconclusive(id(), List.of("BANKING_DATA_UNAVAILABLE"), ev, Map.of());
        }
        ev.add(Evidence.ref("ifscReference", EvidenceSource.AUTHORITATIVE_DATA));
        info.add(a.reasonCode());
        if (rec.isEmpty()) {
            List<String> codes = new ArrayList<>(List.of("IFSC_NOT_IN_REFERENCE"));
            codes.addAll(info);
            return RuleResult.inconclusive(id(), codes, ev, Map.of());
        }
        return RuleResult.pass(id(), info, ev, Map.of());
    }
}
