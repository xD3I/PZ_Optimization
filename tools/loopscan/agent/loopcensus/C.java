package loopcensus;

/** Counters the instrumented game code bumps: one slot per loop header, one per loop-bearing or recursive method. Racy on purpose. */
public final class C {
    public static final long[] n = new long[60000];
    private C() { }
}
