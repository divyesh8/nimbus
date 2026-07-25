package com.nimbus;

public final class TestMain {

    public static void main(String[] args) {
        boolean ok = true;
        System.out.println("== RESP codec ==");
        ok &= RespCodecTest.run();
        System.out.println("== DataStore ==");
        ok &= DataStoreTest.run();
        System.out.println("== AOF persistence ==");
        ok &= AofPersistenceTest.run();
        System.out.println("== Typed commands (lists/hashes/sets) ==");
        ok &= TypedCommandsTest.run();
        System.out.println("== Replication ==");
        ok &= ReplicationTest.run();
        System.out.println(ok ? "ALL TESTS PASSED" : "TESTS FAILED");
        System.exit(ok ? 0 : 1);
    }
}
