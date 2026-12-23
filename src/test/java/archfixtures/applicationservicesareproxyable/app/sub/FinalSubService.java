package archfixtures.applicationservicesareproxyable.app.sub;

import org.springframework.stereotype.Service;

/** Violates {@code applicationServicesAreProxyable}: its package inherits the application ring. */
@Service
public final class FinalSubService {

    public void save() {
    }
}
