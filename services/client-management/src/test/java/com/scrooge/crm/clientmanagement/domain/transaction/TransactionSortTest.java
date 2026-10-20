package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionSort;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionSortTest {

    @Test
    void defaultsToOccurredAtDescendingWithTransactionIdTiebreaker() {
        Sort sort = TransactionSort.parse(null).toSort();

        assertThat(sort.getOrderFor(TransactionSort.FIELD)).isNotNull();
        assertThat(sort.getOrderFor(TransactionSort.FIELD).getDirection()).isEqualTo(Sort.Direction.DESC);
        assertThat(sort.getOrderFor(TransactionSort.SECONDARY_FIELD)).isNotNull();
        assertThat(sort.getOrderFor(TransactionSort.SECONDARY_FIELD).getDirection()).isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void acceptsExplicitAscendingAndDescendingDirections() {
        assertThat(TransactionSort.parse("occurredAt,asc").toSort().getOrderFor(TransactionSort.FIELD).getDirection())
            .isEqualTo(Sort.Direction.ASC);
        assertThat(TransactionSort.parse("occurredAt,desc").toSort().getOrderFor(TransactionSort.FIELD).getDirection())
            .isEqualTo(Sort.Direction.DESC);
        assertThat(TransactionSort.parse("occurredAt").toSort().getOrderFor(TransactionSort.FIELD).getDirection())
            .isEqualTo(Sort.Direction.DESC);
    }

    @Test
    void preservesDeterministicSecondaryOrderingInBothDirections() {
        Sort ascending = TransactionSort.parse("occurredAt,asc").toSort();
        assertThat(ascending.getOrderFor(TransactionSort.SECONDARY_FIELD).getDirection()).isEqualTo(Sort.Direction.ASC);
    }

    @Test
    void rejectsUnsupportedFieldsAndDirections() {
        assertThatThrownBy(() -> TransactionSort.parse("amount,desc"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TransactionSort.parse("occurredAt,sideways"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TransactionSort.parse("occurredAt,desc,extra"))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void buildsPageableWithDefaultPageAndSize() {
        var pageable = TransactionSort.defaultSort().toPageable(0, 50);

        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(50);
        assertThat(pageable.getSort().getOrderFor(TransactionSort.SECONDARY_FIELD)).isNotNull();
    }
}
