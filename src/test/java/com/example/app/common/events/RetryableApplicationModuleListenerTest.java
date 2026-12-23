package com.example.app.common.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.app.common.transaction.Retriable;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class RetryableApplicationModuleListenerTest {

    @Autowired
    FailingListener listener;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    TransactionTemplate transactions;

    @BeforeEach
    void setUp() {
        listener.reset();
    }

    /**
     * The retry has to happen inside the asynchronous execution of the listener - applied around it, it would
     * see the handler return immediately and never retry.
     */
    @Test
    void transientlyFailingHandler_isRetriedUntilItSucceeds() {
        // arrange
        listener.failTimes(2, () -> new OptimisticLockingFailureException("concurrent write"));

        // act
        transactions.executeWithoutResult(__ -> events.publishEvent(new SomethingHappened("event")));

        // assert
        await().atMost(Duration.ofSeconds(5)).until(() -> listener.handled() == 1);
        assertThat(listener.attempts()).isEqualTo(3);
    }

    @Test
    void handler_whenAConcurrentInsertViolatesAConstraint_isRetried() {
        // arrange
        listener.failTimes(1, () -> new DataIntegrityViolationException("duplicate key"));

        // act
        transactions.executeWithoutResult(__ -> events.publishEvent(new SomethingHappened("event")));

        // assert
        await().atMost(Duration.ofSeconds(5)).until(() -> listener.handled() == 1);
        assertThat(listener.attempts()).isEqualTo(2);
    }

    @Test
    void handler_whenAFailureAConcurrentWriterDoesNotCause_isNotRetried() {
        // arrange
        listener.failTimes(1, () -> new IllegalStateException("broken"));

        // act
        transactions.executeWithoutResult(__ -> events.publishEvent(new SomethingHappened("event")));

        // assert
        await().atMost(Duration.ofSeconds(5)).during(Duration.ofMillis(500)).until(() -> listener.attempts() == 1);
        assertThat(listener.handled()).isZero();
    }

    /** Nobody waits for a listener, so giving up is an error for an operator to follow up. */
    @Test
    void handler_whenEveryAttemptFails_logsTheGiveUpAsAnError(CapturedOutput output) {
        // arrange
        var event = new SomethingElseHappened(UUID.randomUUID().toString());

        // act
        transactions.executeWithoutResult(__ -> events.publishEvent(event));

        // assert
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(output.getOut())
                        .containsPattern("ERROR .*Gave up FailingListener\\.on after 1 retries"));
        assertThat(listener.alwaysFailingAttempts()).isEqualTo(2);
    }

    @Test
    void defaults_retryOnlyWhatAConcurrentWriterCauses() throws Exception {
        // arrange
        var method = FailingListener.class.getDeclaredMethod("on", SomethingHappened.class);

        // act
        var retriable = AnnotatedElementUtils.findMergedAnnotation(method, Retriable.class);

        // assert
        assertThat(retriable).isNotNull();
        assertThat(retriable.includes()).containsExactly(
                OptimisticLockingFailureException.class, DataIntegrityViolationException.class);
        assertThat(retriable.maxRetries()).isEqualTo(4);
        assertThat(retriable.multiplier()).isEqualTo(2.0);
    }

    record SomethingHappened(String payload) {
    }

    record SomethingElseHappened(String payload) {
    }

    /** Counters are read through methods: the bean is proxied for the retry, so its fields are not the target's. */
    static class FailingListener {

        private final AtomicInteger attempts = new AtomicInteger();
        private final AtomicInteger handled = new AtomicInteger();
        private final AtomicInteger failuresLeft = new AtomicInteger();
        private final AtomicInteger alwaysFailingAttempts = new AtomicInteger();
        private volatile Supplier<RuntimeException> failure = () -> new OptimisticLockingFailureException("write");

        @RetryableApplicationModuleListener(delay = 10, maxDelay = 20, jitter = 0)
        void on(SomethingHappened event) {
            attempts.incrementAndGet();
            if (failuresLeft.getAndDecrement() > 0) {
                throw failure.get();
            }
            handled.incrementAndGet();
        }

        @RetryableApplicationModuleListener(maxRetries = 1, delay = 10, jitter = 0)
        void on(SomethingElseHappened event) {
            alwaysFailingAttempts.incrementAndGet();
            throw new OptimisticLockingFailureException("always stale: " + event.payload());
        }

        void reset() {
            attempts.set(0);
            handled.set(0);
            failuresLeft.set(0);
            alwaysFailingAttempts.set(0);
        }

        void failTimes(int times, Supplier<RuntimeException> failure) {
            this.failure = failure;
            failuresLeft.set(times);
        }

        int attempts() {
            return attempts.get();
        }

        int handled() {
            return handled.get();
        }

        int alwaysFailingAttempts() {
            return alwaysFailingAttempts.get();
        }
    }

    @TestConfiguration
    static class Config {

        @Bean
        FailingListener failingListener() {
            return new FailingListener();
        }
    }
}
