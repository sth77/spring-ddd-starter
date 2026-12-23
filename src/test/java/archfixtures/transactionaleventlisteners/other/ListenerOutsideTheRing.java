package archfixtures.transactionaleventlisteners.other;

import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Satisfies {@code transactionalEventListenersLeaveTheCompletedTransaction}: outside the application ring, no default
 * applies.
 */
public class ListenerOutsideTheRing {

    @TransactionalEventListener
    public void on(String event) {
    }
}
