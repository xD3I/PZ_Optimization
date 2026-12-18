import java.nio.file.*; import java.util.*; import zombie.core.physics.Bullet;
/** The poses of a game trace put into the rig: is the rig's skeleton the game's, and does the library build the same bodies? args: trace file */
public class TraceReplay {
   static float[] nums(String l, int skip) { String[] w = l.trim().split(" "); float[] f = new float[w.length - skip]; for (int i = 0; i < f.length; i++) f[i] = Float.parseFloat(w[i + skip]); return f; }
   public static void main(String[] a) throws Exception {
      RigWorld.open(); float[] tp = null; Map<Integer,float[]> pose = new TreeMap<>(), add = new TreeMap<>(), body = new TreeMap<>();
      for (String l : Files.readAllLines(Path.of(a[0]))) { if (l.startsWith("tpose")) tp = nums(l,1); else if (l.startsWith("hierarchy")) { float[] h = nums(l,1); StringBuilder s = new StringBuilder("parents that differ (bone: rig / game):"); for (int i=0;i<RigWorld.N;i++) if ((int)h[i]!=RigWorld.PARENT[i]) s.append("  ").append(RigWorld.BONES[i]).append(": ").append(RigWorld.PARENT[i]).append(" / ").append((int)h[i]); System.out.println(s); }
         else if (l.startsWith("add ")) { String[] w = l.split(" "); add.put(Integer.parseInt(w[1]), new float[]{Float.parseFloat(w[2]),Float.parseFloat(w[3]),Float.parseFloat(w[4]),Float.parseFloat(w[5])}); }
         else if (l.startsWith("pose ")) pose.put(Integer.parseInt(l.split(" ")[1]), nums(l,2)); else if (l.startsWith("body ")) { int id = Integer.parseInt(l.split(" ")[1]); if (!body.containsKey(id)) body.put(id, nums(l,5)); } }
      float[] rp = RigWorld.pose(RigWorld.tpose, .1F); double worst = 0; for (int i = 0; i < RigWorld.N; i++) { double d = 0; for (int k = 0; k < 3; k++) d += Math.pow(tp[i*7+k]-rp[i*7+k],2); double dot = 0; for (int k = 3; k < 7; k++) dot += tp[i*7+k]*rp[i*7+k]; double deg = Math.toDegrees(2*Math.acos(Math.min(1,Math.abs(dot)))); if (Math.sqrt(d) > .002 || deg > .5) System.out.printf("tpose %-18s position off %.3f m, rotation off %.1f deg%n", RigWorld.BONES[i], Math.sqrt(d), deg); }
      double[] e = new double[11]; float[] b = new float[77];
      for (int id : pose.keySet()) { float[] p = add.get(id), q = RigWorld.axis(0,1,0,-p[3]), lr = RigWorld.localRot(), x = pose.get(id), g = body.get(id); float X=324.5F,Y=324.5F;
         Bullet.addRagdoll(id,X,.01F,Y,q[0],q[1],q[2],q[3]); Bullet.setRagdollLocalTransformRotation(id,lr[0],lr[1],lr[2],lr[3]); Bullet.updateRagdoll(id,X,.01F,Y,q[0],q[1],q[2],q[3]); Bullet.updateRagdollSkeletonTransforms(id,RigWorld.N,x); Bullet.updateRagdollSkeletonPreviousTransforms(id,RigWorld.N,1F/60,new float[RigWorld.N*7]); Bullet.setRagdollActive(id,true); RigWorld.read(id,b);
         for (int k=0;k<11;k++) { double d=0; for (int i=0;i<3;i++) d+=Math.pow((b[k*7+i]-b[i])-(g[k*7+i]-g[i]),2); e[k]+=Math.sqrt(d)/pose.size(); } if (id==1) for (int k=0;k<11;k++) System.out.printf("  %-8s rig %.3f %.3f %.3f   game %.3f %.3f %.3f%n",RigWorld.PART[k],b[k*7]-b[0],b[k*7+1],b[k*7+2]-b[2],g[k*7]-g[0],g[k*7+1],g[k*7+2]-g[2]); Bullet.removeRagdoll(id); }
      System.out.print("bodies apart (m, relative to the pelvis):"); for (int k=0;k<11;k++) System.out.printf(" %s %.3f",RigWorld.PART[k],e[k]); System.out.println();
   }
}
