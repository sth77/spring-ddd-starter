package archfixtures.transactionaleventlisteners.app;

import com.example.app.common.events.RetryableApplicationModuleListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Satisfies {@code transactionalEventListenersLeaveTheCompletedTransaction} with every method. */
public class SeparateListeners {

    @RetryableApplicationModuleListener
    public void moduleListener(String event) {
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @TransactionalEventListener
    public void requiresNew(String event) {
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @TransactionalEventListener
    public void notSupported(String event) {
    }

    @Async
    @TransactionalEventListener
    public void async(String event) {
    }

    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    public void beforeCommit(String event) {
    }
}
