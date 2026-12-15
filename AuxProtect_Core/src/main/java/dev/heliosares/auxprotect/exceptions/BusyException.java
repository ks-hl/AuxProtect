package dev.heliosares.auxprotect.exceptions;

/**
 * Thrown by the API when the database is busy; extends KshLib's type so internal code catching it keeps working.
 */
public class BusyException extends dev.kshl.kshlib.exceptions.BusyException {
    public BusyException(dev.kshl.kshlib.exceptions.BusyException cause) {
        super(cause.getMessage());
        initCause(cause);
    }

    public BusyException(String message) {
        super(message);
    }

    /**
     * Returns the exception itself when it is already an AuxProtect BusyException, else wraps it.
     */
    public static BusyException wrap(dev.kshl.kshlib.exceptions.BusyException e) {
        if (e instanceof BusyException busy) return busy;
        return new BusyException(e);
    }
}
