package com.example.app.common.transaction;

import org.jmolecules.ddd.types.Repository;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodClassKey;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.RuleBasedTransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttribute;
import org.springframework.transaction.interceptor.TransactionAttributeSource;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Decides which methods are units of work and with which transaction setting.
 *
 * <ul>
 * <li>Every public method of an application-ring bean (not a configuration class, and not a final class, which
 * cannot be proxied): its {@code @Transactional} if it declares one, otherwise {@code REQUIRED}.</li>
 * <li>The {@code doWith} method of a jMolecules {@link Repository}, such as {@code AggregateRepository.doWith}: its
 * own {@code @Transactional}.</li>
 * <li>Any other method that carries {@link Retriable}: its {@code @Transactional}, if any.</li>
 * </ul>
 */
final class UnitOfWorkMethods {

    private static final TransactionAttribute DEFAULT = new RuleBasedTransactionAttribute();

    private final TransactionAttributeSource annotations = new AnnotationTransactionAttributeSource(false);
    private final Map<MethodClassKey, Retriable> policies = new ConcurrentHashMap<>();

    /** Whether the method is a unit of work; only then is it retried. */
    boolean isUnitOfWork(Method method, Class<?> targetClass) {
        if (method.getDeclaringClass() == Object.class) {
            return false;
        }
        return isDoWith(method, targetClass)
                || isApplicationService(method, targetClass)
                || hasRetriable(method, targetClass);
    }

    /** The transaction setting the method runs with: its annotation, else the application-ring default. */
    @Nullable
    TransactionAttribute transactionOf(Method method, Class<?> targetClass) {
        var declared = annotations.getTransactionAttribute(method, targetClass);
        if (declared != null) {
            return declared;
        }
        return defaultTransactionOf(method, targetClass);
    }

    /** The application-ring default for a public method that declares no {@code @Transactional}, else null. */
    @Nullable
    TransactionAttribute defaultTransactionOf(Method method, Class<?> targetClass) {
        if (method.getDeclaringClass() == Object.class
                || !isApplicationService(method, targetClass)
                || annotations.getTransactionAttribute(method, targetClass) != null) {
            return null;
        }
        return DEFAULT;
    }

    Retriable retryPolicyOf(Method method, Class<?> targetClass) {
        return policies.computeIfAbsent(new MethodClassKey(method, targetClass),
                key -> findRetryPolicy(method, targetClass));
    }

    private static Retriable findRetryPolicy(Method method, Class<?> targetClass) {
        var specific = AopUtils.getMostSpecificMethod(method, targetClass);
        var policy = AnnotatedElementUtils.findMergedAnnotation(specific, Retriable.class);
        if (policy == null) {
            policy = AnnotatedElementUtils.findMergedAnnotation(targetClass, Retriable.class);
        }
        return policy != null ? policy : RetryInterceptor.DEFAULT_POLICY;
    }

    private static boolean isDoWith(Method method, Class<?> targetClass) {
        return method.getName().equals("doWith") && Repository.class.isAssignableFrom(targetClass);
    }

    private static boolean isApplicationService(Method method, Class<?> targetClass) {
        return Modifier.isPublic(method.getModifiers())
                && !Modifier.isStatic(method.getModifiers())
                && !targetClass.isInterface()
                && !Modifier.isFinal(targetClass.getModifiers())
                && !targetClass.isRecord()
                && !AnnotatedElementUtils.hasAnnotation(targetClass, Configuration.class)
                && !AnnotatedElementUtils.hasAnnotation(targetClass, ConfigurationProperties.class)
                && Rings.inApplicationRing(targetClass);
    }

    private static boolean hasRetriable(Method method, Class<?> targetClass) {
        var specific = AopUtils.getMostSpecificMethod(method, targetClass);
        return AnnotatedElementUtils.hasAnnotation(specific, Retriable.class)
                || AnnotatedElementUtils.hasAnnotation(targetClass, Retriable.class);
    }
}
