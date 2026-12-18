import zombie.core.physics.Bullet;
/** Joint pivot gaps and hinge axis agreement over a fall, with the bodies as the game starts them and turned 90 degrees. */
public class Axes {
   static float[] r(float[] b, int p, float x, float y, float z) { return Frames.rot(Frames.q(b, p), x, y, z); }
   static double gap(float[] b, int p, float[] oa, int c, float[] ob) { float[] u = r(b, p, oa[0], oa[1], oa[2]), v = r(b, c, ob[0], ob[1], ob[2]); double s = 0; for (int i = 0; i < 3; i++) { double d = b[p*7+i]+u[i]-b[c*7+i]-v[i]; s += d*d; } return Math.sqrt(s); }
   public static void main(String[] a) throws Exception {
      RigWorld.open();
      float[] b = new float[77];
      var clips = RigWorld.clips("Zombie_Walk", "Zombie_Idle"); clips.put("TPose", RigWorld.tpose);
      int id = 1;
      for (var c : clips.entrySet()) {
         RigWorld.add(id, 324.5F, 324.5F, 0F, c.getValue(), 0.1F);
         System.out.println(c.getKey());
         for (int s = 0; s <= 150; s++) {
            if (s < 4 || s == 6 || s == 10 || s == 20 || s == 40 || s == 80 || s == 150) {
               RigWorld.read(id, b);
               double[] g = {gap(b,0,new float[]{0,.1F,0},1,new float[]{0,-.1F,0}), gap(b,0,new float[]{-.1F,-.1F,0},3,new float[]{0,.175F,0}), gap(b,3,new float[]{0,-.225F,0},4,new float[]{0,.185F,0}), gap(b,1,new float[]{-.1F,.1F,0},7,new float[]{0,-.075F,0}), gap(b,7,new float[]{0,.1F,0},8,new float[]{0,-.1F,0})};
               float[] hx = {b[35]-b[21], b[36]-b[22], b[37]-b[23]}; float n = (float)Math.sqrt(hx[0]*hx[0]+hx[1]*hx[1]+hx[2]*hx[2]);
               float[] px = r(b,0,1,0,0), tx = r(b,3,1,0,0), cx = r(b,4,1,0,0);
               System.out.printf("  step %3d gaps waist %.2f hip %.2f knee %.2f shoulder %.2f elbow %.2f | pelvisX.hips %.2f thighX.hips %.2f thighX.calfX %.2f | pelvis y %.2f%n", s, g[0], g[1], g[2], g[3], g[4],
                  (px[0]*hx[0]+px[1]*hx[1]+px[2]*hx[2])/n, (tx[0]*hx[0]+tx[1]*hx[1]+tx[2]*hx[2])/n, tx[0]*cx[0]+tx[1]*cx[1]+tx[2]*cx[2], b[1]);
            }
            Bullet.stepSimulation(0.01F, 0, 0F);
         }
         Bullet.removeRagdoll(id++);
      }
   }
}
