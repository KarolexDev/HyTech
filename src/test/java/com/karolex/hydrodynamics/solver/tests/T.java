package com.karolex.hydrodynamics.solver.tests;

/** Assertions for the tests. */
public final class T {
    private T() {
    }

    public static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void near(double a, double b, double tol, String message) {
        if (!(Math.abs(a - b) <= tol)) throw new AssertionError(message + ": " + a + " vs " + b + " (tol " + tol + ")");
    }

    public static void small(double value, double tol, String message) {
        if (!(Math.abs(value) <= tol)) throw new AssertionError(message + ": " + value + " > " + tol);
    }

    public interface Body {
        void run() throws Exception;
    }

    public static <E extends Throwable> E raises(Class<E> type, Body body, String message) {
        try {
            body.run();
        } catch (Throwable e) {
            if (type.isInstance(e)) return type.cast(e);
            throw new AssertionError(message + ": raised " + e, e);
        }
        throw new AssertionError(message + ": nothing raised");
    }
}
