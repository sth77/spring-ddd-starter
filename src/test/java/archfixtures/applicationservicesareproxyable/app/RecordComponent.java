package archfixtures.applicationservicesareproxyable.app;

import org.springframework.stereotype.Component;

/** Violates {@code applicationServicesAreProxyable}: a record is final. */
@Component
public record RecordComponent(String name) {

    public void save() {
    }
}
