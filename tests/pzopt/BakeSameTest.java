package pzopt;

import zombie.core.opengl.ShaderUniformSetter;
import zombie.core.textures.TextureDraw;

/** bakeSkipSame: which draw lists count as the same picture (no game, no GL). */
public final class BakeSameTest {
   private static TextureDraw quad(float x, int col, float z) {
      TextureDraw t = new TextureDraw();
      t.reset();
      t.type = TextureDraw.Type.glDraw;
      t.x0 = t.x3 = x;
      t.x1 = t.x2 = x + 64.0F;
      t.y0 = t.y1 = 10.0F;
      t.y2 = t.y3 = 42.0F;
      t.col0 = t.col1 = t.col2 = t.col3 = col;
      t.z = z;
      return t;
   }

   private static TextureDraw start(int program, ShaderUniformSetter u) {
      TextureDraw t = new TextureDraw();
      t.reset();
      t.type = TextureDraw.Type.StartShader;
      t.a = program;
      t.drawer = u;
      return t;
   }

   private static TextureDraw drawer(TextureDraw.GenericDrawer d) {
      TextureDraw t = new TextureDraw();
      t.reset();
      t.type = TextureDraw.Type.DrawModel;
      t.drawer = d;
      return t;
   }

   private static final class Other extends TextureDraw.GenericDrawer {
      @Override
      public void render() {
      }
   }

   private static final class Quiet extends TextureDraw.GenericDrawer implements BakeSame.Ignored {
      @Override
      public void render() {
      }
   }

   private static int cmp(TextureDraw[] a, TextureDraw... b) {
      return BakeSame.compare(a, b);
   }

   public static void main(String[] args) {
      TextureDraw[] base = {start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)};
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)) == 1, "equal lists");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.500001F), quad(164.0F, 0xFF8090A0, 0.4F)) == 1, "a depth's rounding");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.50002F), quad(164.0F, 0xFF8090A0, 0.4F)) == 0, "a depth step");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFE, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)) == 0, "a colour step");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(101.0F, 0xFFFFFFFF, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)) == 0, "a pixel to the right");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.51F)), quad(100.0F, 0xFFFFFFFF, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)) == 0, "a shader value");
      Check.check(cmp(base, start(6, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.5F), quad(164.0F, 0xFF8090A0, 0.4F)) == 0, "another program");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(164.0F, 0xFF8090A0, 0.4F), quad(100.0F, 0xFFFFFFFF, 0.5F)) == 0, "another order");
      Check.check(cmp(base, start(5, ShaderUniformSetter.uniform2f(3, 0.25F, 0.5F)), quad(100.0F, 0xFFFFFFFF, 0.5F)) == 0, "a draw less");
      Check.check(cmp(base, drawer(new Other()), quad(100.0F, 0xFFFFFFFF, 0.5F)) == -1, "an unknown drawer is not compared");
      Check.check(cmp(new TextureDraw[]{quad(1.0F, 1, 0F)}, drawer(new Quiet()), quad(1.0F, 1, 0F)) == 1, "a timing marker does not count");
      TextureDraw mirrored = quad(100.0F, 0xFFFFFFFF, 0.5F);
      mirrored.flipped = true;
      Check.check(cmp(new TextureDraw[]{quad(100.0F, 0xFFFFFFFF, 0.5F)}, mirrored) == 0, "a mirrored sprite");
      System.out.println("BakeSameTest OK");
   }
}
