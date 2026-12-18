/** Joint frames and pivots that fit the skeleton: from the bodies the library builds for the T-pose and the T-pose's own joint positions. */
public class Fit {
   static float[] person() { return RigWorld.axis(0, 1, 0, (float)(-Math.PI / 2)); } // x right, y up, -z forward for a character facing +x (yaw 0)
   static float[] mat(float[] x, float[] y, float[] z) { // columns -> quaternion
      double t = x[0]+y[1]+z[2]; double[] q = new double[4];
      if (t > 0) { double s = Math.sqrt(t+1)*2; q[3]=s/4; q[0]=(y[2]-z[1])/s; q[1]=(z[0]-x[2])/s; q[2]=(x[1]-y[0])/s; }
      else if (x[0]>y[1]&&x[0]>z[2]) { double s=Math.sqrt(1+x[0]-y[1]-z[2])*2; q[3]=(y[2]-z[1])/s; q[0]=s/4; q[1]=(y[0]+x[1])/s; q[2]=(z[0]+x[2])/s; }
      else if (y[1]>z[2]) { double s=Math.sqrt(1+y[1]-x[0]-z[2])*2; q[3]=(z[0]-x[2])/s; q[0]=(y[0]+x[1])/s; q[1]=s/4; q[2]=(z[1]+y[2])/s; }
      else { double s=Math.sqrt(1+z[2]-x[0]-y[1])*2; q[3]=(x[1]-y[0])/s; q[0]=(z[0]+x[2])/s; q[1]=(z[1]+y[2])/s; q[2]=s/4; }
      return new float[]{(float)q[0],(float)q[1],(float)q[2],(float)q[3]};
   }
   static float[] cross(float[] a, float[] b) { return new float[]{a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]}; }
   static float[] unit(float[] a) { float n=(float)Math.sqrt(a[0]*a[0]+a[1]*a[1]+a[2]*a[2]); return new float[]{a[0]/n,a[1]/n,a[2]/n}; }
   static final int[][] SEG = {{0,0,0},{1,0,0},{2,0,0},{3,20,21},{4,21,22},{5,24,25},{6,25,26},{7,8,9},{8,9,10},{9,14,15},{10,15,16}}; // part, bone from, bone to
   static final int[] PIVOT = {3, 5, 20, 21, 24, 25, 8, 9, 14, 15}; // joint j's bone: spine, neck, thighs, calves, arms, forearms
   static final int[][] J = {{0,1},{1,2},{0,3},{3,4},{0,5},{5,6},{1,7},{7,8},{1,9},{9,10}};
   /** World joint positions: the pose is parent-relative. variant bit 0: conjugate the rotations, bit 1: positions not negated. */
   static float[][] chain(float[] pose, int variant) {
      float[][] q = new float[RigWorld.N][], p = new float[RigWorld.N][];
      for (int i = 0; i < RigWorld.N; i++) {
         float[] l = {pose[i*7+3], pose[i*7+4], pose[i*7+5], pose[i*7+6]}; if ((variant & 1) != 0) l = Frames.conj(l);
         float s = (variant & 2) != 0 ? -1 : 1; float[] t = {pose[i*7]*s, pose[i*7+1]*s, pose[i*7+2]*s};
         int u = RigWorld.PARENT[i]; float[] pq = u < 0 ? RigWorld.localRot() : q[u], pp = u < 0 ? new float[]{0, .01F, 0} : p[u];
         q[i] = RigWorld.qmul(pq, l); float[] r = Frames.rot(pq, t[0], t[1], t[2]); p[i] = new float[]{pp[0]+r[0], pp[1]+r[1], pp[2]+r[2]};
      }
      return p;
   }
   static float[] world(float[] p) { return new float[]{324.5F - p[2], p[0], 324.5F - (p[1] - .01F)}; } // the library's placing of the chain, checked against its bodies
   static float[] m(float[]... q) { float[] r = q[0]; for (int i = 1; i < q.length; i++) r = RigWorld.qmul(r, q[i]); return r; }
   static float[] rx(double a) { return RigWorld.axis(1,0,0,(float)a); } static float[] ry(double a) { return RigWorld.axis(0,1,0,(float)a); } static float[] rz(double a) { return RigWorld.axis(0,0,1,(float)a); }
   /** q = Rz Ry Rx */
   static double[] euler(float[] q) { double x=q[0],y=q[1],z=q[2],w=q[3]; return new double[]{Math.atan2(2*(w*x+y*z),1-2*(x*x+y*y)), Math.asin(Math.max(-1,Math.min(1,2*(w*y-z*x)))), Math.atan2(2*(w*z+x*y),1-2*(y*y+z*z))}; }
   public static void main(String[] a) throws Exception {
      RigWorld.open(); float[] b = new float[77]; RigWorld.add(1, 324.5F, 324.5F, 0, RigWorld.tpose, .1F); RigWorld.read(1, b);
      float[][] w = chain(RigWorld.pose(RigWorld.tpose, .1F), 0);
      for (int i = 0; i < w.length; i++) w[i] = world(w[i]);
      float[][] d = new float[11][];
      for (int p = 0; p < 11; p++) {
         float[] y = p < 3 ? new float[]{0,1,0} : unit(p < 7 ? new float[]{w[SEG[p][1]][0]-w[SEG[p][2]][0], w[SEG[p][1]][1]-w[SEG[p][2]][1], w[SEG[p][1]][2]-w[SEG[p][2]][2]} : new float[]{w[SEG[p][2]][0]-w[SEG[p][1]][0], w[SEG[p][2]][1]-w[SEG[p][1]][1], w[SEG[p][2]][2]-w[SEG[p][1]][2]});
         float[] x = unit(cross(y, new float[]{-1,0,0})), z = cross(x, y); d[p] = RigWorld.qmul(Frames.conj(Frames.q(b, p)), mat(x, y, z));
         System.err.printf("%-8s centre %.3f %.3f %.3f  segment %s -> %s%n", RigWorld.PART[p], b[p*7]-324.5, b[p*7+1], b[p*7+2]-324.5, f(w[SEG[p][1]]), f(w[SEG[p][2]]));
      }
      double H = Math.PI / 2; float[][] fa = new float[10][], fb = new float[10][]; double[][] lim = new double[10][];
      for (int j : new int[]{0, 3, 5, 7, 9}) { fa[j] = fb[j] = ry(H); lim[j] = j == 0 ? new double[]{-.5,.9,0} : j < 7 ? new double[]{-.05,2.3,0} : new double[]{-.05,2.4,0}; }
      fa[1] = m(rx(-.15), rz(H)); fb[1] = rz(H); lim[1] = new double[]{.6,.6,.9};
      for (int j : new int[]{2, 4}) { fa[j] = m(rx(.45), rz(-H)); fb[j] = rz(-H); lim[j] = new double[]{.45,.9,.45}; }
      fa[6] = m(ry(-.5), rz(.8), rz(Math.PI)); fa[8] = m(ry(.5), rz(-.8)); fb[6] = fb[8] = rz(H); lim[6] = lim[8] = new double[]{1.15,1.15,1.2};
      StringBuilder out = new StringBuilder(), sem = new StringBuilder();
      for (int j = 0; j < 10; j++) {
         int A = J[j][0], B = J[j][1]; float[] P = w[j == 0 ? 4 : PIVOT[j]];
         double[] ea = euler(m(d[A], fa[j])), eb = euler(m(d[B], fb[j])), sa = euler(fa[j]), sb = euler(fb[j]);
         float[] oa = Frames.rot(Frames.conj(Frames.q(b,A)), P[0]-b[A*7], P[1]-b[A*7+1], P[2]-b[A*7+2]), ob = Frames.rot(Frames.conj(Frames.q(b,B)), P[0]-b[B*7], P[1]-b[B*7+1], P[2]-b[B*7+2]);
         String h = "      " + (lim[j][2] == 0 ? 4 : 5) + "F, " + A + "F, " + B + "F,  ", t = String.format(java.util.Locale.ROOT, " %.4fF, %.4fF, %.4fF, // %s - %s%n", lim[j][0], lim[j][1], lim[j][2], RigWorld.PART[A], RigWorld.PART[B]);
         out.append(h).append(v(ea)).append(v(eb)).append(v(oa)).append(v(ob)).append(t); sem.append(h).append(v(sa)).append(v(sb)).append(v(oa)).append(v(ob)).append(t);
      }
      System.out.println("FITTED\n" + out + "MEANT\n" + sem);
   }
   static String f(float[] p) { return String.format("%.3f %.3f %.3f", p[0]-324.5, p[1], p[2]-324.5); }
   static String v(double[] e) { return String.format(java.util.Locale.ROOT, " %.4fF, %.4fF, %.4fF, ", e[0], e[1], e[2]); }
   static String v(float[] e) { return v(new double[]{e[0], e[1], e[2]}); }
}
