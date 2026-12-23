package com.example.app._application;

import com.example.app._infrastructure.InfrastructureProbe;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

/**
 * Pins the units of work ({@code common.transaction}): an application-ring method without {@code @Transactional} runs
 * in a transaction, and only the call that begins a transaction retries a version conflict, each attempt in a new
 * transaction; a call that joins one, or runs without one, is not retried itself. {@code @Retriable} changes the
 * policy. Beans outside the application ring are left alone.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class UnitOfWorkIT {

    @Autowired
    @Qualifier("outerProbe")
    private UnitOfWorkProbe probe;

    @Autowired
    @Qualifier("innerProbe")
    private UnitOfWorkProbe inner;

    @Autowired
    private InfrastructureProbe infrastructureProbe;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        probe.reset();
        inner.reset();
        infrastructureProbe.reset();
    }

    @Test
    void plain_whenNotAnnotated_runsInATransaction() {
        // arrange (nothing fails)

        // act
        probe.plain();

        // assert
        assertThat(probe.transactions()).hasSize(1).doesNotContain("none");
    }

    @Test
    void plain_whenFirstAttemptFailsInTheMethod_retriesAndSucceeds() {
        // arrange
        probe.failFirstAttempts(1);

        // act
        var result = probe.plain();

        // assert
        assertThat(result).isEqualTo("ok");
        assertThat(probe.attempts()).isEqualTo(2);
    }

    @Test
    void plain_whenFirstAttemptFailsAtCommit_retriesInANewTransaction() {
        // arrange
        probe.failFirstAttemptAtCommit();

        // act
        var result = probe.plain();

        // assert
        assertThat(result).isEqualTo("ok");
        assertThat(probe.attempts()).isEqualTo(2);
        assertThat(probe.transactions()).hasSize(2).doesNotHaveDuplicates().doesNotContain("none");
    }

    @Test
    void plain_whenEveryAttemptFails_triesFourTimesAndThrowsTheConflict() {
        // arrange
        probe.failFirstAttempts(Integer.MAX_VALUE);

        // act
        var thrown = catchThrowable(() -> probe.plain());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(4);
    }

    @Test
    void plain_whenAttemptFailsWithAnotherError_doesNotRetry() {
        // arrange
        probe.failFirstAttempts(1, () -> new IllegalStateException("not a conflict"));

        // act
        var thrown = catchThrowable(() -> probe.plain());

        // assert
        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(probe.attempts()).isEqualTo(1);
    }

    @Test
    void callingInner_whenInnerFailsEveryAttempt_retriesOnlyTheCallThatBeganTheTransaction() {
        // arrange
        probe.calls(inner);
        inner.failFirstAttempts(Integer.MAX_VALUE);

        // act
        var thrown = catchThrowable(() -> probe.callingInner());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(4);
        assertThat(inner.attempts()).isEqualTo(4);
    }

    @Test
    void notSupported_whenAttemptFails_runsWithoutTransactionAndDoesNotRetry() {
        // arrange
        probe.failFirstAttempts(1);

        // act
        var thrown = catchThrowable(() -> probe.notSupported());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(1);
        assertThat(probe.transactions()).containsExactly("none");
    }

    @Test
    void notSupportedCallingInner_whenInnerFailsOnce_retriesTheInnerCall() {
        // arrange
        probe.calls(inner);
        inner.failFirstAttempts(1);

        // act
        var result = probe.notSupportedCallingInner();

        // assert
        assertThat(result).isEqualTo("ok");
        assertThat(probe.attempts()).isEqualTo(1);
        assertThat(inner.attempts()).isEqualTo(2);
    }

    @Test
    void optedOut_whenAttemptFails_doesNotRetry() {
        // arrange
        probe.failFirstAttempts(1);

        // act
        var thrown = catchThrowable(() -> probe.optedOut());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(1);
    }

    @Test
    void oneRetry_whenEveryAttemptFails_triesTwice() {
        // arrange
        probe.failFirstAttempts(Integer.MAX_VALUE);

        // act
        var thrown = catchThrowable(() -> probe.oneRetry());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(2);
    }

    @Test
    void oneRetry_whenEveryAttemptFailsWithoutAWebRequest_logsTheGiveUpAsAnError(CapturedOutput output) {
        // arrange
        probe.failFirstAttempts(Integer.MAX_VALUE);
        RequestContextHolder.resetRequestAttributes(); // the Spring test support binds a mock request to the thread

        // act
        var thrown = catchThrowable(() -> probe.oneRetry());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        var out = output.getOut();
        assertThat(out).containsPattern("ERROR .*Gave up UnitOfWorkProbe\\.oneRetry after 1 retries; no caller waits");
        var afterGiveUpLine = out.substring(out.indexOf('\n', out.indexOf("Gave up UnitOfWorkProbe.oneRetry")) + 1)
                .replaceFirst("^\\R+", ""); // Spring Boot puts a blank line before a stack
        assertThat(afterGiveUpLine) // logged without its stack
                .doesNotStartWith(ObjectOptimisticLockingFailureException.class.getName())
                .doesNotStartWith("\tat ");
    }

    @Test
    void oneRetry_whenEveryAttemptFailsInAWebRequest_logsNoError(CapturedOutput output) {
        // arrange
        probe.failFirstAttempts(Integer.MAX_VALUE);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));

        // act
        Throwable thrown;
        try {
            thrown = catchThrowable(() -> probe.oneRetry());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(2);
        assertThat(output.getOut()).doesNotContainPattern("ERROR .*Gave up UnitOfWorkProbe\\.oneRetry");
    }

    @Test
    void requiresNew_whenEveryAttemptFailsInsideAnEnclosingTransaction_logsNoError(CapturedOutput output) {
        // arrange
        probe.failFirstAttempts(Integer.MAX_VALUE);
        RequestContextHolder.resetRequestAttributes(); // the Spring test support binds a mock request to the thread

        // act
        var thrown = catchThrowable(() -> transactionTemplate.executeWithoutResult(status -> probe.requiresNew()));

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(probe.attempts()).isEqualTo(2);
        assertThat(output.getOut()).doesNotContainPattern("ERROR .*Gave up UnitOfWorkProbe\\.requiresNew");
    }

    @Test
    void retryingIllegalState_whenFirstAttemptThrowsIt_retries() {
        // arrange
        probe.failFirstAttempts(1, () -> new IllegalStateException("transient"));

        // act
        var result = probe.retryingIllegalState();

        // assert
        assertThat(result).isEqualTo("ok");
        assertThat(probe.attempts()).isEqualTo(2);
    }

    @Test
    void excludingIllegalState_whenFirstAttemptThrowsAnExcludedFailure_doesNotRetry() {
        // arrange
        probe.failFirstAttempts(1, () -> new IllegalStateException("excluded"));

        // act
        var thrown = catchThrowable(() -> probe.excludingIllegalState());

        // assert
        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(probe.attempts()).isEqualTo(1);
    }

    @Test
    void excludingIllegalState_whenFirstAttemptThrowsAnIncludedFailure_retries() {
        // arrange
        probe.failFirstAttempts(1, () -> new IllegalArgumentException("included"));

        // act
        var result = probe.excludingIllegalState();

        // assert
        assertThat(result).isEqualTo("ok");
        assertThat(probe.attempts()).isEqualTo(2);
    }

    @Test
    void async_whenFirstAttemptFails_retriesInsideTheAsyncTask() {
        // arrange
        probe.failFirstAttempts(1);

        // act
        probe.async();

        // assert
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(probe.succeeded()).isEqualTo(1));
        assertThat(probe.attempts()).isEqualTo(2);
    }

    @Test
    void infrastructureProbe_whenAttemptFails_isNeitherTransactionalNorRetried() {
        // arrange (the first attempt fails)

        // act
        var thrown = catchThrowable(() -> infrastructureProbe.failOnce());

        // assert
        assertThat(thrown).isInstanceOf(ObjectOptimisticLockingFailureException.class);
        assertThat(infrastructureProbe.attempts()).isEqualTo(1);
        assertThat(infrastructureProbe.inTransaction()).containsExactly(false);
    }

    @TestConfiguration
    static class Config {

        @Bean
        UnitOfWorkProbe outerProbe() {
            return new UnitOfWorkProbe();
        }

        @Bean
        UnitOfWorkProbe innerProbe() {
            return new UnitOfWorkProbe();
        }

        @Bean
        InfrastructureProbe infrastructureProbe() {
            return new InfrastructureProbe();
        }
    }
}
