package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Service;

/** Violates {@code applicationServicesAreProxyable}: inherits a final method. */
@Service
public class FinalMethodInheritingService extends FinalMethodBase {
}
