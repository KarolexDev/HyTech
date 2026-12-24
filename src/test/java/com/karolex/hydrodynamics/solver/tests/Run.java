package com.karolex.hydrodynamics.solver.tests;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Runs the tests: every public static method named test* of the classes below.
 *
 *   bash build.sh test                    all
 *   bash build.sh test NumTest            one class
 *   bash build.sh test NumTest.testQr     one test
 */
public final class Run {
    static final Class<?>[] CLASSES = {
            NumTest.class,
            LawTest.class,
            SolverTest.class,
            FullTest.class,
    };

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        int passed = 0;
        List<String> failed = new ArrayList<>();
        for (Class<?> c : CLASSES) {
            Method[] methods = c.getDeclaredMethods();
            Arrays.sort(methods, (a, b) -> a.getName().compareTo(b.getName()));
            for (Method m : methods) {
                if (!m.getName().startsWith("test") || !Modifier.isStatic(m.getModifiers())) continue;
                String name = c.getSimpleName() + "." + m.getName();
                if (args.length > 0 && Arrays.stream(args).noneMatch(a -> name.equals(a) || c.getSimpleName().equals(a)))
                    continue;
                long t = System.nanoTime();
                try {
                    m.invoke(null);
                    passed++;
                    System.out.printf("  ok    %-55s %7.0f ms%n", name, (System.nanoTime() - t) / 1e6);
                } catch (java.lang.reflect.InvocationTargetException e) {
                    failed.add(name);
                    System.out.printf("  FAIL  %s%n", name);
                    Throwable cause = e.getCause();
                    System.out.println("        " + cause);
                    StackTraceElement[] st = cause.getStackTrace();
                    for (int i = 0; i < Math.min(st.length, 8); i++) System.out.println("          at " + st[i]);
                }
            }
        }
        System.out.printf("%d passed, %d failed in %.1f s%n", passed, failed.size(), (System.nanoTime() - start) / 1e9);
        if (!failed.isEmpty()) {
            System.out.println("failed: " + failed);
            System.exit(1);
        }
    }
}
