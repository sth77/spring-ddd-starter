package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Service;

/** Satisfies {@code applicationServicesAreProxyable}: not final. */
@Service
public class OpenService {

    public void save() {
    }
}
