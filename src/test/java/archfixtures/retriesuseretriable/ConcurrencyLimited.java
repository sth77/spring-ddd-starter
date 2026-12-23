package archfixtures.retriesuseretriable;

import org.springframework.resilience.annotation.ConcurrencyLimit;

/** Violates {@code retriesUseRetriable}: Spring's resilience annotations are not activated. */
public class ConcurrencyLimited {

    @ConcurrencyLimit(1)
    public void save() {
    }
}
