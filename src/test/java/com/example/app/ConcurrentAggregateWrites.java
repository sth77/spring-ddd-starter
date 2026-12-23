package com.example.app;

import com.example.app.common.model.AbstractAggregate;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.spi.BootstrapContext;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.event.spi.EventType;
import org.hibernate.event.spi.PostLoadEvent;
import org.hibernate.event.spi.PostLoadEventListener;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.jpa.boot.spi.IntegratorProvider;
import org.hibernate.jpa.boot.spi.JpaSettings;
import org.jmolecules.ddd.types.Identifier;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.hibernate.autoconfigure.HibernatePropertiesCustomizer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;

/**
 * Test hook for real optimistic-lock conflicts: right after a read-write transaction loaded the armed aggregate
 * (the type and id a test names), another thread commits a change of that aggregate, so the loading
 * transaction now holds a stale copy. A Hibernate post-load listener, so it fires whatever path loads the
 * aggregate (repository default method, service, query, async listener). Loads in read-only transactions and
 * loads by the hook's own thread do not count. Only contexts that import {@link Config} have the listener.
 */
public final class ConcurrentAggregateWrites implements PostLoadEventListener {

    private static final ThreadLocal<Boolean> HOOK_THREAD = ThreadLocal.withInitial(() -> false);
    private static volatile @Nullable Arming arming;

    private record Arming(Class<?> type, Identifier id, int conflictingLoads, IntConsumer change,
            AtomicInteger loads) {
    }

    /**
     * On each of the first {@code conflictingLoads} loads of the aggregate in a read-write transaction, runs
     * {@code change} (given the load's number, from 1) in another thread and waits for it to commit. Returns
     * the counter of those loads.
     */
    public static AtomicInteger arm(Class<? extends AbstractAggregate<?, ?>> type, Identifier id,
            int conflictingLoads, IntConsumer change) {
        var loads = new AtomicInteger();
        arming = new Arming(type, id, conflictingLoads, change, loads);
        return loads;
    }

    public static void disarm() {
        arming = null;
    }

    @Override
    public void onPostLoad(PostLoadEvent event) {
        var current = arming;
        if (current == null
                || HOOK_THREAD.get()
                || !current.type().isInstance(event.getEntity())
                || !((AbstractAggregate<?, ?>) event.getEntity()).getId().equals(current.id())
                || !TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            return;
        }
        var load = current.loads().incrementAndGet();
        if (load <= current.conflictingLoads()) {
            CompletableFuture.runAsync(() -> {
                HOOK_THREAD.set(true);
                try {
                    current.change().accept(load);
                } finally {
                    HOOK_THREAD.remove();
                }
            }).join();
        }
    }

    /** Registers the listener with Hibernate. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        HibernatePropertiesCustomizer concurrentAggregateWritesIntegrator() {
            Integrator integrator = new Integrator() {
                @Override
                public void integrate(Metadata metadata, BootstrapContext bootstrapContext,
                        SessionFactoryImplementor sessionFactory) {
                    sessionFactory.getEventListenerRegistry()
                            .appendListeners(EventType.POST_LOAD, new ConcurrentAggregateWrites());
                }
            };
            IntegratorProvider provider = () -> List.of(integrator);
            return properties -> properties.put(JpaSettings.INTEGRATOR_PROVIDER, provider);
        }
    }
}
