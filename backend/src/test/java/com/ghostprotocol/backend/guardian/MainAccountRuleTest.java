package com.ghostprotocol.backend.guardian;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MainAccountRuleTest {

    private static boolean flagged(String item) {
        return item.endsWith("*");
    }

    @Test
    void singleFlaggedItemWins() {
        assertThat(MainAccountRule.resolve(List.of("a", "b*", "c"), MainAccountRuleTest::flagged)).isEqualTo("b*");
    }

    @Test
    void loneUnflaggedItemIsMainByDefault() {
        assertThat(MainAccountRule.resolve(List.of("a"), MainAccountRuleTest::flagged)).isEqualTo("a");
    }

    @Test
    void severalUnflaggedItemsHaveNoMain() {
        assertThat(MainAccountRule.resolve(List.of("a", "b"), MainAccountRuleTest::flagged)).isNull();
    }

    @Test
    void severalFlaggedItemsHaveNoMain() {
        assertThat(MainAccountRule.resolve(List.of("a*", "b*"), MainAccountRuleTest::flagged)).isNull();
    }

    @Test
    void emptyListHasNoMain() {
        assertThat(MainAccountRule.resolve(List.<String>of(), MainAccountRuleTest::flagged)).isNull();
    }
}
