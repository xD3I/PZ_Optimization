package pzopt;

import java.io.DataOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

/** realHairPhysics rig, no game: HairPhysicsFilm out.bin style : ten seconds of made-up movement, 120 steps a second, 24 pictures a second; harness/realhair/film.py draws them. */
public class HairPhysicsFilm {
   static final float RUN = 2.6F; // 3.9 squares a second

   public static void main(String[] a) throws Exception {
      HairPhysicsTest.Style s = HairPhysicsTest.load().get(a[1]);
      HairPhysics.State q = HairPhysicsTest.state(s.rig());
      FloatBuffer p = HairPhysicsTest.pose(0F, 0F, 0F, 0F);
      int n = s.mesh()[0].vertices().numVertices, frames = 0;
      float[] v = new float[n * 3];
      ByteBuffer out = ByteBuffer.allocate(200_000_000).order(ByteOrder.LITTLE_ENDIAN);
      for (int f = 0; f < 1200; f++) {
         float t = f / 120F, yaw = 0F, pitch = 0F, roll = 0F, up = 0F, angle = 0F, v0 = 0F, wx = 0F;
         String what = "stands";
         if (t >= 0.5F && t < 3F) {
            what = "runs";
            v0 = Math.min(RUN, (t - 0.5F) * 9F);
            up = 0.014F * (float)Math.sin((t - 0.5F) * 18F);
            pitch = -0.12F;
            yaw = 0.05F * (float)Math.sin((t - 0.5F) * 9F);
         } else if (t >= 3F && t < 4.2F) {
            what = "stops";
         } else if (t >= 4.2F && t < 5.6F) {
            what = "turns round";
            angle = Math.min(1F, (t - 4.2F) / 0.35F) * (float)Math.PI;
         } else if (t >= 5.6F && t < 7.2F) {
            what = "shakes its head";
            angle = (float)Math.PI;
            yaw = 0.75F * (float)Math.sin((t - 5.6F) * 10F) * Math.min(1F, (7.2F - t) * 4F);
         } else if (t >= 7.2F && t < 8.6F) {
            what = "looks down";
            angle = (float)Math.PI;
            pitch = -0.9F * Math.min(1F, (t - 7.2F) * 3F) * Math.min(1F, (8.6F - t) * 4F);
         } else if (t >= 8.6F) {
            what = "wind 45 km/h";
            angle = (float)Math.PI;
            wx = 45F / 3.6F * 0.4F;
         }
         Air.blow(wx, 1F);
         Air.time = t;
         Air.gust[0] = t * 0.4F;
         q.wind[3] = 1F;
         HairPhysicsTest.pose(p, yaw, pitch, roll, up);
         p.limit(960);
         HairPhysics.step(q, p, f == 0 ? -1F : 1F / 120F, angle, 0F, 0F, -v0 / 120F); // (runs along z-, where it looks at angle 0)
         if (f % 5 == 0) {
            HairPhysicsTest.skin(s.mesh()[0], p, v);
            out.putFloat(angle);
            byte[] w = java.util.Arrays.copyOf(what.getBytes(), 16);
            out.put(w);
            for (int i = 0; i < 12; i++) { // the head's matrix, for the body
               out.putFloat(p.get(6 * 16 + i));
            }
            out.putFloat(up);
            for (float x : v) {
               out.putFloat(x);
            }
            frames++;
         }
      }
      try (DataOutputStream d = new DataOutputStream(Files.newOutputStream(Path.of(a[0])))) {
         d.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(n).putInt(frames).array());
         d.write(out.array(), 0, out.position());
      }
      System.out.println(frames + " pictures, " + n + " vertices");
   }
}
