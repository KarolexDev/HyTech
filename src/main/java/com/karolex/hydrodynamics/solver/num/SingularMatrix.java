package com.karolex.hydrodynamics.solver.num;

/** A factorization found no usable pivot: the matrix is singular (to working precision). */
public class SingularMatrix extends RuntimeException {
    public SingularMatrix(String message) {
        super(message);
    }
}
