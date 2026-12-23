package com.example.app.common.transaction;

import org.springframework.aop.Advisor;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.StaticMethodMatcherPointcut;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.Ordered;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.lang.reflect.Method;

/**
 * The units of work: two advisors, applied by the auto-proxy creator.
 *
 * <ul>
 * <li>The retry advisor wraps every unit of work ({@link UnitOfWorkMethods}) outside the transaction advice, so
 * each attempt runs in a new transaction. {@code @EnableAsync}'s advice still goes outermost, so an
 * {@code @Async} method retries inside its task.</li>
 * <li>The default-transaction advisor gives an application-ring method that declares no {@code @Transactional}
 * a {@code REQUIRED} transaction; a declared one is applied by Spring's own transaction advisor, as before.
 * </li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class UnitOfWorkConfiguration {

    /** Outside the transaction advisors, which have the lowest precedence. */
    static final int RETRY_ORDER = Ordered.LOWEST_PRECEDENCE - 100;

    private static final UnitOfWorkMethods METHODS = new UnitOfWorkMethods();

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor unitOfWorkRetryAdvisor() {
        var advisor = new DefaultPointcutAdvisor(new StaticMethodMatcherPointcut() {
            @Override
            public boolean matches(Method method, Class<?> targetClass) {
                return METHODS.isUnitOfWork(method, targetClass);
            }
        }, new RetryInterceptor(METHODS));
        advisor.setOrder(RETRY_ORDER);
        return advisor;
    }

    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor applicationRingTransactionAdvisor(BeanFactory beanFactory) {
        var interceptor = new TransactionInterceptor();
        interceptor.setTransactionAttributeSource((method,
                targetClass) -> targetClass == null ? null : METHODS.defaultTransactionOf(method, targetClass));
        interceptor.setBeanFactory(beanFactory);
        var advisor = new DefaultPointcutAdvisor(new StaticMethodMatcherPointcut() {
            @Override
            public boolean matches(Method method, Class<?> targetClass) {
                return METHODS.defaultTransactionOf(method, targetClass) != null;
            }
        }, interceptor);
        advisor.setOrder(Ordered.LOWEST_PRECEDENCE);
        return advisor;
    }
}
