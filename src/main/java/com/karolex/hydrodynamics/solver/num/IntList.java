package com.karolex.hydrodynamics.solver.num;

import java.util.Arrays;

/** A growable list of ints. */
public final class IntList {
    public int[] a;
    public int size;

    public IntList() {
        a = new int[8];
    }

    public IntList(int capacity) {
        a = new int[Math.max(capacity, 1)];
    }

    public static IntList of(int... values) {
        IntList l = new IntList(values.length);
        for (int v : values) l.add(v);
        return l;
    }

    public void add(int v) {
        if (size == a.length) a = Arrays.copyOf(a, 2 * size + 1);
        a[size++] = v;
    }

    public void addAll(IntList o) {
        for (int i = 0; i < o.size; i++) add(o.a[i]);
    }

    public int get(int i) {
        return a[i];
    }

    public void set(int i, int v) {
        a[i] = v;
    }

    public int last() {
        return a[size - 1];
    }

    public int pop() {
        return a[--size];
    }

    public void clear() {
        size = 0;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    public int indexOf(int v) {
        for (int i = 0; i < size; i++) if (a[i] == v) return i;
        return -1;
    }

    public boolean contains(int v) {
        return indexOf(v) >= 0;
    }

    /** Removes the first occurrence of v, keeping the order of the others. */
    public boolean remove(int v) {
        int i = indexOf(v);
        if (i < 0) return false;
        System.arraycopy(a, i + 1, a, i, size - i - 1);
        size--;
        return true;
    }

    /** Removes the entry at index i, keeping the order of the others. */
    public int removeAt(int i) {
        int v = a[i];
        System.arraycopy(a, i + 1, a, i, size - i - 1);
        size--;
        return v;
    }

    public void sort() {
        Arrays.sort(a, 0, size);
    }

    public int[] toArray() {
        return Arrays.copyOf(a, size);
    }

    @Override
    public String toString() {
        return Arrays.toString(toArray());
    }
}
