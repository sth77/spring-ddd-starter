package archfixtures.unitofwork.app;

/** An interface in the application ring, such as a repository: nothing implements a transaction for it. */
public interface RingInterface {

    void change();
}
