package com.nimbus.testing;

import java.util.ArrayList;
import java.util.List;

/**
 * Minimal dependency-free test harness (no JUnit jar needed, keeping the
 * project 100% JDK-only). Each test registers a name + runnable; failures
 * collect instead of aborting so one run reports everything.
 */
public final class TestKit {

    private record Failure(String test, String reason) {
    }

    private final List<Failure> failures = new ArrayList<>();
    private int passed = 0;

    public void test(String name, Runnable body) {
        try {
            body.run();
            passed++;
            System.out.println("  PASS  " + name);
        } catch (AssertionError | Exception e) {
            failures.add(new Failure(name, e.getMessage() == null ? e.toString() : e.getMessage()));
            System.out.println("  FAIL  " + name + "  -> " + e.getMessage());
        }
    }

    public static void assertEquals(Object expected, Object actual) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Returns true when everything passed. */
    public boolean report(String suite) {
        System.out.println(suite + ": " + passed + " passed, " + failures.size() + " failed");
        return failures.isEmpty();
    }
}
