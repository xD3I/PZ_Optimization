package pzopt;

import java.util.concurrent.ConcurrentHashMap;

/** pzopt.branch=B301: the texture path that belongs to a model's texture name, worked out once a name (the game joins three texts per drawn object).
 *  B129: a lamp sprite's "_on_" sprite, looked up once a sprite (the game joins the name and asks the map at every draw while it has none). */
public final class BrNames {
   private static final ConcurrentHashMap<String, String> PATHS = new ConcurrentHashMap<>();

   private BrNames() {
   }

   public static String texturePath(String name) {
      String p = PATHS.get(name);
      if (p == null) {
         p = name.contains("media/") ? name : "media/textures/" + name + ".png";
         PATHS.put(name, p);
      }
      return p;
   }

   private static final ConcurrentHashMap<zombie.iso.sprite.IsoSprite, Object> ON = new ConcurrentHashMap<>();
   private static final Object NONE = new Object();

   /** The sprite named tileset + "_on_" + index, or null; a miss is remembered too (tile definitions are loaded before the world). */
   public static zombie.iso.sprite.IsoSprite onSprite(zombie.iso.sprite.IsoSprite sprite) {
      Object o = ON.get(sprite);
      if (o == null) {
         zombie.iso.sprite.IsoSprite s = zombie.iso.sprite.IsoSpriteManager.instance.namedMap.get(sprite.tilesetName + "_on_" + sprite.tileSheetIndex);
         o = s == null ? NONE : s;
         ON.put(sprite, o);
      }
      return o == NONE ? null : (zombie.iso.sprite.IsoSprite)o;
   }
}
