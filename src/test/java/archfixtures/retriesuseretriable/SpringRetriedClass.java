package archfixtures.retriesuseretriable;

import org.springframework.resilience.annotation.Retryable;

/** Violates {@code retriesUseRetriable}: retries every method with Spring's annotation on the class. */
@Retryable
public class SpringRetriedClass {

    public void save() {
    }
}
