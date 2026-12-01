package com.massmutual.cheque.fraud.module;

import com.massmutual.cheque.fraud.Basis;
import com.massmutual.cheque.fraud.Finding;
import com.massmutual.cheque.fraud.FraudAiClient;
import com.massmutual.cheque.fraud.FraudAiResponseValidator;
import com.massmutual.cheque.fraud.FraudData;
import com.massmutual.cheque.fraud.FraudModule;
import com.massmutual.cheque.fraud.ModuleResult;
import com.massmutual.cheque.fraud.ModuleStatus;
import com.massmutual.cheque.fraud.Region;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Module S (approved scope: locate + quality ONLY). It reports where a signature-like region is and whether the crop could be inspected.
 * It never compares signatures, never accepts or stores reference samples, and can never emit an indicator: its only finding is that
 * comparison was not performed. Disabled by default.
 */
@Component
public class SignatureRegionModule implements FraudModuleRunner {

    private final FraudAiClient ai;
    private final FraudAiResponseValidator validator;

    public SignatureRegionModule(FraudAiClient ai, FraudAiResponseValidator validator) {
        this.ai = ai;
        this.validator = validator;
    }

    @Override public FraudModule id() { return FraudModule.SIGNATURE; }
    @Override public String version() { return "s.1-locate-quality"; }

    @Override
    public ModuleResult run(UUID chequeId, FraudData data) {
        StringBuilder boxes = new StringBuilder("["); // boxes only: no recognised text leaves the backend
        for (Region r : data.ocrBoxes(chequeId)) {
            if (boxes.length() > 1) boxes.append(',');
            boxes.append("{\"page\":").append(r.page()).append(",\"bbox\":").append(r.bbox()).append('}');
        }
        boxes.append(']');
        JsonNode n = validator.signature(ai.signatureAssess(data.fileBytes(chequeId), boxes.toString()));

        List<String> limitations = new ArrayList<>();
        n.get("limitations").forEach(l -> limitations.add(l.asString()));
        Map<String, Object> measurements = new LinkedHashMap<>();
        measurements.put("located", n.get("located").asBoolean());
        List<Finding> findings = new ArrayList<>();
        findings.add(Finding.inconclusive(FraudModule.SIGNATURE, "SIGNATURE_COMPARISON_NOT_PERFORMED", List.of(new Basis("referenceSignatures", Basis.CONFIGURATION)),
                Map.of("reason", "NO_REFERENCE_SOURCE_AVAILABLE")));
        if (n.get("located").asBoolean()) {
            JsonNode r = n.get("region");
            List<Integer> bbox = new ArrayList<>();
            r.get("bbox").forEach(v -> bbox.add(v.asInt()));
            measurements.put("region", Map.of("page", r.get("page").asInt(), "bbox", bbox));
            measurements.put("locatorSupport", n.get("locatorSupport").asString());
            JsonNode q = n.get("quality");
            measurements.put("qualityUsable", q.get("usable").asBoolean());
            List<String> flags = new ArrayList<>();
            q.get("flags").forEach(f -> flags.add(f.asString()));
            measurements.put("qualityFlags", flags);
            measurements.put("qualityMeasures", TamperingModule.scalarMap(q.get("measures")));
        } else {
            findings.add(Finding.inconclusive(FraudModule.SIGNATURE, "SIGNATURE_REGION_NOT_LOCATED", List.of(new Basis("imageLayout", Basis.IMAGE_ANALYSIS)), Map.of()));
        }
        return new ModuleResult(FraudModule.SIGNATURE, ModuleStatus.INCONCLUSIVE, "SIGNATURE_COMPARISON_NOT_PERFORMED", findings, limitations, measurements, 0);
    }
}
