package com.karolex.hydrodynamics.solver.model;

/** The network has no unique static state (theory, Theorems 3 and 5). */
public class SingularNetwork extends RuntimeException {
    public SingularNetwork(String message) {
        super(message);
    }
}
