package archfixtures.retriesuseretriable;

import org.springframework.resilience.annotation.Retryable;

/** Violates {@code retriesUseRetriable}: retries with Spring's annotation. */
public class SpringRetried {

    @Retryable
    public void save() {
    }
}
