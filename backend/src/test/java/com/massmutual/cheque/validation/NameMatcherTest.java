package com.massmutual.cheque.validation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NameMatcherTest {
    @Test
    void identicalAfterNormalisationIsOne() {
        assertThat(NameMatcher.similarity("Rahul Sharma", "MR. RAHUL  SHARMA")).isEqualTo(1.0);
        assertThat(NameMatcher.similarity("Rahul Sharma", "Sharma, Rahul")).isEqualTo(1.0);
        assertThat(NameMatcher.similarity("Acme Traders", "M/s ACME TRADERS OR BEARER")).isEqualTo(1.0);
    }

    @Test
    void unrelatedNamesScoreLow() {
        assertThat(NameMatcher.similarity("Rahul Sharma", "Zed Quark")).isLessThan(0.4);
    }

    @Test
    void emptyOrTitleOnlyInputsScoreZero() {
        assertThat(NameMatcher.similarity("", "Rahul")).isZero();
        assertThat(NameMatcher.similarity("Mr", "Rahul")).isZero();
        assertThat(NameMatcher.similarity(null, "Rahul")).isZero();
    }

    @Test
    void initialsMatchFullNames() {
        assertThat(NameMatcher.similarity("R Sharma", "Rahul Sharma")).isEqualTo(0.95);
    }
}
