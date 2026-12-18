import java.nio.file.*; import java.util.*;
import pzopt.*;
/** pzopt-ragdoll-trace.out of a game run (devRagdollTrace): joint gaps, bend-axis error and limb spin of the real ragdolls over their first steps. args: file */
public class TraceCheck {
   static double[] at(float[] t, float[] b) { double gap = 0, ax = 0; int h = 0;
      for (int j = 0; j < 10; j++) { if (j == 1) continue; int o = j*18, A=(int)t[o+1], B=(int)t[o+2]; float[] u = Frames.rot(Frames.q(b,A),t[o+9],t[o+10],t[o+11]), v = Frames.rot(Frames.q(b,B),t[o+12],t[o+13],t[o+14]); double g=0; for (int i=0;i<3;i++){double d=b[A*7+i]+u[i]-b[B*7+i]-v[i]; g+=d*d;} gap = Math.max(gap, Math.sqrt(g)); }
      return new double[]{gap}; }
   public static void main(String[] a) throws Exception {
      float[] stock = Tune.joints(), fit = RagdollJoints.FITTED; Map<Integer, List<float[]>> m = new TreeMap<>(); Map<Integer,String> add = new HashMap<>();
      for (String l : Files.readAllLines(Path.of(a[0]))) { String[] w = l.split(" ");
         if (w[0].equals("add")) add.put(Integer.parseInt(w[1]), l);
         if (w[0].equals("body")) { float[] b = new float[77]; for (int i = 0; i < 77; i++) b[i] = Float.parseFloat(w[5+i]); m.computeIfAbsent(Integer.parseInt(w[1]), k -> new ArrayList<>()).add(b); } }
      int[] T = {0, 1, 2, 5, 10, 20, 40}; double[] gs = new double[T.length], gf = gs.clone(), sp = gs.clone(), hand = gs.clone(), head = gs.clone(); int n = 0;
      for (var e : m.entrySet()) { var l = e.getValue(); if (l.size() < 45) continue; n++; for (int k = 0; k < T.length; k++) { float[] b = l.get(T[k]); gs[k] += at(stock,b)[0]; gf[k] += at(fit,b)[0]; float s = 0; if (T[k] > 0) for (int p = 0; p < 11; p++) s = Math.max(s, Tune.spin(l.get(T[k]-1), b, p)); sp[k] += s; hand[k] += (b[8*7+1]+b[10*7+1])/2 - b[1*7+1]; head[k] += b[1]; } }
      System.out.println(m.size() + " ragdolls traced, " + n + " with 0.45 s or more"); System.out.println(" ms   widest gap, game's table   widest gap, fitted table   fastest limb rad/s   forearms above chest m   pelvis height m");
      for (int k = 0; k < T.length; k++) System.out.printf("%4d %18.3f %26.3f %22.1f %22.2f %18.2f%n", T[k]*10, gs[k]/n, gf[k]/n, sp[k]/n, hand[k]/n, head[k]/n);
   }
}
