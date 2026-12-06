package pzopt;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.HashMap;
import java.util.function.BiConsumer;
import zombie.core.rendering.ShaderParameter;
import zombie.core.rendering.ShaderPropertyBlock;

/**
 * Allocation-free versions of game helpers the allocation census found hot (mc-alloc, 2026-12-05), each the stock body in
 * the same order and called by an override only while its key ({@link AllocAb}) is on.
 */
public final class AllocFix {
   private AllocFix() {
   }

   private static final VarHandle PARAMETERS;

   static {
      VarHandle h = null;
      try {
         h = MethodHandles.privateLookupIn(ShaderPropertyBlock.class, MethodHandles.lookup()).findVarHandle(ShaderPropertyBlock.class, "parameters", HashMap.class);
      } catch (Throwable t) {
         Log.warn("alloc: no ShaderPropertyBlock.parameters (" + t + "), CopyParameters stays stock");
      }
      PARAMETERS = h;
   }

   /** One reusable visitor per thread (CharDraw's pool threads, the game thread): the target block in a field. */
   private static final class Copier implements BiConsumer<String, ShaderParameter> {
      ShaderPropertyBlock to;
      HashMap<String, ShaderParameter> toMap;

      @Override
      public void accept(String key, ShaderParameter value) {
         ShaderParameter param = this.to.GetParameter(key);
         if (param == null) {
            param = new ShaderParameter(key, false);
            this.toMap.put(param.name, param);
         }
         param.Copy(value, true, false);
      }
   }

   private static final ThreadLocal<Copier> COPIER = ThreadLocal.withInitial(Copier::new);

   /**
    * allocStreams: {@code to.CopyParameters(from)} without the entry-set iterator: HashMap.forEach walks the same table in
    * the same order as the stock entrySet loop, with a per-thread visitor (2.2 MB/s of pzopt-chardraw in the horde).
    */
   @SuppressWarnings("unchecked")
   public static void copyParameters(ShaderPropertyBlock to, ShaderPropertyBlock from) {
      if (PARAMETERS == null) {
         to.CopyParameters(from);
         return;
      }
      Copier c = COPIER.get();
      c.to = to;
      c.toMap = (HashMap<String, ShaderParameter>)PARAMETERS.get(to);
      try {
         ((HashMap<String, ShaderParameter>)PARAMETERS.get(from)).forEach(c);
      } finally {
         c.to = null;
         c.toMap = null;
      }
   }
}
