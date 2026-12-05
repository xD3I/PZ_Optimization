package pzopt;

import zombie.core.textures.TextureDraw;

/** devExtractCheck (gtw-extract): the rig's comparison of two copied draw-list entries and its difference kinds. */
public class ExtractCheckTest {
   private static TextureDraw draw() {
      TextureDraw t = new TextureDraw();
      t.type = TextureDraw.Type.glDraw;
      t.x0 = 10.0F;
      t.y0 = 20.0F;
      t.u1 = 1.0F;
      t.col0 = t.col1 = t.col2 = t.col3 = 0xFF336699;
      t.z = 0.5F;
      return t;
   }

   private static String diff(TextureDraw a, TextureDraw b) {
      return ExtractCheck.diff(new TileRecord.Entry(a, null), new TileRecord.Entry(b, null));
   }

   public static void main(String[] args) {
      Check.check(diff(draw(), draw()) == null, "identical draws compare equal");

      TextureDraw b = draw();
      b.col2 = 0x80336699;
      Check.check("draw alpha".equals(diff(draw(), b)), "an alpha-only change is a draw alpha difference: " + diff(draw(), b));

      b = draw();
      b.col1 = 0xFF336698;
      Check.check("draw colours".equals(diff(draw(), b)), "a colour change is a draw colours difference");

      b = draw();
      b.x0 = 11.0F;
      Check.check("draw position".equals(diff(draw(), b)), "a moved quad is a draw position difference");

      b = draw();
      b.z = 0.25F;
      Check.check("draw depth".equals(diff(draw(), b)), "a depth change is a draw depth difference");

      b = draw();
      b.type = TextureDraw.Type.glDepthFunc;
      Check.check(diff(draw(), b) != null && diff(draw(), b).startsWith("type"), "a different entry type differs");

      // a state entry compares only its own arguments: the stale draw fields of a reused entry object do not count
      TextureDraw s1 = draw();
      s1.type = TextureDraw.Type.glDepthFunc;
      s1.a = 515;
      TextureDraw s2 = draw();
      s2.type = TextureDraw.Type.glDepthFunc;
      s2.a = 515;
      s2.x0 = 99.0F;
      s2.col0 = 0;
      Check.check(diff(s1, s2) == null, "stale fields of a state entry are ignored");
      s2.a = 519;
      Check.check("state glDepthFunc".equals(diff(s1, s2)), "a state entry with another argument differs");
      System.out.println("ExtractCheckTest: ok");
   }
}
