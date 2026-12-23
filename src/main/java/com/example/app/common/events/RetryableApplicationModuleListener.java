package com.example.app.common.events;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import com.example.app.common.transaction.Retriable;
import org.springframework.core.annotation.AliasFor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.modulith.events.ApplicationModuleListener;

/**
 * An {@link ApplicationModuleListener} that retries the failures a concurrent writer causes: two transactions
 * touching the same aggregate, where the loser can simply try again on the state the winner left behind.
 *
 * <p>
 * Everything else is left to the event publication registry, which keeps the failed publication for the next
 * application start. Retrying an exception that will fail again only delays that.
 *
 * <p>
 * The listener is a unit of work ({@link Retriable}): it runs in its own transaction inside its async task, and
 * each retry runs in a new transaction on freshly read aggregates. Each attribute overrides one default, e.g.
 * {@code @RetryableApplicationModuleListener(maxRetries = 10)}.
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@ApplicationModuleListener
@Retriable
public @interface RetryableApplicationModuleListener {

    /** Exception types to retry. Defaults to the two a concurrent writer provokes. */
    @AliasFor(annotation = Retriable.class, attribute = "includes")
    Class<? extends Throwable>[] includes() default {
            OptimisticLockingFailureException.class, DataIntegrityViolationException.class
    };

    /** Exception types never to retry, even when covered by {@link #includes()}. */
    @AliasFor(annotation = Retriable.class, attribute = "excludes")
    Class<? extends Throwable>[] excludes() default {};

    /** Attempts after the initial one. */
    @AliasFor(annotation = Retriable.class, attribute = "maxRetries")
    int maxRetries() default 4;

    /** Delay before the first retry, in milliseconds. */
    @AliasFor(annotation = Retriable.class, attribute = "delay")
    long delay() default 100;

    /** Factor the delay grows by after every attempt, so that contention eases off rather than repeats. */
    @AliasFor(annotation = Retriable.class, attribute = "multiplier")
    double multiplier() default 2.0;

    /** Upper bound for the growing delay, in milliseconds. */
    @AliasFor(annotation = Retriable.class, attribute = "maxDelay")
    long maxDelay() default 2000;

    /**
     * Random spread added to or subtracted from each delay, in milliseconds, so competing handlers do not retry in
     * lockstep.
     */
    @AliasFor(annotation = Retriable.class, attribute = "jitter")
    long jitter() default 50;

    /** Identifies the publication in the event publication registry; defaults to the method signature. */
    @AliasFor(annotation = ApplicationModuleListener.class, attribute = "id")
    String id() default "";

    /** SpEL expression deciding whether the event is handled at all. */
    @AliasFor(annotation = ApplicationModuleListener.class, attribute = "condition")
    String condition() default "";
}
