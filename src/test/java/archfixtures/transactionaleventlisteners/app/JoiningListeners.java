package archfixtures.transactionaleventlisteners.app;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Violates {@code transactionalEventListenersLeaveTheCompletedTransaction} with every method. */
public class JoiningListeners {

    @TransactionalEventListener
    public void byDefault(String event) {
    }

    @Transactional
    @TransactionalEventListener
    public void required(String event) {
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_ROLLBACK)
    public void afterRollback(String event) {
    }
}
