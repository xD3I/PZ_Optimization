package se.krka.kahlua.converter;

import java.util.HashMap;
import java.util.Map;

public class KahluaConverterManager {
   private static final Map<Class<?>, Class<?>> PRIMITIVE_CLASS = new HashMap<>();
   private static final Map<Class, LuaToJavaConverter> LUA_NULL_MAP = new HashMap<>();
   private final Map<Class, Map<Class, LuaToJavaConverter>> luaToJava = new HashMap<>();
   private final Map<Class, Map<Class, LuaToJavaConverter>> luatoJavaCache = new HashMap<>();
   private static final JavaToLuaConverter NULL_CONVERTER = new JavaToLuaConverter<Object>() {
      public Object fromJavaToLua(Object javaObject) {
         return null;
      }

      public Class<Object> getJavaType() {
         return Object.class;
      }
   };
   private final Map<Class, JavaToLuaConverter> javaToLua = new HashMap<>();
   private final Map<Class, JavaToLuaConverter> javaToLuaCache = new HashMap<>();
   /** pzopt: luaJavaConvertCache, bumped where addJavaConverter clears javaToLuaCache (a generated Java call's cached converter is stale). */
   public int pzoptEpoch;

   public void addLuaConverter(LuaToJavaConverter converter) {
      Map<Class, LuaToJavaConverter> map = this.getOrCreate(this.luaToJava, converter.getLuaType());
      Class javaType = converter.getJavaType();
      LuaToJavaConverter current = map.get(javaType);
      if (current != null) {
         if (current instanceof MultiLuaToJavaConverter luaToJavaConverter) {
            luaToJavaConverter.add(converter);
         } else {
            MultiLuaToJavaConverter multiLuaToJavaConverter = new MultiLuaToJavaConverter(converter.getLuaType(), javaType);
            multiLuaToJavaConverter.add(current);
            multiLuaToJavaConverter.add(converter);
            map.put(javaType, multiLuaToJavaConverter);
         }
      } else {
         map.put(javaType, converter);
      }

      this.luatoJavaCache.clear();
      if (pzopt.LoopAb.A6) this.pzoptLuaEpoch++; // pzopt: loops=A6
   }

   public void addJavaConverter(JavaToLuaConverter converter) {
      Class javaType = converter.getJavaType();
      JavaToLuaConverter current = this.javaToLua.get(javaType);
      if (current != null) {
         if (current instanceof MultiJavaToLuaConverter multiJavaToLuaConverter) {
            multiJavaToLuaConverter.add(converter);
         } else {
            MultiJavaToLuaConverter multiConverter = new MultiJavaToLuaConverter(javaType);
            multiConverter.add(current);
            multiConverter.add(converter);
            this.javaToLua.put(javaType, multiConverter);
         }
      } else {
         this.javaToLua.put(javaType, converter);
      }

      this.javaToLuaCache.clear();
      this.pzoptEpoch++; // pzopt: luaJavaConvertCache
   }

   /** pzopt: luaJavaConvertCache, the converter fromJavaToLua uses for an object of this class (getJavaCache). */
   public JavaToLuaConverter pzoptJavaConverter(Class<?> clazz) { // pzopt: luaJavaConvertCache
      return this.getJavaCache(clazz); // pzopt: luaJavaConvertCache
   } // pzopt: luaJavaConvertCache

   /**
    * pzopt: luaJavaConvertCache, true when the converter answers null for every object of this class, so fromJavaToLua
    * hands such an object to Lua as it is: the null converter, or the game's KahluaArrayConverter Object converter (null
    * for anything that is not an array).
    */
   public boolean pzoptPassThrough(Class<?> clazz, JavaToLuaConverter conv) { // pzopt: luaJavaConvertCache
      return conv == NULL_CONVERTER || !clazz.isArray() && conv.getClass().getName().equals("zombie.Lua.KahluaArrayConverter$1"); // pzopt: luaJavaConvertCache
   } // pzopt: luaJavaConvertCache

   private Map<Class, LuaToJavaConverter> getOrCreate(Map<Class, Map<Class, LuaToJavaConverter>> luaToJava2, Class luaType) {
      Map<Class, LuaToJavaConverter> map = luaToJava2.get(luaType);
      if (map == null) {
         map = new HashMap<>();
         luaToJava2.put(luaType, map);
      }

      return map;
   }

   /** pzopt: loops=A6, from one Lua class to one Java class: the object as it is, or the converters in the order the walk over classes and interfaces asks them. */
   private record PzoptRoute(int epoch, Class<?> luaClass, Class<?> javaClass, boolean same, LuaToJavaConverter[] converters) { // pzopt: loops=A6
   } // pzopt: loops=A6

   private final PzoptRoute[] pzoptRoutes = pzopt.LoopAb.A6 ? new PzoptRoute[256] : null; // pzopt: loops=A6
   private volatile int pzoptLuaEpoch; // pzopt: loops=A6

   private Object pzoptFromLua(Object luaObject, Class<?> javaClass) { // pzopt: loops=A6
      Class<?> luaClass = luaObject.getClass(); // pzopt: loops=A6
      int at = (System.identityHashCode(luaClass) * 31 + System.identityHashCode(javaClass)) * 0x9E3779B1 >>> 24; // pzopt: loops=A6
      int epoch = this.pzoptLuaEpoch; // pzopt: loops=A6
      PzoptRoute route = this.pzoptRoutes[at]; // pzopt: loops=A6
      if (route == null || route.luaClass != luaClass || route.javaClass != javaClass || route.epoch != epoch) { // pzopt: loops=A6
         Class<?> boxed = javaClass.isPrimitive() ? (Class<?>)PRIMITIVE_CLASS.get(javaClass) : javaClass; // pzopt: loops=A6
         java.util.ArrayList<LuaToJavaConverter> converters = new java.util.ArrayList<>(); // pzopt: loops=A6
         boolean same = boxed.isInstance(luaObject); // pzopt: loops=A6
         if (!same) { // pzopt: loops=A6
            Map<Class, LuaToJavaConverter> map = this.getLuaCache(luaClass); // pzopt: loops=A6
            for (Class<?> scanClass = boxed; scanClass != null; scanClass = scanClass.getSuperclass()) { // pzopt: loops=A6
               LuaToJavaConverter converter = map.get(scanClass); // pzopt: loops=A6
               if (converter != null) converters.add(converter); // pzopt: loops=A6
            } // pzopt: loops=A6
            this.pzoptInterfaces(map, boxed, converters); // pzopt: loops=A6
         } // pzopt: loops=A6
         this.pzoptRoutes[at] = route = new PzoptRoute(epoch, luaClass, javaClass, same, converters.toArray(new LuaToJavaConverter[0])); // pzopt: loops=A6
      } // pzopt: loops=A6
      if (route.same) return luaObject; // pzopt: loops=A6
      return this.pzoptConvert(route, luaObject); // pzopt: loops=A6
   } // pzopt: loops=A6

   private Object pzoptConvert(PzoptRoute route, Object luaObject) { // pzopt: loops=A6
      Class boxed = route.javaClass.isPrimitive() ? (Class)PRIMITIVE_CLASS.get(route.javaClass) : route.javaClass; // pzopt: loops=A6
      for (LuaToJavaConverter converter : route.converters) { // pzopt: loops=A6
         Object o = converter.fromLuaToJava(luaObject, boxed); // pzopt: loops=A6
         if (o != null) return o; // pzopt: loops=A6
      } // pzopt: loops=A6
      return null; // pzopt: loops=A6
   } // pzopt: loops=A6

   private void pzoptInterfaces(Map<Class, LuaToJavaConverter> map, Class<?> javaClass, java.util.ArrayList<LuaToJavaConverter> converters) { // pzopt: loops=A6
      if (javaClass == null) return; // pzopt: loops=A6
      LuaToJavaConverter converter = map.get(javaClass); // pzopt: loops=A6
      if (converter != null && !converters.contains(converter)) converters.add(converter); // pzopt: loops=A6
      for (Class<?> aClass : javaClass.getInterfaces()) this.pzoptInterfaces(map, aClass, converters); // pzopt: loops=A6
      this.pzoptInterfaces(map, javaClass.getSuperclass(), converters); // pzopt: loops=A6
   } // pzopt: loops=A6

   public <T> T fromLuaToJava(Object luaObject, Class<T> javaClass) {
      if (luaObject == null) {
         return null;
      }
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_A6)) { // pzopt: loops=A6, the game's walk
         Object o = this.pzoptFromLua(luaObject, javaClass); // pzopt: loops=A6, the game's walk
         if (pzopt.LoopCheck.ON) { // pzopt: loops=A6, the game's walk
            Object game = this.pzoptFromLuaStock(luaObject, javaClass); // pzopt: loops=A6, the game's walk
            pzopt.LoopCheck.count(pzopt.LoopAb.I_A6, o == game || o != null && game != null && (o.equals(game) || o.getClass() == game.getClass())); // pzopt: loops=A6, the game's walk
         } // pzopt: loops=A6, the game's walk
         return (T)o; // pzopt: loops=A6, the game's walk
      } // pzopt: loops=A6, the game's walk
      return this.pzoptFromLuaStock(luaObject, javaClass); // pzopt: loops=A6, the game's walk
   } // pzopt: loops=A6, the game's walk

   private <T> T pzoptFromLuaStock(Object luaObject, Class<T> javaClass) { // pzopt: loops=A6, the game's walk

      if (javaClass.isPrimitive()) {
         javaClass = (Class<T>)PRIMITIVE_CLASS.get(javaClass);
      }

      if (javaClass.isInstance(luaObject)) {
         return (T)luaObject;
      }

      Class<?> luaClass = luaObject.getClass();
      Map<Class, LuaToJavaConverter> map = this.getLuaCache(luaClass);

      for (Class<?> scanClass = javaClass; scanClass != null; scanClass = scanClass.getSuperclass()) {
         LuaToJavaConverter converter = map.get(scanClass);
         if (converter != null) {
            Object o = converter.fromLuaToJava(luaObject, javaClass);
            if (o != null) {
               return (T)o;
            }
         }
      }

      return this.tryInterfaces(map, javaClass, luaObject);
   }

   private <T> T tryInterfaces(Map<Class, LuaToJavaConverter> map, Class<T> javaClass, Object luaObject) {
      if (javaClass == null) {
         return null;
      }

      LuaToJavaConverter converter = map.get(javaClass);
      if (converter != null) {
         Object o = converter.fromLuaToJava(luaObject, javaClass);
         if (o != null) {
            return (T)o;
         }
      }

      for (Class<?> aClass : javaClass.getInterfaces()) {
         Object o = this.tryInterfaces(map, aClass, luaObject);
         if (o != null) {
            return (T)o;
         }
      }

      return this.tryInterfaces(map, (Class<T>)javaClass.getSuperclass(), luaObject);
   }

   private Map<Class, LuaToJavaConverter> createLuaCache(Class<?> luaClass) {
      HashMap<Class, LuaToJavaConverter> map = new HashMap<>();
      this.luatoJavaCache.put(luaClass, map);
      map.putAll(this.getLuaCache(luaClass.getSuperclass()));

      for (Class clazz : luaClass.getInterfaces()) {
         map.putAll(this.getLuaCache(clazz));
      }

      Map<Class, LuaToJavaConverter> directMap = this.luaToJava.get(luaClass);
      if (directMap != null) {
         map.putAll(directMap);
      }

      return map;
   }

   private Map<Class, LuaToJavaConverter> getLuaCache(Class<?> clazz) {
      if (clazz == null) {
         return LUA_NULL_MAP;
      }

      Map<Class, LuaToJavaConverter> map = this.luatoJavaCache.get(clazz);
      if (map == null) {
         map = this.createLuaCache(clazz);
      }

      return map;
   }

   public Object fromJavaToLua(Object javaObject) {
      if (javaObject == null) {
         return null;
      }

      Class clazz = javaObject.getClass();
      JavaToLuaConverter converter = this.getJavaCache(clazz);

      try {
         Object o = converter.fromJavaToLua(javaObject);
         return o == null ? javaObject : o;
      } catch (StackOverflowError e) {
         throw new RuntimeException("Could not convert " + javaObject + ": it contained recursive elements.");
      }
   }

   private JavaToLuaConverter getJavaCache(Class clazz) {
      if (clazz == null) {
         return NULL_CONVERTER;
      }

      JavaToLuaConverter converter = this.javaToLuaCache.get(clazz);
      if (converter == null) {
         converter = this.createJavaCache(clazz);
         this.javaToLuaCache.put(clazz, converter);
      }

      return converter;
   }

   private JavaToLuaConverter createJavaCache(Class javaClass) {
      JavaToLuaConverter converter = this.javaToLua.get(javaClass);
      if (converter != null) {
         return converter;
      }

      for (Class clazz : javaClass.getInterfaces()) {
         converter = this.getJavaCache(clazz);
         if (converter != NULL_CONVERTER) {
            return converter;
         }
      }

      return this.getJavaCache(javaClass.getSuperclass());
   }

   static {
      PRIMITIVE_CLASS.put(boolean.class, Boolean.class);
      PRIMITIVE_CLASS.put(byte.class, Byte.class);
      PRIMITIVE_CLASS.put(char.class, Character.class);
      PRIMITIVE_CLASS.put(short.class, short.class);
      PRIMITIVE_CLASS.put(int.class, Integer.class);
      PRIMITIVE_CLASS.put(long.class, Long.class);
      PRIMITIVE_CLASS.put(float.class, Float.class);
      PRIMITIVE_CLASS.put(double.class, Double.class);
   }
}
