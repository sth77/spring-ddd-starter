package com.example.app._infrastructure;

import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** Test bean in the infrastructure ring whose first attempt fails; see {@code UnitOfWorkIT}. */
public class InfrastructureProbe {

    private final AtomicInteger attempts = new AtomicInteger();
    private final List<Boolean> inTransaction = new CopyOnWriteArrayList<>();

    public void reset() {
        attempts.set(0);
        inTransaction.clear();
    }

    public int attempts() {
        return attempts.get();
    }

    /** Whether each attempt ran in a transaction. */
    public List<Boolean> inTransaction() {
        return inTransaction;
    }

    public String failOnce() {
        inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
        if (attempts.incrementAndGet() == 1) {
            throw new ObjectOptimisticLockingFailureException(Object.class, "stale");
        }
        return "ok";
    }
}
