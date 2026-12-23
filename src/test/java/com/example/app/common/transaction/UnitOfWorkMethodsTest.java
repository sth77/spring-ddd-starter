package com.example.app.common.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import archfixtures.unitofwork.app.RingInterface;
import archfixtures.unitofwork.app.RingService;
import org.junit.jupiter.api.Test;

class UnitOfWorkMethodsTest {

    private final UnitOfWorkMethods methods = new UnitOfWorkMethods();

    @Test
    void transactionOf_whenAnApplicationRingClassDeclaresNoTransaction_isTheDefault() throws Exception {
        // arrange
        var method = RingService.class.getMethod("change");

        // act
        var transaction = methods.transactionOf(method, RingService.class);

        // assert
        assertThat(transaction).isNotNull();
        assertThat(methods.isUnitOfWork(method, RingService.class)).isTrue();
    }

    @Test
    void transactionOf_whenTheTargetIsAnApplicationRingInterface_isNone() throws Exception {
        // arrange
        var method = RingInterface.class.getMethod("change");

        // act
        var transaction = methods.transactionOf(method, RingInterface.class);

        // assert
        assertThat(transaction).isNull();
        assertThat(methods.isUnitOfWork(method, RingInterface.class)).isFalse();
    }
}
