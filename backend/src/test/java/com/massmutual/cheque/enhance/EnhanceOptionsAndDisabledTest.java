package com.massmutual.cheque.enhance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The flag semantics (no Spring context): everything ships off, and the optional parts are separately gated. */
class EnhanceOptionsAndDisabledTest {
    private static EnhanceProperties p(boolean enabled, boolean pre, boolean tess, List<String> v) { return new EnhanceProperties(enabled, pre, tess, v, null, null, 0, 0); }

    @Test
    void withPreprocessingOffOnlyTheOriginalIsEverRequested() {
        assertThat(p(true, false, false, List.of("original", "deskew", "denoise")).effectiveVariants()).containsExactly("original");
        assertThat(p(true, false, false, null).effectiveVariants()).containsExactly("original");
    }

    @Test
    void withPreprocessingOnTheConfiguredKnownVariantsAreRequestedAndUnknownOnesDropped() {
        assertThat(p(true, true, false, List.of("original", " deskew", "sharpen", "deskew", "combined")).effectiveVariants()).containsExactly("original", "deskew", "combined");
    }
}
