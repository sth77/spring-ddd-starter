package com.example.app._application;

import com.example.app.common.transaction.Retriable;
import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Test bean in the application ring whose attempts fail on demand; see {@link UnitOfWorkIT}. Its methods carry no
 * {@code @Transactional} or {@code @Retriable} unless a test needs the deviation.
 */
public class UnitOfWorkProbe {

    private final AtomicInteger attempts = new AtomicInteger();
    private final AtomicInteger succeeded = new AtomicInteger();
    private final List<Object> transactions = new CopyOnWriteArrayList<>();
    private volatile int failingAttempts;
    private volatile boolean failAtCommit;
    private volatile Supplier<RuntimeException> failure = UnitOfWorkProbe::conflict;
    private volatile @Nullable UnitOfWorkProbe inner;

    void reset() {
        attempts.set(0);
        succeeded.set(0);
        transactions.clear();
        failingAttempts = 0;
        failAtCommit = false;
        failure = UnitOfWorkProbe::conflict;
    }

    void calls(UnitOfWorkProbe inner) {
        this.inner = inner;
    }

    /** The first {@code count} attempts throw a version conflict in the method. */
    void failFirstAttempts(int count) {
        failingAttempts = count;
    }

    /** The first {@code count} attempts throw {@code failure} in the method. */
    void failFirstAttempts(int count, Supplier<RuntimeException> failure) {
        this.failure = failure;
        failingAttempts = count;
    }

    /** The first attempt fails with a version conflict when its transaction commits. */
    void failFirstAttemptAtCommit() {
        failAtCommit = true;
    }

    int attempts() {
        return attempts.get();
    }

    int succeeded() {
        return succeeded.get();
    }

    /** The transaction of each attempt, or {@code "none"} for an attempt that ran without one. */
    List<Object> transactions() {
        return transactions;
    }

    public String plain() {
        return attempt();
    }

    public String callingInner() {
        attempts.incrementAndGet();
        return innerProbe().plain();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String notSupported() {
        return attempt();
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public String notSupportedCallingInner() {
        attempts.incrementAndGet();
        return innerProbe().plain();
    }

    @Retriable(maxRetries = 0)
    public String optedOut() {
        return attempt();
    }

    @Retriable(maxRetries = 1, delay = 0)
    public String oneRetry() {
        return attempt();
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Retriable(maxRetries = 1, delay = 0)
    public String requiresNew() {
        return attempt();
    }

    @Retriable(includes = IllegalStateException.class, delay = 0)
    public String retryingIllegalState() {
        return attempt();
    }

    @Retriable(includes = RuntimeException.class, excludes = IllegalStateException.class, delay = 0)
    public String excludingIllegalState() {
        return attempt();
    }

    @Async
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void async() {
        attempt();
    }

    private UnitOfWorkProbe innerProbe() {
        var probe = inner;
        if (probe == null) {
            throw new IllegalStateException("no inner probe");
        }
        return probe;
    }

    private String attempt() {
        var attempt = attempts.incrementAndGet();
        transactions.add(TransactionSynchronizationManager.isActualTransactionActive()
                ? TransactionAspectSupport.currentTransactionStatus()
                : "none");
        if (attempt <= failingAttempts) {
            throw failure.get();
        }
        if (attempt == 1 && failAtCommit) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw conflict();
                }
            });
        }
        succeeded.incrementAndGet();
        return "ok";
    }

    private static RuntimeException conflict() {
        return new ObjectOptimisticLockingFailureException(Object.class, "stale");
    }
}
