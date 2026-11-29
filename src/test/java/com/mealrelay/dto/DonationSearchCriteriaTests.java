package com.mealrelay.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DonationSearchCriteriaTests {

    private static DonationSearchCriteria with(String text, DonationSort sort, int page, int size) {
        return new DonationSearchCriteria(null, null, text, sort, true, page, size);
    }

    @Test
    void blankTextBecomesNullAndTextIsTrimmed() {
        assertThat(with("   ", null, 0, 10).text()).isNull();
        assertThat(with(null, null, 0, 10).text()).isNull();
        assertThat(with("  curry ", null, 0, 10).text()).isEqualTo("curry");
    }

    @Test
    void overlongTextIsCut() {
        assertThat(with("x".repeat(500), null, 0, 10).text()).hasSize(DonationSearchCriteria.MAX_TEXT_LENGTH);
    }

    @Test
    void pageAndSizeAreForcedIntoSafeRanges() {
        assertThat(with(null, null, -5, 10).page()).isZero();
        assertThat(with(null, null, 0, 0).size()).isEqualTo(DonationSearchCriteria.DEFAULT_SIZE);
        assertThat(with(null, null, 0, -3).size()).isEqualTo(DonationSearchCriteria.DEFAULT_SIZE);
        assertThat(with(null, null, 0, 100_000).size()).isEqualTo(DonationSearchCriteria.MAX_SIZE);
        assertThat(with(null, null, 0, 50).size()).isEqualTo(50);
    }

    @Test
    void missingSortDefaultsToNewestCreated() {
        assertThat(with(null, null, 0, 10).sort()).isEqualTo(DonationSort.CREATED);
    }
}
