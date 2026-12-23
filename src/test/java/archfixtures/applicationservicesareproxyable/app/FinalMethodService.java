package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Service;

/** Violates {@code applicationServicesAreProxyable}: its proxy cannot override the final method. */
@Service
public class FinalMethodService {

    public final void save() {
    }
}
