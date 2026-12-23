package archfixtures.applicationservicesareproxyable.app;

/** Satisfies {@code applicationServicesAreProxyable}: not a Spring component. */
public final class FinalValue {

    public String name() {
        return "value";
    }
}
