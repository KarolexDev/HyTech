package com.karolex.hydrodynamics.solver.tests;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;

/**
 * The ported solver tests (Playground's own runner, {@link Run}) as JUnit tests: every public
 * static test* method of {@link Run#CLASSES}. Run them with `./gradlew solverTest`.
 */
@Tag("solver")
class SolverSuite {
    @TestFactory
    Stream<DynamicTest> solverTests() {
        return Arrays.stream(Run.CLASSES).flatMap(c -> Arrays.stream(c.getDeclaredMethods())
                .filter(m -> m.getName().startsWith("test") && Modifier.isStatic(m.getModifiers()))
                .sorted((a, b) -> a.getName().compareTo(b.getName()))
                .map(m -> DynamicTest.dynamicTest(c.getSimpleName() + "." + m.getName(), () -> invoke(m))));
    }

    private static void invoke(Method m) throws Throwable {
        try {
            m.setAccessible(true);
            m.invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
