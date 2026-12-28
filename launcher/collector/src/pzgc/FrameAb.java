/* Copyright (c) 2026 the PZ Optimization project. GNU General Public License version 2 with the Classpath Exception: see LICENSE. */ package pzgc;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import com.oracle.svm.core.log.Log;
import com.oracle.svm.core.option.RuntimeOptionKey;

/**
 * For measurements: options of the collector that change to and fro while the game runs, so that both sides see the same
 * scene, machine load and warmth. -XX:FrameAb=400 -XX:FrameAbOptions=FrameHintPercent=60,FrameMarkerRests=true: every 400
 * ms either the values of the command line (arm 0) or these (arm 1), in random pairs. "AB epoch-ms arm" goes to the log.
 * Several sets, separated by a slash, are arms 1, 2, ... Only options that are read at every use can change.
 */
final class FrameAb {
    private static final String[] NAMES;
    private static final RuntimeOptionKey<?>[] KEYS;

    static {
        /* While the image is built. */
        List<String> names = new ArrayList<>();
        List<RuntimeOptionKey<?>> keys = new ArrayList<>();
        for (Field f : FrameGCOptions.class.getDeclaredFields()) {
            if (RuntimeOptionKey.class.isAssignableFrom(f.getType())) {
                try {
                    keys.add((RuntimeOptionKey<?>) f.get(null));
                    names.add(f.getName());
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        NAMES = names.toArray(new String[0]);
        KEYS = keys.toArray(new RuntimeOptionKey<?>[0]);
    }

    private static int[][] which;
    private static Object[][] value;
    private static Object[] first; /* by option: the value of the command line */
    private static int[] order;
    private static int next;
    private static long until;
    private static long seed;

    private FrameAb() {
    }

    /** On the game thread at the end of a picture. */
    static void frameEnd(long now, int period) {
        if (now < until) {
            return;
        }
        if (which == null) {
            parse();
        }
        if (next == order.length) {
            for (int i = order.length - 1; i > 0; i--) {
                seed = seed * 6364136223846793005L + 1442695040888963407L;
                int j = (int) ((seed >>> 33) % (i + 1));
                int t = order[i];
                order[i] = order[j];
                order[j] = t;
            }
            next = 0;
        }
        int arm = order[next++];
        for (int[] set : which) {
            for (int k : set) {
                set(k, first[k]);
            }
        }
        if (arm > 0) {
            for (int i = 0; i < which[arm - 1].length; i++) {
                set(which[arm - 1][i], value[arm - 1][i]);
            }
        }
        until = now + period * 1_000_000L;
        Log.log().string("AB ").signed(System.currentTimeMillis()).string(" ").signed(arm).newline();
    }

    @SuppressWarnings("unchecked")
    private static void set(int key, Object v) {
        ((RuntimeOptionKey<Object>) KEYS[key]).update(v);
    }

    private static int find(String name) {
        for (int k = 0; k < NAMES.length; k++) {
            if (NAMES[k].equals(name)) {
                return k;
            }
        }
        throw new IllegalArgumentException("no option " + name);
    }

    /** Name=value,Name=value: sets them all and returns the values they had. */
    static Object[] change(String set) {
        String[] parts = set.split(",");
        Object[] before = new Object[parts.length];
        for (int i = 0; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            int k = find(parts[i].substring(0, eq));
            String text = parts[i].substring(eq + 1);
            before[i] = KEYS[k].getValue();
            set(k, before[i] instanceof Boolean ? (Object) Boolean.valueOf(text) : before[i] instanceof Long ? (Object) Long.valueOf(text) : (Object) Integer.valueOf(text));
        }
        return before;
    }

    static void restore(String set, Object[] before) {
        String[] parts = set.split(",");
        for (int i = parts.length - 1; i >= 0; i--) {
            set(find(parts[i].substring(0, parts[i].indexOf('='))), before[i]);
        }
    }

    private static void parse() {
        seed = System.nanoTime();
        String[] sets = FrameGCOptions.FrameAbOptions.getValue().split("/");
        which = new int[sets.length][];
        value = new Object[sets.length][];
        first = new Object[KEYS.length];
        for (int i = 0; i < KEYS.length; i++) {
            first[i] = KEYS[i].getValue();
        }
        for (int s = 0; s < sets.length; s++) {
            String[] parts = sets[s].isEmpty() ? new String[0] : sets[s].split(",");
            which[s] = new int[parts.length];
            value[s] = new Object[parts.length];
            for (int i = 0; i < parts.length; i++) {
                int eq = parts[i].indexOf('=');
                String name = parts[i].substring(0, eq);
                String text = parts[i].substring(eq + 1);
                int k = 0;
                while (k < NAMES.length && !NAMES[k].equals(name)) {
                    k++;
                }
                if (k == NAMES.length) {
                    throw new IllegalArgumentException("FrameAbOptions: no option " + name);
                }
                which[s][i] = k;
                Object old = first[k];
                value[s][i] = old instanceof Boolean ? (Object) Boolean.valueOf(text) : old instanceof Long ? (Object) Long.valueOf(text) : (Object) Integer.valueOf(text);
            }
        }
        order = new int[sets.length + 1];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        next = order.length;
    }
}
