package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Service;

/** Violates {@code applicationServicesAreProxyable}: final, with a public method it inherits. */
@Service
public final class FinalInheritingService extends BaseService {
}
