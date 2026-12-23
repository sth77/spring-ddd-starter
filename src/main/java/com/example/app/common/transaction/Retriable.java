package com.example.app.common.transaction;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * The retry policy of a unit of work: a call that begins a transaction. Every public method of an
 * application-ring bean, and the {@code doWith} method of a repository, is retried with the defaults below
 * without this annotation; it is written only to change the policy, or to switch the retry off with
 * {@code maxRetries = 0} (a method whose side effects a rollback does not undo, such as storing a file). On any
 * other bean, it makes a method that begins a transaction (through its own {@code @Transactional}) a retried unit
 * of work; on a method without a transaction it has no effect.
 *
 * <p>
 * Only the call that begins the transaction retries, so each attempt runs in a new transaction on freshly read
 * aggregates; a call that joins a running transaction, or runs without one, is never retried itself. May be used
 * as a meta-annotation, as {@code @RetryableApplicationModuleListener} does.
 */
@Target({ElementType.METHOD, ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Retriable {

    /** Failures that are retried: the failure itself or one of its causes is an instance of one of these. */
    Class<? extends Throwable>[] includes() default OptimisticLockingFailureException.class;

    /** Failures never retried, even when covered by {@link #includes()}: the failure or one of its causes. */
    Class<? extends Throwable>[] excludes() default {};

    /** Retries after the first attempt; {@code 0} switches the retry off. */
    int maxRetries() default 3;

    /** Milliseconds before the first retry. */
    long delay() default 50;

    /** Factor applied to the delay after each retry. */
    double multiplier() default 1.0;

    /** Upper bound for the growing delay, in milliseconds. */
    long maxDelay() default Long.MAX_VALUE;

    /** Random spread added to or subtracted from each delay, in milliseconds. */
    long jitter() default 0;
}
