package archfixtures.applicationservicesareproxyable.other;

import org.springframework.stereotype.Service;

/** Satisfies {@code applicationServicesAreProxyable}: outside the application ring. */
@Service
public final class FinalOutsideTheRing {

    public void save() {
    }
}
