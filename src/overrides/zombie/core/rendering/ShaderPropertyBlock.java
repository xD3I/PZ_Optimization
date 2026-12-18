package zombie.core.rendering;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.HashMap;
import java.util.Map.Entry;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vector.Matrix3f;
import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector2f;
import org.lwjgl.util.vector.Vector3f;
import org.lwjgl.util.vector.Vector4f;
import zombie.core.math.PZMath;
import zombie.core.rendering.ShaderParameter.ParameterTypes;
import zombie.core.skinnedmodel.shader.Shader;

public class ShaderPropertyBlock {
   // pzopt: marker so the game log shows the loose class was loaded, not the jar's copy
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.rendering.ShaderPropertyBlock");
   }

   private final HashMap<String, ShaderParameter> parameters = pzopt.Ds.SHADER_PARAMS // pzopt: dsShaderParams
      ? new pzopt.ds.NameMap<>(pzopt.Ds.F_SHADER_PARAMS, pzopt.Ds.S_SHADER_SET, 24) : new HashMap<>(); // pzopt: dsShaderParams
   private Shader shader;
   private ByteBuffer data;
   private final java.util.function.BiConsumer<String, ShaderParameter> pzoptCopyInto = this::pzoptCopyOne; // pzopt: loops=K6, one per block, not one per call
   private static final java.util.function.Consumer<ShaderParameter> PZOPT_UNPLACE = p -> p.offset = -1; // pzopt: loops=K7

   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.core.rendering.ShaderPropertyBlock"); // pzopt
   }

   public void SetShader(Shader shader) {
      if (shader != this.shader) {
         if (pzopt.LoopAb.on(pzopt.LoopAb.I_K7)) { // pzopt: loops=K7, HashMap's own values().forEach: the iterator's order without the entry iterator
            this.parameters.values().forEach(PZOPT_UNPLACE); // pzopt: loops=K7
         } else // pzopt: loops=K7
         for (Entry<String, ShaderParameter> kvp : this.parameters.entrySet()) {
            kvp.getValue().offset = -1;
         }

         if (shader != null && shader.isInstanced()) {
            if (this.shader != null) {
               MemoryUtil.memRealloc(this.data, shader.instancedData.GetBufferData().GetSize());
            } else {
               this.data = MemoryUtil.memAlloc(shader.instancedData.GetBufferData().GetSize());
            }

            ShaderBufferData bufferData = shader.instancedData.GetBufferData();

            for (Entry<String, ShaderParameter> kvp : bufferData.parameters.entrySet()) {
               this.parameters.put(kvp.getKey(), new ShaderParameter(kvp.getValue()));
            }
         } else if (this.data != null) {
            MemoryUtil.memFree(this.data);
            this.data = null;
         }

         this.shader = shader;
      }
   }

   public void StoreProperties() {
      for (Entry<String, ShaderParameter> kvp : this.parameters.entrySet()) {
         kvp.getValue().WriteToBuffer(this.data, 0);
      }
   }

   public void CopyToInstanced(InstancedBuffer target) {
      target.data.put(this.data);
   }

   public ShaderParameter GetParameter(String name) {
      return this.parameters.getOrDefault(name, null);
   }

   public void CopyParameters(ShaderPropertyBlock from) {
      if (this.parameters instanceof pzopt.ds.NameMap<ShaderParameter> pzoptTo && from.parameters instanceof pzopt.ds.NameMap<ShaderParameter> pzoptFrom) { // pzopt: dsShaderParams
         long t = pzopt.Ds.COST ? pzopt.Ds.costBegin(pzopt.Ds.S_SHADER_COPY) : 0L; // pzopt: devDsCost
         if (pzopt.Ds.shaderParamsOn()) { // pzopt: from's entries in its map's order, each looked for first at the place the last copy gave it
            pzopt.ds.NameMap.Order o = pzoptFrom.order(); // pzopt
            for (int i = 0; i < o.names.length; i++) { // pzopt
               ShaderParameter param = pzoptTo.getNear(i, o.names[i]); // pzopt
               if (param == null) { // pzopt
                  param = new ShaderParameter(o.names[i], false); // pzopt
                  pzoptTo.put(param.name, param); // pzopt
               } // pzopt
               param.Copy((ShaderParameter)o.values[i], true, false); // pzopt
            } // pzopt
         } else { // pzopt
            this.pzoptCopyStock(from); // pzopt
         } // pzopt
         if (pzopt.Ds.COST) pzopt.Ds.costEnd(pzopt.Ds.S_SHADER_COPY, t); // pzopt
         return; // pzopt
      } // pzopt
      this.pzoptCopyStock(from); // pzopt
   }

   private void pzoptCopyStock(ShaderPropertyBlock from) { // pzopt: dsShaderParams, CopyParameters' stock body
      if (pzopt.LoopAb.on(pzopt.LoopAb.I_K6)) { // pzopt: loops=K6 (merge: inside dsShaderParams' stock path), HashMap.forEach: the entry iterator's order, the same body (only this map is written, and only when from != this)
         from.parameters.forEach(this.pzoptCopyInto); // pzopt: loops=K6
         return; // pzopt: loops=K6
      } // pzopt: loops=K6
      for (Entry<String, ShaderParameter> kvp : from.parameters.entrySet()) {
         ShaderParameter param = this.GetParameter(kvp.getKey());
         if (param == null) {
            param = new ShaderParameter(kvp.getKey(), false);
            this.parameters.put(param.name, param);
         }

         param.Copy(kvp.getValue(), true, false);
      }
   }

   public void SetInt(String name, int value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetInt(value);
      }
   }

   public void SetFloat(String name, float value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetFloat(value);
      }
   }

   public void SetVector2(String name, Vector2f value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector2(value);
      }
   }

   public void SetVector2(String name, float x, float y) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         param.SetVector2(x, y);
      } else {
         Vector2f vec = new Vector2f(x, y);
         param = new ShaderParameter(name, vec);
         this.parameters.put(name, param);
      }
   }

   public void SetVector3(String name, Vector3f value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector3(value);
      }
   }

   public void SetVector3(String name, float x, float y, float z) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         param.SetVector3(x, y, z);
      } else {
         Vector3f vec = new Vector3f(x, y, z);
         param = new ShaderParameter(name, vec);
         this.parameters.put(name, param);
      }
   }

   public void SetVector4(String name, Vector4f value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector4(value);
      }
   }

   public void SetVector4(String name, float x, float y, float z, float w) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         param.SetVector4(x, y, z, w);
      } else {
         Vector4f vec = new Vector4f(x, y, z, w);
         param = new ShaderParameter(name, vec);
         this.parameters.put(name, param);
      }
   }

   public void SetMatrix3(String name, Matrix3f value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetMatrix3(value);
      }
   }

   public Matrix4f SetMatrix4(String name, Matrix4f value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, new Matrix4f(value));
         this.parameters.put(name, param);
      } else {
         param.SetMatrix4(value);
      }

      return value;
   }

   public Matrix4f SetMatrix4(String name, org.joml.Matrix4f value) {
      ShaderParameter param1 = this.parameters.getOrDefault(name, null);
      if (param1 == null) {
         param1 = new ShaderParameter(name, PZMath.convertMatrix(value, new Matrix4f()));
         this.parameters.put(name, param1);
      } else if (param1.GetType() != ParameterTypes.Matrix4) {
         param1.SetMatrix4(PZMath.convertMatrix(value, new Matrix4f()));
      } else {
         PZMath.convertMatrix(value, param1.GetMatrix4());
      }

      ShaderParameter param = param1;
      return param.GetMatrix4();
   }

   public Matrix4f SetMatrix4(String name, FloatBuffer value) {
      ShaderParameter param1 = this.parameters.getOrDefault(name, null);
      if (param1 == null) {
         Matrix4f matrix = new Matrix4f();
         matrix.load(value);
         param1 = new ShaderParameter(name, matrix);
         this.parameters.put(name, param1);
      } else {
         Matrix4f matrix;
         if (param1.GetType() != ParameterTypes.Matrix4) {
            matrix = new Matrix4f();
         } else {
            matrix = param1.GetMatrix4();
         }

         matrix.load(value);
         param1.SetMatrix4(matrix);
      }

      ShaderParameter param = param1;
      return param.GetMatrix4();
   }

   public void SetFloatArray(String name, float[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetFloatArray(value);
      }
   }

   public void SetVector2Array(String name, Vector2f[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector2Array(value);
      }
   }

   public void SetVector3Array(String name, Vector3f[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector3Array(value);
      }
   }

   public void SetVector4Array(String name, Vector4f[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetVector4Array(value);
      }
   }

   public void SetMatrix3Array(String name, Matrix3f[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetMatrix3Array(value);
      }
   }

   public void SetMatrix4Array(String name, Matrix4f[] value) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         param = new ShaderParameter(name, value);
         this.parameters.put(name, param);
      } else {
         param.SetMatrix4Array(value);
      }
   }

   public void SetMatrix4Array(String name, FloatBuffer value) {
      int count = value.limit() / 16;
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param == null) {
         Matrix4f[] array = this.CreateAndFillArray(Matrix4f[].class, Matrix4f.class, count);

         for (int i = 0; i < count; i++) {
            array[i].load(value);
         }

         param = new ShaderParameter(name, array);
         this.parameters.put(name, param);
      } else {
         Matrix4f[] array;
         if (param.GetType() != ParameterTypes.Matrix4Array) {
            array = this.CreateAndFillArray(Matrix4f[].class, Matrix4f.class, count);
         } else {
            array = param.GetMatrix4Array();
            if (array.length != count) {
               array = this.CreateAndFillArray(Matrix4f[].class, Matrix4f.class, count);
            }
         }

         for (int i = 0; i < count; i++) {
            array[i].load(value);
         }

         param.SetMatrix4Array(array);
      }

      value.flip();
   }

   private <T> void SetArrayElement(String name, int index, T value, Class<T[]> token) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         T[] array = (T[])token.cast(param.GetValue());
         array[index] = value;
      }
   }

   public void SetFloatArrayElement(String name, int index, float value) {
      this.SetArrayElement(name, index, value, Float[].class);
   }

   public void SetVector2ArrayElement(String name, int index, Vector2f value) {
      this.SetArrayElement(name, index, value, Vector2f[].class);
   }

   public void SetVector2ArrayElement(String name, int index, float x, float y) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         Vector2f[] array = Vector2f[].class.cast(param.GetValue());
         array[index].set(x, y);
      }
   }

   public void SetVector3ArrayElement(String name, int index, Vector3f value) {
      this.SetArrayElement(name, index, value, Vector3f[].class);
   }

   public void SetVector3ArrayElement(String name, int index, float x, float y, float z) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         Vector3f[] array = Vector3f[].class.cast(param.GetValue());
         array[index].set(x, y, z);
      }
   }

   public void SetVector4ArrayElement(String name, int index, Vector4f value) {
      this.SetArrayElement(name, index, value, Vector4f[].class);
   }

   public void SetVector4ArrayElement(String name, int index, float x, float y, float z, float w) {
      ShaderParameter param = this.parameters.getOrDefault(name, null);
      if (param != null) {
         Vector4f[] array = Vector4f[].class.cast(param.GetValue());
         array[index].set(x, y, z, w);
      }
   }

   public void SetMatrix3ArrayElement(String name, int index, Matrix3f value) {
      this.SetArrayElement(name, index, value, Matrix3f[].class);
   }

   public void SetMatrix4ArrayElement(String name, int index, Matrix4f value) {
      this.SetArrayElement(name, index, value, Matrix4f[].class);
   }

   private <T> T[] CreateAndFillArray(Class<T[]> arrayToken, Class<T> token, int count) {
      T[] array = (T[])arrayToken.cast(Array.newInstance(token, count));

      try {
         Constructor<?> constructor = token.getDeclaredConstructor();

         for (int i = 0; i < count; i++) {
            array[i] = token.cast(constructor.newInstance());
         }
      } catch (Exception var7) {
      }

      return array;
   }

   /** pzopt: loops=K6, the body of CopyParameters' walk for one entry. */
   private void pzoptCopyOne(String key, ShaderParameter value) {
      ShaderParameter param = this.GetParameter(key); // pzopt: loops=K6
      if (param == null) { // pzopt: loops=K6
         param = new ShaderParameter(key, false); // pzopt: loops=K6
         this.parameters.put(param.name, param); // pzopt: loops=K6
      } // pzopt: loops=K6
      param.Copy(value, true, false); // pzopt: loops=K6
   }
}
