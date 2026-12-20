package com.bharat.url_shortener.util;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ShortCodeGeneratorTest {

    @Test
    void generatesCodeOfRequestedLength() {
        assertThat(ShortCodeGenerator.generate(7)).hasSize(7);
    }

    @Test
    void usesOnlyBase62Characters() {
        for (int i = 0; i < 10_000; i++) {
            assertThat(ShortCodeGenerator.generate(7)).matches("^[0-9a-zA-Z]{7}$");
        }
    }

    @Test
    void oneMillionCodesHaveAlmostNoCollisions() {
        // 62^7 ≈ 3.5 trillion codes. Birthday math: expected duplicates in 1M codes
        // ≈ n² / (2N) = 10^12 / (7 × 10^12) ≈ 0.14, so usually 0.
        int total = 1_000_000;
        Set<String> seen = new HashSet<>(total * 2);
        int duplicates = 0;
        for (int i = 0; i < total; i++) {
            if (!seen.add(ShortCodeGenerator.generate(7))) {
                duplicates++;
            }
        }
        System.out.println("Duplicates in " + total + " generated codes: " + duplicates);
        assertThat(duplicates).isLessThanOrEqualTo(3);
    }
}
