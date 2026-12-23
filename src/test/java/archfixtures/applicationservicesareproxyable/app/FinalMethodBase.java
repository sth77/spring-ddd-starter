package archfixtures.applicationservicesareproxyable.app;

/** Not a component itself: gives {@link FinalMethodInheritingService} its final method. */
public abstract class FinalMethodBase {

    public final void save() {
    }
}
