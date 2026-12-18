import java.nio.file.*; import java.util.*; import pzopt.*;
/** Mean gap of every joint at the first traced step, and how far the first body positions sit from the pose the game handed over. args: trace file */
public class TraceJoints {
   public static void main(String[] a) throws Exception {
      float[] g = Tune.joints(), f = RagdollJoints.FITTED; Map<Integer,float[]> first = new TreeMap<>();
      for (String l : Files.readAllLines(Path.of(a[0]))) { if (!l.startsWith("body ")) continue; String[] w = l.split(" "); int id = Integer.parseInt(w[1]); if (first.containsKey(id)) continue; float[] b = new float[77]; for (int i=0;i<77;i++) b[i]=Float.parseFloat(w[5+i]); first.put(id,b); }
      for (int j = 0; j < 10; j++) { double[] s = new double[2], m = new double[2]; double[] comp = new double[3];
         for (float[] b : first.values()) for (int k = 0; k < 2; k++) { float[] t = k==0?g:f; int o=j*18,A=(int)t[o+1],B=(int)t[o+2]; float[] u=Frames.rot(Frames.q(b,A),t[o+9],t[o+10],t[o+11]),v=Frames.rot(Frames.q(b,B),t[o+12],t[o+13],t[o+14]); double q=0; float[] d=new float[3]; for(int i=0;i<3;i++){d[i]=b[A*7+i]+u[i]-b[B*7+i]-v[i];q+=d[i]*d[i];} q=Math.sqrt(q); s[k]+=q; m[k]=Math.max(m[k],q); if(k==1){float[] qa=Frames.q(b,A); float[] c=Frames.rot(new float[]{-qa[0],-qa[1],-qa[2],qa[3]},d[0],d[1],d[2]); for(int i=0;i<3;i++)comp[i]+=c[i];} }
         int n = first.size(); System.out.printf("joint %d parts %d-%d: game mean %.3f max %.3f | fitted mean %.3f max %.3f | fitted gap in A's axes %.3f %.3f %.3f%n", j,(int)f[j*18+1],(int)f[j*18+2],s[0]/n,m[0]/n*n,s[1]/n,m[1],comp[0]/n,comp[1]/n,comp[2]/n); }
      float[] b = first.values().iterator().next(); for (int p=0;p<11;p++) System.out.printf("part %d pos %.3f %.3f %.3f q %.3f %.3f %.3f %.3f%n",p,b[p*7]-b[0],b[p*7+1],b[p*7+2]-b[2],b[p*7+3],b[p*7+4],b[p*7+5],b[p*7+6]);
   }
}
