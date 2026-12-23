package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Component;

/** Satisfies {@code applicationServicesAreProxyable}: no public method to intercept. */
@Component
final class FinalWithoutPublicMethods {

    void run() {
    }
}
