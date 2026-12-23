package com.example.app.common.transaction;

import lombok.extern.slf4j.Slf4j;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.ProxyMethodInvocation;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.AopProxyUtils;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.annotation.MergedAnnotation;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Retries a unit of work that begins a transaction: each attempt runs the rest of the advice chain, so the
 * transaction advice inside begins a new transaction and the method reads its aggregates afresh. A call that
 * joins a running transaction, or runs without one, proceeds once: a failed attempt has marked the caller's
 * transaction rollback-only, so only the call that began it can try again.
 * <p>
 * When the retries run out on a thread that serves no web request (an event listener, a runner, a scheduled
 * job) and outside any enclosing transaction, nobody waits for the outcome, so the give-up is logged as an error
 * for an operator to follow up. A web request answers its client (409 for a version conflict), and an enclosing
 * unit of work handles the failure itself, so there it is logged at debug only.
 */
@Slf4j
final class RetryInterceptor implements MethodInterceptor {

    static final Retriable DEFAULT_POLICY = MergedAnnotation.of(Retriable.class).synthesize();

    private final UnitOfWorkMethods methods;

    RetryInterceptor(UnitOfWorkMethods methods) {
        this.methods = methods;
    }

    @Override
    public @Nullable Object invoke(MethodInvocation invocation) throws Throwable {
        var method = invocation.getMethod();
        var target = invocation.getThis();
        var targetClass = target != null ? targetClassOf(target, method) : method.getDeclaringClass();
        var policy = methods.retryPolicyOf(method, targetClass);
        if (policy.maxRetries() <= 0
                || !beginsTransaction(methods.transactionOf(method, targetClass))
                || !(invocation instanceof ProxyMethodInvocation proxyInvocation)) {
            return invocation.proceed();
        }
        var enclosed = TransactionSynchronizationManager.isActualTransactionActive();
        var delay = policy.delay();
        for (var retry = 1;; retry++) {
            try {
                return proxyInvocation.invocableClone().proceed();
            } catch (Throwable failure) {
                if (!isIncluded(failure, policy)) {
                    throw failure;
                }
                if (retry > policy.maxRetries()) {
                    logGiveUp(targetClass, method, policy, failure, enclosed);
                    throw failure;
                }
                log.debug("Retry {} of {} of {}.{} after {}", retry, policy.maxRetries(),
                        targetClass.getSimpleName(), method.getName(), failure.toString());
                pause(withJitter(delay, policy.jitter()), failure);
                delay = nextDelay(delay, policy);
            }
        }
    }

    /**
     * The failure itself travels on to the caller, which reports it with its stack (a web request answers it,
     * the async exception handler logs it, Spring Boot logs a failed startup runner), so this
     * logs one line without the stack. An error only when nobody waits: no web request on the thread, and no
     * enclosing transaction whose own unit of work handles the failure.
     */
    private static void logGiveUp(Class<?> targetClass, Method method, Retriable policy, Throwable failure,
            boolean enclosed) {
        if (enclosed || RequestContextHolder.getRequestAttributes() != null) {
            log.debug("Gave up {}.{} after {} retries: {}", targetClass.getSimpleName(), method.getName(),
                    policy.maxRetries(), failure.toString());
        } else {
            log.error("Gave up {}.{} after {} retries; no caller waits for it, so its work is not done: {}",
                    targetClass.getSimpleName(), method.getName(), policy.maxRetries(), failure.toString());
        }
    }

    /**
     * The class the unit of work belongs to, for its log lines and its type-level {@link Retriable}. A Spring Data
     * repository is itself an interface proxy whose target class is the generic implementation
     * ({@code SimpleJpaRepository}), so for one this is the repository interface that declares or inherits the
     * method.
     */
    private static Class<?> targetClassOf(Object target, Method method) {
        if (target instanceof Advised && Proxy.isProxyClass(target.getClass())) {
            for (var userInterface : AopProxyUtils.proxiedUserInterfaces(target)) {
                if (method.getDeclaringClass().isAssignableFrom(userInterface)) {
                    return userInterface;
                }
            }
        }
        return AopUtils.getTargetClass(target);
    }

    private static boolean beginsTransaction(@Nullable TransactionDefinition transaction) {
        if (transaction == null) {
            return false;
        }
        return switch (transaction.getPropagationBehavior()) {
            case TransactionDefinition.PROPAGATION_REQUIRES_NEW -> true;
            case TransactionDefinition.PROPAGATION_REQUIRED, TransactionDefinition.PROPAGATION_NESTED ->
                !TransactionSynchronizationManager.isActualTransactionActive();
            default -> false;
        };
    }

    private static boolean isIncluded(Throwable failure, Retriable policy) {
        return isCausedBy(failure, policy.includes()) && !isCausedBy(failure, policy.excludes());
    }

    private static boolean isCausedBy(Throwable failure, Class<? extends Throwable>[] types) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
            for (var type : types) {
                if (type.isInstance(cause)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The delay before the next retry: the current one grown by the multiplier, at most {@code maxDelay}. */
    static long nextDelay(long delay, Retriable policy) {
        return Math.min(Math.round(delay * policy.multiplier()), policy.maxDelay());
    }

    /** The delay moved by a random amount of at most {@code jitter} either way, never below zero. */
    static long withJitter(long delay, long jitter) {
        if (jitter <= 0) {
            return delay;
        }
        return Math.max(0, delay + ThreadLocalRandom.current().nextLong(-jitter, jitter + 1));
    }

    private static void pause(long millis, Throwable failure) throws Throwable {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure.addSuppressed(interrupted);
            throw failure;
        }
    }
}
