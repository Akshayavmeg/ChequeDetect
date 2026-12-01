package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

/**
 * Metamorphic independence test (design section 11): for every rule R and every input R does NOT declare, mutating that
 * input in every way must leave R's result byte-for-byte identical (outcome, severity, codes, review, evidence, references, detail).
 */
class IndependenceTest {

    private static final UUID OTHER = UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static Fx.Case base() {
        return new Fx.Case().confirmAll().correct(ConfirmField.EXPECTED_PAYEE, "Test Payee Alpha");
    }

    private static final Map<Input, List<Consumer<Fx.Case>>> MUTATIONS = new EnumMap<>(Input.class);
    static {
        MUTATIONS.put(Input.CHEQUE_NUMBER, List.of(
                c -> c.ocr.number(null, null), c -> c.ocr.number("100001", 0.40), c -> c.ocr.number("999999", 0.97), c -> c.ocr.reasons.add("CHEQUE_NUMBER_FROM_LONGER_DIGIT_RUN")));
        MUTATIONS.put(Input.ACCOUNT, List.of(
                c -> c.unconfirm(ConfirmField.ACCOUNT_NUMBER), c -> c.unreadable(ConfirmField.ACCOUNT_NUMBER),
                c -> c.confirm(ConfirmField.ACCOUNT_NUMBER, "999900000099"), c -> c.confirm(ConfirmField.ACCOUNT_NUMBER, Fx.ACC_CLOSED)));
        MUTATIONS.put(Input.DATE, List.of(
                c -> c.unconfirm(ConfirmField.CHEQUE_DATE), c -> c.correct(ConfirmField.CHEQUE_DATE, "2026-01-01"),
                c -> c.unreadable(ConfirmField.CHEQUE_DATE), c -> c.ocr.date("2020-01-01", 0.10)));
        MUTATIONS.put(Input.PAYEE, List.of(
                c -> c.unconfirm(ConfirmField.PAYEE_NAME), c -> c.correct(ConfirmField.PAYEE_NAME, "Zed Quark"), c -> c.ocr.payee("Zed Quark", 0.20)));
        MUTATIONS.put(Input.EXPECTED_PAYEE, List.of(c -> c.unconfirm(ConfirmField.EXPECTED_PAYEE), c -> c.correct(ConfirmField.EXPECTED_PAYEE, "Somebody Else")));
        MUTATIONS.put(Input.IFSC, List.of(
                c -> c.ocr.ifsc(null, null), c -> c.ocr.ifsc("ICIC0MOCK01", 0.98), c -> c.ocr.ifsc("UTIB0MOCK01", 0.40), c -> c.ocr.ifsc("HDFC0001234", 0.98)));
        MUTATIONS.put(Input.BANK_NAME, List.of(c -> c.ocr.bank(null), c -> c.ocr.bank("CANARA BANK"), c -> c.ocr.bank("ICICI BANK")));
        MUTATIONS.put(Input.FILE_SHA256, List.of(c -> c.dups.sameSha.add(OTHER)));
        MUTATIONS.put(Input.BANKING_DATA, List.of(c -> c.provider.down = true));
    }

    @TestFactory
    List<DynamicTest> noRuleDependsOnAnInputItDoesNotDeclare() {
        ValidationEngine engine = Fx.engine();
        List<DynamicTest> tests = new java.util.ArrayList<>();
        for (ValidationRule rule : engine.rules()) {
            for (Input input : Input.values()) {
                if (rule.requiredInputs().contains(input)) continue;
                List<Consumer<Fx.Case>> variants = MUTATIONS.get(input);
                for (int i = 0; i < variants.size(); i++) {
                    Consumer<Fx.Case> mutation = variants.get(i);
                    tests.add(DynamicTest.dynamicTest(rule.id() + " ignores " + input + " #" + i, () -> {
                        RuleResult before = Fx.run(base()).get(rule.id());
                        Fx.Case mutated = base();
                        mutation.accept(mutated);
                        RuleResult after = Fx.run(mutated).get(rule.id());
                        assertThat(after).isEqualTo(before);
                    }));
                }
            }
        }
        return tests;
    }

    @TestFactory
    List<DynamicTest> everyRuleDeclaresASensibleNonEmptyInputSet() {
        return Fx.engine().rules().stream()
                .map(r -> DynamicTest.dynamicTest(r.id().name(), () -> assertThat(r.requiredInputs()).isNotEmpty()))
                .toList();
    }

    @TestFactory
    List<DynamicTest> mutatingADeclaredInputCanChangeTheRule_sanityCheckOfTheHarness() {
        // if the harness never changed anything it would prove nothing: each rule must react to at least one declared input
        return Fx.engine().rules().stream().map(rule -> DynamicTest.dynamicTest(rule.id().name(), () -> {
            RuleResult before = Fx.run(base()).get(rule.id());
            boolean reacted = rule.requiredInputs().stream().flatMap(i -> MUTATIONS.get(i).stream()).anyMatch(m -> {
                Fx.Case c = base();
                m.accept(c);
                return !Fx.run(c).get(rule.id()).equals(before);
            });
            assertThat(reacted).as("%s reacts to some declared input", rule.id()).isTrue();
        })).toList();
    }
}
