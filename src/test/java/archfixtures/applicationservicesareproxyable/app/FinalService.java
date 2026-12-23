package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Service;

/** Violates {@code applicationServicesAreProxyable}: a final application service. */
@Service
public final class FinalService {

    public void save() {
    }
}
