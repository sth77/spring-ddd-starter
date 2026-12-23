package com.example.app.common.transaction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.MergedAnnotations;

class RetryInterceptorTest {

    @Retriable(delay = 100, multiplier = 2.0, maxDelay = 300)
    static class Growing {
    }

    @Test
    void nextDelay_whenMultiplied_growsUpToTheMaxDelay() {
        // arrange
        var policy = MergedAnnotations.from(Growing.class).get(Retriable.class).synthesize();

        // act
        var delays = IntStream.iterate(100, delay -> (int) RetryInterceptor.nextDelay(delay, policy))
                .limit(4)
                .boxed()
                .toList();

        // assert
        assertThat(delays).containsExactly(100, 200, 300, 300);
    }

    @Test
    void nextDelay_whenTheDefaultPolicy_keepsTheDelay() {
        // arrange
        var policy = RetryInterceptor.DEFAULT_POLICY;

        // act
        var next = RetryInterceptor.nextDelay(50, policy);

        // assert
        assertThat(next).isEqualTo(50);
    }

    @Test
    void withJitter_whenJitterIsSet_staysWithinTheSpreadAndAboveZero() {
        // arrange
        var delay = 20L;
        var jitter = 30L;

        // act
        var delays = IntStream.range(0, 1000)
                .mapToObj(i -> RetryInterceptor.withJitter(delay, jitter))
                .toList();

        // assert
        assertThat(delays).allSatisfy(d -> assertThat(d).isBetween(0L, 50L));
        assertThat(delays).anyMatch(d -> d == 0L).anyMatch(d -> d > delay);
    }

    @Test
    void withJitter_whenJitterIsZero_keepsTheDelay() {
        // arrange
        var delay = 20L;

        // act
        var jittered = RetryInterceptor.withJitter(delay, 0);

        // assert
        assertThat(jittered).isEqualTo(delay);
    }
}
