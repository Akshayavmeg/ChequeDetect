package com.massmutual.cheque.decision;

import com.massmutual.cheque.decision.DecisionModel.*;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** In-memory builders for engine tests: invented ids and codes only, no cheque values. */
final class DecisionFx {
    static final OffsetDateTime T0 = OffsetDateTime.parse("2026-11-30T10:00:00Z");
    static final UUID M5_ID = UUID.fromString("00000000-0000-0000-0000-0000000000a5");
    static final UUID FRAUD_ID = UUID.fromString("00000000-0000-0000-0000-0000000000f6");
    static final Map<String, String> ALL_CONFIRMED = Map.of("ACCOUNT_NUMBER", "CONFIRMED_AS_READ", "PAYEE_NAME", "CORRECTED", "CHEQUE_DATE", "CORRECTED", "AMOUNT", "CONFIRMED_AS_READ");
    static final Policy SHIPPED = new DecisionProperties(false, null, false, null, null, null).policy();

    private DecisionFx() {}

    /** The approved B-1..B-5 defaults with the approval policy and required modules chosen by the test. */
    static Policy policy(boolean approval, Set<String> requiredModules) {
        return new Policy("test.policy", approval, List.of("ACCOUNT_NUMBER", "PAYEE_NAME", "CHEQUE_DATE", "AMOUNT"), requiredModules);
    }

    static Rule pass(String rule) { return new Rule(rule, "PASS", "INFO", false, List.of()); }

    static List<Rule> allPass() { return List.of(pass("CHEQUE_SERIES"), pass("ACCOUNT_STATUS"), pass("CHEQUE_DATE"), pass("PAYEE_MATCH"), pass("DUPLICATE"), pass("IFSC_BANK")); }

    static M5 m5(List<Rule> rules) { return new M5(M5_ID, "COMPLETED", "ALL_PASSED", false, false, T0, T0.plusMinutes(1), "NONE", rules); }

    static M5 m5(boolean critical, boolean review, List<Rule> rules) { return new M5(M5_ID, "COMPLETED", critical ? "HAS_CRITICAL_FAILURE" : "ALL_PASSED", critical, review, T0, T0.plusMinutes(1), "NONE", rules); }

    static List<FraudModuleRow> modules(String... statusPerModule) {
        String[] names = {"TAMPERING", "DUPLICATE", "SIGNATURE", "PATTERNS", "ANOMALY"};
        java.util.ArrayList<FraudModuleRow> l = new java.util.ArrayList<>();
        for (int i = 0; i < names.length; i++) l.add(new FraudModuleRow(names[i], statusPerModule[i], "COMPLETED".equals(statusPerModule[i]) ? null : "MODULE_DISABLED"));
        return l;
    }

    static List<FraudModuleRow> noneAssessed() { return modules("NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"); }

    static List<FraudModuleRow> oneCompleted() { return modules("NOT_ASSESSED", "COMPLETED", "NOT_ASSESSED", "NOT_ASSESSED", "NOT_ASSESSED"); }

    static Fraud fraud(String band, List<FraudModuleRow> modules, List<Finding> findings) { return new Fraud(FRAUD_ID, "COMPLETED", null, band, M5_ID, T0, modules, findings); }

    static Inputs inputs(M5 m5, Fraud fraud) { return new Inputs(T0, M5_ID, m5, ALL_CONFIRMED, T0, fraud); }

    /** Everything complete, fresh, assessed and clean: the only shape that may ever reach APPROVE. */
    static Inputs clean() { return inputs(m5(allPass()), fraud("NONE_RAISED", oneCompleted(), List.of())); }
}
