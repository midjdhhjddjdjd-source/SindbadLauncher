/** Loads one shared library on the device and says whether Android's loader accepted it. */
public final class Loader {
    public static void main(String[] args) {
        if (args.length != 1) {
            System.out.println("usage: Loader <path-to-so>");
            return;
        }
        try {
            System.load(args[0]);
            System.out.println("LOADED: " + args[0]);
        } catch (Throwable failure) {
            System.out.println("LOAD_FAILED: " + failure);
            Throwable cause = failure.getCause();
            while (cause != null) {
                System.out.println("  caused by: " + cause);
                cause = cause.getCause();
            }
        }
    }
}
