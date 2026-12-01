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
import com.massmutual.cheque.fraud.Strength;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * Module T (Phase A): deterministic file-structure FACTS plus one experimental pixel indicator, all from the AI service. Disabled by default.
 * Nothing here has been evaluated: strength is capped at WEAK and "no indicator" is never "authentic".
 */
@Component
public class TamperingModule implements FraudModuleRunner {

    private final FraudAiClient ai;
    private final FraudAiResponseValidator validator;

    public TamperingModule(FraudAiClient ai, FraudAiResponseValidator validator) {
        this.ai = ai;
        this.validator = validator;
    }

    @Override public FraudModule id() { return FraudModule.TAMPERING; }
    @Override public String version() { return "t.1-phaseA"; }

    @Override
    public ModuleResult run(UUID chequeId, FraudData data) {
        JsonNode n = validator.integrity(ai.integrity(data.fileBytes(chequeId)));
        List<Finding> findings = new ArrayList<>();
        for (JsonNode f : n.get("facts")) {
            findings.add(Finding.fact(FraudModule.TAMPERING, f.get("code").asString(), List.of(new Basis("fileStructure", Basis.STORED_FILE)), List.of(), scalarMap(f.get("detail"))));
        }
        for (JsonNode i : n.get("indicators")) {
            List<Region> regions = new ArrayList<>();
            for (JsonNode r : i.get("regions")) {
                List<Integer> b = new ArrayList<>();
                r.get("bbox").forEach(v -> b.add(v.asInt()));
                regions.add(new Region(r.get("page").asInt(), b));
            }
            findings.add(Finding.indicator(FraudModule.TAMPERING, i.get("code").asString(), Strength.valueOf(i.get("strength").asString()),
                    List.of(new Basis("pixelNoiseResidual", Basis.IMAGE_ANALYSIS)), regions, List.of(), scalarMap(i.get("detail"))));
        }
        List<String> limitations = new ArrayList<>();
        n.get("limitations").forEach(l -> limitations.add(l.asString()));
        Map<String, Object> measurements = Map.of("pagesAnalysed", n.get("pagesAnalysed").asInt());
        if (!n.get("applicable").asBoolean()) {
            List<String> reasons = new ArrayList<>();
            n.get("reasons").forEach(r -> reasons.add(r.asString()));
            findings.add(Finding.inconclusive(FraudModule.TAMPERING, "IMAGE_NOT_SUITABLE_FOR_PIXEL_CHECKS", List.of(new Basis("imageQuality", Basis.IMAGE_ANALYSIS)), Map.of("reasons", String.join(",", reasons))));
            return new ModuleResult(FraudModule.TAMPERING, ModuleStatus.INCONCLUSIVE, "IMAGE_NOT_SUITABLE", findings, limitations, measurements, 0);
        }
        return new ModuleResult(FraudModule.TAMPERING, ModuleStatus.COMPLETED, null, findings, limitations, measurements, 0);
    }

    static Map<String, Object> scalarMap(JsonNode d) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : d.propertyNames()) {
            JsonNode v = d.get(k);
            m.put(k, v.isBoolean() ? (Object) v.asBoolean() : v.isIntegralNumber() ? (Object) v.asLong() : v.isNumber() ? (Object) v.asDouble() : v.asString());
        }
        return m;
    }
}
