package com.massmutual.cheque.fraud.module;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.FraudRef;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Module D (approved scope): displays M5's deterministic duplicate results READ-ONLY as verified facts. A duplicate is a fact about
 * the data, not proof of fraud. Near-duplicate detection is DISABLED and always reported NOT_ASSESSED: there is no fingerprint code,
 * no threshold and no approved positive-pair dataset. Exact-duplicate checks are not recomputed here; M5 owns them.
 */
@Component
public class DuplicateImportModule implements FraudModuleRunner {

    public static final List<String> LIMITATIONS = List.of("NEAR_DUPLICATE_NOT_ASSESSED", "DUPLICATE_IS_A_FACT_NOT_PROOF_OF_FRAUD");

    @Override public FraudModule id() { return FraudModule.DUPLICATE; }
    @Override public String version() { return "d.1-import"; }

    @Override
    public ModuleResult run(UUID chequeId, FraudData data) {
        List<Finding> findings = new ArrayList<>();
        findings.add(Finding.inconclusive(FraudModule.DUPLICATE, "NEAR_DUPLICATE_NOT_ASSESSED", List.of(Basis_config()), Map.of("reason", "NO_EVALUATION_DATA_AVAILABLE")));

        var m5 = data.latestValidation(chequeId);
        if (m5.isEmpty()) {
            findings.add(Finding.inconclusive(FraudModule.DUPLICATE, "M5_VALIDATION_NOT_RUN", List.of(new Basis("m5Validation", Basis.M5_RESULT)), Map.of()));
            return new ModuleResult(FraudModule.DUPLICATE, ModuleStatus.INCONCLUSIVE, "M5_VALIDATION_NOT_RUN", findings, LIMITATIONS, Map.of(), 0);
        }
        FraudData.M5Snapshot s = m5.get();
        for (String kind : List.of("FILE_SHA256", "CHEQUE_REFERENCE")) {
            List<FraudRef> refs = s.duplicateRefs().stream().filter(r -> r.matchedOn().equals(kind)).map(r -> new FraudRef("CHEQUE", r.chequeId(), kind)).toList();
            if (refs.isEmpty()) continue;
            String code = kind.equals("FILE_SHA256") ? "M5_DUPLICATE_FILE_SHA256" : "M5_DUPLICATE_CHEQUE_REFERENCE";
            findings.add(Finding.fact(FraudModule.DUPLICATE, code, List.of(new Basis("m5DuplicateResult", Basis.M5_RESULT)), refs, Map.of("m5RunNumber", s.runNumber())));
        }
        return new ModuleResult(FraudModule.DUPLICATE, ModuleStatus.COMPLETED, null, findings, LIMITATIONS, Map.of("m5RunNumber", s.runNumber(), "m5DuplicateOutcome", String.valueOf(s.duplicateOutcome())), 0);
    }

    private static Basis Basis_config() { return new Basis("nearDuplicateDetection", Basis.CONFIGURATION); }
}
