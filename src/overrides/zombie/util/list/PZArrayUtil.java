package zombie.util.list;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Stack;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import zombie.core.math.PZMath;
import zombie.core.random.RandInterface;
import zombie.core.random.RandStandard;
import zombie.util.ICloner;
import zombie.util.Pool;
import zombie.util.StringUtils;
import zombie.util.lambda.DistanceFunc;
import zombie.util.lambda.Predicates.Params1.ICallback;

public class PZArrayUtil {
   static {
      pzopt.Overrides.onClassLoadedQuiet("zombie.util.list.PZArrayUtil"); // pzopt
   }

   public static final int[] emptyIntArray = new int[0];
   public static final float[] emptyFloatArray = new float[0];

   public static <E> E pickRandom(E[] collection, RandInterface rnd) {
      if (collection.length == 0) {
         return null;
      }

      int randomIndex = rnd.Next(collection.length);
      return collection[randomIndex];
   }

   public static <E> E pickRandom(List<E> collection, RandInterface rnd) {
      if (collection.isEmpty()) {
         return null;
      }

      int randomIndex = rnd.Next(collection.size());
      return collection.get(randomIndex);
   }

   public static <E> E pickRandom(Collection<E> collection, RandInterface rnd) {
      if (collection.isEmpty()) {
         return null;
      }

      int randomIndex = rnd.Next(collection.size());
      return getElementAt(collection, randomIndex);
   }

   public static <E> E pickRandom(Iterable<E> collection, RandInterface rnd) {
      int size = getSize(collection);
      if (size == 0) {
         return null;
      }

      int randomIndex = rnd.Next(size);
      return getElementAt(collection, randomIndex);
   }

   public static <E> E pickRandom(E[] collection) {
      return pickRandom(collection, RandStandard.INSTANCE);
   }

   public static <E> E pickRandom(List<E> collection) {
      return pickRandom(collection, RandStandard.INSTANCE);
   }

   public static <E> E pickRandom(Collection<E> collection) {
      return pickRandom(collection, RandStandard.INSTANCE);
   }

   public static <E> E pickRandom(Iterable<E> collection) {
      return pickRandom(collection, RandStandard.INSTANCE);
   }

   public static <From, To> To getClosest(From from, List<To> toList, DistanceFunc<From, To> distanceFunc) {
      To found = null;
      float foundDistance = Float.MAX_VALUE;

      for (To to : toList) {
         float dist = distanceFunc.apply(from, to);
         if (found == null || dist < foundDistance) {
            foundDistance = dist;
            found = to;
         }
      }

      return found;
   }

   public static <E> int getSize(Iterable<E> collection) {
      int count = 0;
      Iterator<E> it = collection.iterator();

      while (it.hasNext()) {
         count++;
         it.next();
      }

      return count;
   }

   public static <E> E getElementAt(Iterable<E> collection, int index) throws ArrayIndexOutOfBoundsException {
      E item = null;
      Iterator<E> it = collection.iterator();

      for (int i = 0; i <= index; i++) {
         if (!it.hasNext()) {
            throw new ArrayIndexOutOfBoundsException(i);
         }

         if (i == index) {
            item = it.next();
         }
      }

      return item;
   }

   public static <E> void copy(List<E> target, List<E> source) {
      copy(target, source, elem -> elem);
   }

   public static <E> void move(List<E> target, List<E> source) {
      move(target, source, elem -> elem);
   }

   public static <E, S> void copy(List<E> target, List<S> source, ICloner<E, S> elementCloner) {
      if (target != source) {
         target.clear();

         for (int i = 0; i < source.size(); i++) {
            S srcE = source.get(i);
            target.add(elementCloner.clone(srcE));
         }
      }
   }

   public static <E, S> void move(List<E> target, List<S> source, ICloner<E, S> elementCloner) {
      if (target != source) {
         copy(target, source, elementCloner);
         source.clear();
      }
   }

   public static <E, S> int indexOf(E[] collection, S containsItem, BiPredicate<E, S> predicate) {
      try {
         int i = 0;

         for (int collectionLength = lengthOf(collection); i < collectionLength; i++) {
            E element = collection[i];
            if (predicate.test(element, containsItem)) {
               return i;
            }
         }

         return -1;
      } finally {
         Pool.tryRelease(predicate);
      }
   }

   public static <E, S> int indexOf(List<E> collection, S containsItem, BiPredicate<E, S> predicate) {
      try {
         int foundIdx = -1;

         for (int i = 0; i < collection.size(); i++) {
            E element = collection.get(i);
            if (predicate.test(element, containsItem)) {
               foundIdx = i;
               break;
            }
         }

         return foundIdx;
      } finally {
         Pool.tryRelease(predicate);
      }
   }

   public static <E> int indexOf(E[] collection, Predicate<E> predicate) {
      try {
         int i = 0;

         for (int collectionLength = lengthOf(collection); i < collectionLength; i++) {
            E element = collection[i];
            if (predicate.test(element)) {
               return i;
            }
         }

         return -1;
      } finally {
         Pool.tryRelease(predicate);
      }
   }

   public static <E> int indexOf(List<E> collection, Predicate<E> predicate) {
      try {
         int foundIdx = -1;

         for (int i = 0; i < collection.size(); i++) {
            E element = collection.get(i);
            if (predicate.test(element)) {
               foundIdx = i;
               break;
            }
         }

         return foundIdx;
      } finally {
         Pool.tryRelease(predicate);
      }
   }

   public static <E> boolean any(E[] elements, Predicate<E> predicate) {
      return contains(elements, predicate);
   }

   public static <E, S> boolean any(E[] elements, S compareElement, BiPredicate<E, S> predicate) {
      return contains(elements, compareElement, predicate);
   }

   public static <E> boolean contains(E[] collection, int count, E e) {
      return indexOf(collection, count, e) != -1;
   }

   public static <E, S> boolean contains(E[] collection, S containsItem, BiPredicate<E, S> predicate) {
      return indexOf(collection, containsItem, predicate) > -1;
   }

   public static <E, S> boolean contains(List<E> collection, S containsItem, BiPredicate<E, S> predicate) {
      return indexOf(collection, containsItem, predicate) > -1;
   }

   public static <E, S> boolean contains(Collection<E> it, S containsItem, BiPredicate<E, S> predicate) {
      if (it instanceof List<E> es) {
         return contains(es, containsItem, predicate);
      } else {
         try {
            boolean contains = false;

            for (E val : it) {
               if (predicate.test(val, containsItem)) {
                  contains = true;
                  break;
               }
            }

            return contains;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E, S> boolean contains(Iterable<E> it, S containsItem, BiPredicate<E, S> predicate) {
      if (it instanceof List<E> es) {
         return indexOf(es, containsItem, predicate) > -1;
      } else {
         try {
            boolean contains = false;

            for (E val : it) {
               if (predicate.test(val, containsItem)) {
                  contains = true;
                  break;
               }
            }

            return contains;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E> boolean contains(E[] collection, Predicate<E> predicate) {
      return indexOf(collection, predicate) > -1;
   }

   public static <E> boolean contains(List<E> collection, Predicate<E> predicate) {
      return indexOf(collection, predicate) > -1;
   }

   public static <E> boolean contains(Collection<E> it, Predicate<E> predicate) {
      if (it instanceof List<E> es) {
         return contains(es, predicate);
      } else {
         try {
            boolean contains = false;

            for (E val : it) {
               if (predicate.test(val)) {
                  contains = true;
                  break;
               }
            }

            return contains;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E> boolean contains(Iterable<E> it, Predicate<E> predicate) {
      if (it instanceof List<E> es) {
         return indexOf(es, predicate) > -1;
      } else {
         try {
            boolean contains = false;

            for (E val : it) {
               if (predicate.test(val)) {
                  contains = true;
                  break;
               }
            }

            return contains;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E> E find(E[] collection, Predicate<E> predicate) {
      return findOrDefault(collection, predicate, null);
   }

   public static <E, S> E find(E[] collection, S comparisonItem, BiPredicate<E, S> predicate) {
      return findOrDefault(collection, comparisonItem, predicate, null);
   }

   public static <E> E findOrDefault(E[] collection, Predicate<E> predicate, E defaultItem) {
      int indexOf = indexOf(collection, predicate);
      return indexOf > -1 ? collection[indexOf] : defaultItem;
   }

   public static <E, S> E findOrDefault(E[] collection, S comparisonItem, BiPredicate<E, S> predicate, E defaultItem) {
      int indexOf = indexOf(collection, comparisonItem, predicate);
      return indexOf > -1 ? collection[indexOf] : defaultItem;
   }

   public static <E, S> E findOrDefault(Iterable<E> collection, S comparisonItem, BiPredicate<E, S> predicate, E defaultItem) {
      E foundItem = find(collection, comparisonItem, predicate);
      return foundItem != null ? foundItem : defaultItem;
   }

   public static <E> E find(List<E> collection, Predicate<E> predicate) {
      int indexOf = indexOf(collection, predicate);
      return indexOf > -1 ? collection.get(indexOf) : null;
   }

   public static <E> E find(Iterable<E> collection, Predicate<E> predicate) {
      if (collection instanceof List<E> es) {
         return find(es, predicate);
      } else {
         try {
            for (E element : collection) {
               if (predicate.test(element)) {
                  return element;
               }
            }

            return null;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E, S> E find(List<E> collection, S comparisonItem, BiPredicate<E, S> predicate) {
      int indexOf = indexOf(collection, comparisonItem, predicate);
      return indexOf > -1 ? collection.get(indexOf) : null;
   }

   public static <E, S> E find(Iterable<E> collection, S comparisonItem, BiPredicate<E, S> predicate) {
      if (collection instanceof List<E> es) {
         return find(es, comparisonItem, predicate);
      } else {
         try {
            for (E element : collection) {
               if (predicate.test(element, comparisonItem)) {
                  return element;
               }
            }

            return null;
         } finally {
            Pool.tryRelease(predicate);
         }
      }
   }

   public static <E, S> List<E> listConvert(List<S> source, Function<S, E> converter) {
      return source.isEmpty() ? Collections.emptyList() : new PZConvertList<>(source, converter);
   }

   public static <E, S> Iterable<E> itConvert(Iterable<S> source, Function<S, E> converter) {
      return new PZConvertIterable<>(source, converter);
   }

   public static <E, S> List<E> listConvert(List<S> source, List<E> dest, Function<S, E> converter) {
      dest.clear();

      for (int i = 0; i < source.size(); i++) {
         dest.add(converter.apply(source.get(i)));
      }

      return dest;
   }

   public static <E> int lengthOf(E[] array) {
      return array != null ? array.length : 0;
   }

   public static int lengthOf(int[] array) {
      return array != null ? array.length : 0;
   }

   public static int lengthOf(float[] array) {
      return array != null ? array.length : 0;
   }

   public static <T extends Enum<T>> Map<String, T> generateNameToEnumLookUpTable(Class<T> enumClass, Function<T, String> nameProvider) {
      Map<String, T> map = new HashMap<>();

      for (T val : enumClass.getEnumConstants()) { // pzopt: decompiler fix, the typed array
         map.put(nameProvider.apply(val), val);
      }

      return map;
   }

   public static <E> int count(E[] array, E element) {
      int count = 0;

      for (E arrayItem : array) {
         if (arrayItem == element) {
            count++;
         }
      }

      return count;
   }

   public static <E, S> int count(E[] array, S comparisonItem, ICallback<E, S> predicate) {
      int count = 0;

      for (E arrayItem : array) {
         if (predicate.test(arrayItem, comparisonItem)) {
            count++;
         }
      }

      return count;
   }

   public static <E> int count(E[] array, Predicate<E> predicate) {
      int count = 0;

      for (E arrayItem : array) {
         if (predicate.test(arrayItem)) {
            count++;
         }
      }

      return count;
   }

   public static <E> int count(E[] array, int maxCount, Predicate<E> predicate) {
      int count = 0;

      for (E arrayItem : array) {
         if (count == maxCount) {
            break;
         }

         if (predicate.test(arrayItem)) {
            count++;
         }
      }

      return count;
   }

   public static <E, S> int count(E[] array, int maxCount, S comparisonItem, ICallback<E, S> predicate) {
      int count = 0;

      for (E arrayItem : array) {
         if (count == maxCount) {
            break;
         }

         if (predicate.test(arrayItem, comparisonItem)) {
            count++;
         }
      }

      return count;
   }

   public static <E> E[] trimRight(E[] array, int trimAmount) {
      if (array == null) {
         return null;
      }

      int trimmedLength = array.length - trimAmount;
      return (E[])(trimmedLength < 1
         ? newInstance(array.getClass().getComponentType(), 0)
         : arrayCopy(newInstance(array.getClass().getComponentType(), trimmedLength), array, 0, trimmedLength));
   }

   public static <E> E[] trimLeft(E[] array, int trimAmount) {
      if (array == null) {
         return null;
      }

      int trimmedLength = array.length - trimAmount;
      if (trimmedLength < 1) {
         return (E[])newInstance(array.getClass().getComponentType(), 0);
      }

      E[] trimmedArray = (E[])newInstance(array.getClass().getComponentType(), trimmedLength);
      System.arraycopy(array, trimAmount, trimmedArray, 0, trimmedLength);
      return trimmedArray;
   }

   public static <E> E[] sub(E[] array, int idxStart, int idxEnd) {
      int length = idxEnd - idxStart;
      if (length < 1) {
         return (E[])newInstance(array.getClass().getComponentType(), 0);
      }

      E[] subArray = (E[])newInstance(array.getClass().getComponentType(), length);
      System.arraycopy(array, idxStart, subArray, 0, length);
      return subArray;
   }

   public static <E, S, T1> List<E> listConvert(List<S> source, List<E> dest, T1 v1, PZArrayUtil.IListConverter1Param<S, E, T1> converter) {
      dest.clear();

      for (int i = 0; i < source.size(); i++) {
         dest.add(converter.convert(source.get(i), v1));
      }

      return dest;
   }

   private static <E> List<E> asList(E[] list) {
      return Arrays.asList(list);
   }

   private static List<Float> asList(float[] list) {
      return new PrimitiveFloatList(list);
   }

   private static <E> Iterable<E> asSafeIterable(E[] array) {
      return array != null ? asList(array) : PZEmptyIterable.getInstance();
   }

   private static Iterable<Float> asSafeIterable(float[] array) {
      return array != null ? asList(array) : PZEmptyIterable.getInstance();
   }

   public static String arrayToString(float[] list) {
      return arrayToString(asSafeIterable(list));
   }

   public static String arrayToString(float[] list, String prefix, String suffix, String delimiter) {
      return arrayToString(asSafeIterable(list), prefix, suffix, delimiter);
   }

   public static <E> String arrayToString(E[] list) {
      return arrayToString(asSafeIterable(list));
   }

   public static <E> String arrayToString(E[] list, String prefix, String suffix, String delimiter) {
      return arrayToString(asSafeIterable(list), prefix, suffix, delimiter);
   }

   public static <E> String arrayToString(E[] list, Function<E, String> toString, String prefix, String suffix, String delimiter) {
      return arrayToString(asSafeIterable(list), toString, prefix, suffix, delimiter);
   }

   public static <E> String arrayToString(Iterable<E> list, Function<E, String> toString) {
      return arrayToString(list, toString, "{", "}", System.lineSeparator());
   }

   public static <E> String arrayToString(Iterable<E> list) {
      return arrayToString(list, String::valueOf, "{", "}", System.lineSeparator());
   }

   public static <E> String arrayToString(Iterable<E> list, String prefix, String suffix, String delimiter) {
      return arrayToString(list, String::valueOf, prefix, suffix, delimiter);
   }

   public static <E> String arrayToString(Iterable<E> list, Function<E, String> toString, String prefix, String suffix, String delimiter) {
      StringBuilder result = new StringBuilder(prefix);
      if (list != null) {
         boolean isFirst = true;

         for (E item : list) {
            if (!isFirst) {
               result.append(delimiter);
            }

            String stringVal = toString.apply(item);
            result.append(stringVal);
            isFirst = false;
         }
      }

      result.append(suffix);
      Pool.tryRelease(toString);
      return result.toString();
   }

   public static <E> E[] newInstance(Class<?> componentType, int length) {
      return (E[])((Object[])Array.newInstance(componentType, length));
   }

   public static <E> E[] newInstance(Class<?> componentType, int length, Supplier<E> allocator) {
      E[] newArray = (E[])newInstance(componentType, length);
      int i = 0;

      for (int count = newArray.length; i < count; i++) {
         newArray[i] = allocator.get();
      }

      return newArray;
   }

   public static <E> E[] newInstance(Class<?> componentType, E[] reusableArray, int newLength) {
      return (E[])newInstance(componentType, reusableArray, newLength, false, () -> null);
   }

   public static <E> E[] newInstance(Class<?> componentType, E[] reusableArray, int newLength, boolean growOnly) {
      return (E[])newInstance(componentType, reusableArray, newLength, growOnly, () -> null);
   }

   public static <E> E[] newInstance(Class<?> componentType, E[] reusableArray, int newLength, Supplier<E> newAllocator) {
      return newInstance(componentType, reusableArray, newLength, false, newAllocator);
   }

   public static <E> E[] newInstance(Class<?> componentType, E[] reusableArray, int newLength, boolean growOnly, Supplier<E> newAllocator) {
      if (reusableArray == null) {
         return newInstance(componentType, newLength, newAllocator);
      }

      int oldLength = reusableArray.length;
      if (oldLength == newLength) {
         return reusableArray;
      }

      if (growOnly && oldLength > newLength) {
         return reusableArray;
      }

      E[] newArray = (E[])newInstance(componentType, newLength);
      arrayCopy(newArray, reusableArray, 0, PZMath.min(newLength, oldLength));
      if (newLength > oldLength) {
         for (int i = oldLength; i < newLength; i++) {
            newArray[i] = newAllocator.get();
         }
      }

      if (newLength < oldLength) {
         for (int i = newLength; i < oldLength; i++) {
            reusableArray[i] = Pool.tryRelease(reusableArray[i]);
         }
      }

      return newArray;
   }

   public static float[] add(float[] array, float val) {
      int lengthOf = lengthOf(array);
      float[] newArray = new float[lengthOf + 1];
      arrayCopy(newArray, array, 0, lengthOf);
      newArray[lengthOf] = val;
      return newArray;
   }

   public static int[] add(int[] array, int val) {
      int lengthOf = lengthOf(array);
      int[] newArray = new int[lengthOf + 1];
      arrayCopy(newArray, array, 0, lengthOf);
      newArray[lengthOf] = val;
      return newArray;
   }

   public static <E> E[] add(E[] array, E val) {
      int lengthOf = lengthOf(array);
      E[] newArray = (E[])newInstance(array.getClass().getComponentType(), lengthOf + 1);
      arrayCopy(newArray, array, 0, lengthOf);
      newArray[lengthOf] = val;
      return newArray;
   }

   public static <E> E[] concat(E[] arrayA, E[] arrayB) {
      boolean arrayAEmpty = arrayA == null || arrayA.length == 0;
      boolean arrayBEmpty = arrayB == null || arrayB.length == 0;
      if (arrayAEmpty && arrayBEmpty) {
         return null;
      }

      if (arrayAEmpty) {
         return (E[])shallowClone(arrayB);
      }

      if (arrayBEmpty) {
         return arrayA;
      }

      E[] newArray = (E[])newInstance(arrayA.getClass().getComponentType(), arrayA.length + arrayB.length);
      arrayCopy(newArray, arrayA, 0, arrayA.length);
      System.arraycopy(arrayB, 0, newArray, arrayA.length, arrayB.length);
      return newArray;
   }

   public static <E, S extends E> E[] arrayCopy(E[] to, S[] from, int startIdx, int endIdx) {
      return (E[])arrayCopy(to, from, startIdx, endIdx, null, null);
   }

   public static <E, S extends E> E[] arrayCopy(
      E[] to, S[] from, int startIdx, int endIdx, Supplier<E> allocator, zombie.util.lambda.Invokers.Params2.ICallback<E, S> copier
   ) {
      if (copier != null) {
         for (int i = startIdx; i < endIdx; i++) {
            if (to[i] == null && allocator != null) {
               to[i] = allocator.get();
            }

            copier.accept(to[i], from[i]);
         }
      } else {
         if (startIdx >= 0 && endIdx > startIdx && endIdx <= from.length && endIdx <= to.length && pzopt.LoopAb.on(pzopt.LoopAb.I_L22)) { // pzopt: loops=L22
            System.arraycopy(from, startIdx, to, startIdx, endIdx - startIdx); // pzopt: loops=L22
            return to; // pzopt: loops=L22
         } // pzopt: loops=L22
         for (int i = startIdx; i < endIdx; i++) {
            to[i] = (E)from[i];
         }
      }

      return to;
   }

   public static float[] arrayCopy(float[] to, float[] from, int startIdx, int endIdx) {
      if (pzopt.LoopAb.L22) return pzoptCopy(to, from, startIdx, endIdx); // pzopt: loops=L22
      for (int i = startIdx; i < endIdx; i++) {
         to[i] = from[i];
      }

      return to;
   }

   private static float[] pzoptCopy(float[] to, float[] from, int startIdx, int endIdx) { // pzopt: loops=L22
      if (startIdx >= 0 && endIdx > startIdx && endIdx <= from.length && endIdx <= to.length && pzopt.LoopAb.on(pzopt.LoopAb.I_L22)) { // pzopt: loops=L22
         System.arraycopy(from, startIdx, to, startIdx, endIdx - startIdx); // pzopt: loops=L22
         return to; // pzopt: loops=L22
      } // pzopt: loops=L22
      for (int i = startIdx; i < endIdx; i++) { // pzopt: loops=L22
         to[i] = from[i]; // pzopt: loops=L22
      } // pzopt: loops=L22

      return to; // pzopt: loops=L22
   } // pzopt: loops=L22

   public static int[] arrayCopy(int[] to, int[] from, int startIdx, int endIdx) {
      if (pzopt.LoopAb.L22) return pzoptCopy(to, from, startIdx, endIdx); // pzopt: loops=L22
      for (int i = startIdx; i < endIdx; i++) {
         to[i] = from[i];
      }

      return to;
   }

   private static int[] pzoptCopy(int[] to, int[] from, int startIdx, int endIdx) { // pzopt: loops=L22
      if (startIdx >= 0 && endIdx > startIdx && endIdx <= from.length && endIdx <= to.length && pzopt.LoopAb.on(pzopt.LoopAb.I_L22)) { // pzopt: loops=L22
         System.arraycopy(from, startIdx, to, startIdx, endIdx - startIdx); // pzopt: loops=L22
         return to; // pzopt: loops=L22
      } // pzopt: loops=L22
      for (int i = startIdx; i < endIdx; i++) { // pzopt: loops=L22
         to[i] = from[i]; // pzopt: loops=L22
      } // pzopt: loops=L22

      return to; // pzopt: loops=L22
   } // pzopt: loops=L22

   public static <L extends List<E>, E> L arrayCopy(L to, List<? extends E> from) {
      to.clear();
      to.addAll(from);
      return to;
   }

   public static <E> E[] arrayCopy(E[] to, List<? extends E> from) {
      for (int i = 0; i < from.size(); i++) {
         to[i] = (E)from.get(i);
      }

      return to;
   }

   public static <E, S extends E> E[] arrayCopy(E[] to, S[] from) {
      System.arraycopy(from, 0, to, 0, from.length);
      return to;
   }

   public static <E> E[] arrayCopyFiltered(E[] to, E[] from, Predicate<E> filterPredicate) {
      int count = 0;

      for (E fromElement : from) {
         if (count == to.length) {
            break;
         }

         if (filterPredicate.test(fromElement)) {
            to[count++] = fromElement;
         }
      }

      return to;
   }

   public static <E, S> E[] arrayCopyFiltered(E[] to, E[] from, S comparisonItem, ICallback<E, S> filterPredicate) {
      int count = 0;

      for (E fromElement : from) {
         if (count == to.length) {
            break;
         }

         if (filterPredicate.test(fromElement, comparisonItem)) {
            to[count++] = fromElement;
         }
      }

      return to;
   }

   public static <E> E[] filtered(E[] from, Predicate<E> predicate) {
      int count = count(from, predicate);
      return (E[])(count == from.length ? from : arrayCopyFiltered(newInstance(from.getClass().getComponentType(), count), from, predicate));
   }

   public static <E> E[] filtered(E[] from, int maxCount, Predicate<E> predicate) {
      int count = count(from, maxCount, predicate);
      return (E[])(count == from.length ? from : arrayCopyFiltered(newInstance(from.getClass().getComponentType(), count), from, predicate));
   }

   public static <E, S> E[] filtered(E[] from, S comparisonItem, ICallback<E, S> predicate) {
      int count = count(from, comparisonItem, predicate);
      return (E[])(count == from.length ? from : arrayCopyFiltered(newInstance(from.getClass().getComponentType(), count), from, comparisonItem, predicate));
   }

   public static <L extends List<E>, E, S> L arrayConvert(L to, List<S> from, Function<S, E> converter) {
      to.clear();
      int i = 0;

      for (int size = from.size(); i < size; i++) {
         S fromVal = from.get(i);
         to.add(converter.apply(fromVal));
      }

      return to;
   }

   public static <E, S> E[] arrayConvert(E[] to, S[] from, Function<S, E> converter) {
      int i = 0;

      for (int size = from.length; i < size; i++) {
         S fromVal = from[i];
         to[i] = converter.apply(fromVal);
      }

      return to;
   }

   public static float[] clone(float[] src) {
      if (isNullOrEmpty(src)) {
         return src;
      }

      float[] copy = new float[src.length];
      arrayCopy(copy, src, 0, src.length);
      return copy;
   }

   public static <E> E[] clone(E[] src, Supplier<E> allocator, zombie.util.lambda.Invokers.Params2.ICallback<E, E> copier) {
      if (isNullOrEmpty(src)) {
         return src;
      }

      E[] copy = (E[])newInstance(src.getClass().getComponentType(), src.length);
      arrayCopy(copy, src, 0, src.length, allocator, copier);
      return copy;
   }

   public static <E> E[] shallowClone(E[] src) {
      return (E[])clone(src, null, null);
   }

   public static <E> boolean isNullOrEmpty(E[] array) {
      return array == null || array.length == 0;
   }

   public static boolean isNullOrEmpty(int[] array) {
      return array == null || array.length == 0;
   }

   public static boolean isNullOrEmpty(float[] array) {
      return array == null || array.length == 0;
   }

   public static <E> boolean isNullOrEmpty(List<E> list) {
      return list == null || list.isEmpty();
   }

   public static <E> boolean isNullOrEmpty(Iterable<E> it) {
      if (it instanceof List<E> es) {
         return isNullOrEmpty(es);
      } else {
         boolean isEmpty = true;
         Iterator var2 = it.iterator();
         if (var2.hasNext()) {
            Object var3 = var2.next();
            isEmpty = false;
         }

         return isEmpty;
      }
   }

   public static <E> E getOrDefault(List<E> list, int i) {
      return getOrDefault(list, i, null);
   }

   public static <E> E getOrDefault(List<E> list, int i, E defaultVal) {
      return i >= 0 && i < list.size() ? list.get(i) : defaultVal;
   }

   public static <E> E getOrDefault(E[] list, int i, E defaultVal) {
      return list != null && i >= 0 && i < list.length ? list[i] : defaultVal;
   }

   public static float getOrDefault(float[] list, int i, float defaultVal) {
      return list != null && i >= 0 && i < list.length ? list[i] : defaultVal;
   }

   public static int getOrDefault(int[] list, int i, int defaultVal) {
      return list != null && i >= 0 && i < list.length ? list[i] : defaultVal;
   }

   public static int[] arraySet(int[] arr, int val) {
      if (isNullOrEmpty(arr)) {
         return arr;
      }

      int i = 0;

      for (int count = arr.length; i < count; i++) {
         arr[i] = val;
      }

      return arr;
   }

   public static float[] arraySet(float[] arr, float val) {
      if (isNullOrEmpty(arr)) {
         return arr;
      }

      int i = 0;

      for (int count = arr.length; i < count; i++) {
         arr[i] = val;
      }

      return arr;
   }

   public static <E> E[] arraySet(E[] arr, E val) {
      if (isNullOrEmpty(arr)) {
         return arr;
      }

      int i = 0;

      for (int count = arr.length; i < count; i++) {
         arr[i] = val;
      }

      return arr;
   }

   public static <E> E[] arrayPopulate(E[] arr, Supplier<E> supplier) {
      return arrayPopulate(arr, supplier, 0, lengthOf(arr));
   }

   public static <E> E[] arrayPopulate(E[] arr, Supplier<E> supplier, int startIdx, int endIdx) {
      if (isNullOrEmpty(arr)) {
         return arr;
      }

      for (int i = startIdx; i < endIdx; i++) {
         arr[i] = supplier.get();
      }

      return arr;
   }

   public static int[] insertAt(int[] arr, int insertAt, int val) {
      for (int i = arr.length - 1; i > insertAt; i--) {
         arr[i] = arr[i - 1];
      }

      arr[insertAt] = val;
      return arr;
   }

   public static float[] insertAt(float[] arr, int insertAt, float val) {
      for (int i = arr.length - 1; i > insertAt; i--) {
         arr[i] = arr[i - 1];
      }

      arr[insertAt] = val;
      return arr;
   }

   public static <E> E[] insertAt(E[] arr, int insertAt, E val) {
      for (int i = arr.length - 1; i > insertAt; i--) {
         arr[i] = arr[i - 1];
      }

      arr[insertAt] = val;
      return arr;
   }

   public static <E> E[] toArray(List<E> list) {
      if (list != null && !list.isEmpty()) {
         E[] newArray = (E[])newInstance(list.getFirst().getClass(), list.size());
         arrayCopy(newArray, list);
         return newArray;
      } else {
         return null;
      }
   }

   public static <E> int indexOf(E[] arr, int count, E val) {
      for (int i = 0; i < count; i++) {
         if (arr[i] == val) {
            return i;
         }
      }

      return -1;
   }

   public static int indexOf(float[] arr, int count, float val) {
      for (int i = 0; i < count; i++) {
         if (arr[i] == val) {
            return i;
         }
      }

      return -1;
   }

   public static boolean contains(float[] arr, int count, float val) {
      return indexOf(arr, count, val) != -1;
   }

   public static int indexOf(int[] arr, int count, int val) {
      for (int i = 0; i < count; i++) {
         if (arr[i] == val) {
            return i;
         }
      }

      return -1;
   }

   public static boolean contains(int[] arr, int count, int val) {
      return indexOf(arr, count, val) != -1;
   }

   public static <E> void forEach(List<E> list, Consumer<? super E> consumer) {
      try {
         if (list == null) {
            return;
         }

         int i = 0;

         for (int count = list.size(); i < count; i++) {
            E element = list.get(i);
            consumer.accept(element);
         }
      } finally {
         Pool.tryRelease(consumer);
      }
   }

   public static <E, Param> void forEach(List<E> list, Param param, BiConsumer<? super E, Param> consumer) {
      if (consumer != null && list != null) {
         int i = 0;

         for (int count = list.size(); i < count; i++) {
            E element = list.get(i);
            consumer.accept(element, param);
         }
      }
   }

   public static <E> void forEach(Iterable<E> it, Consumer<? super E> consumer) {
      if (it == null) {
         Pool.tryRelease(consumer);
      } else if (it instanceof List<E> es) {
         forEach(es, consumer);
      } else {
         try {
            for (E element : it) {
               consumer.accept(element);
            }
         } finally {
            Pool.tryRelease(consumer);
         }
      }
   }

   public static <E> void forEach(E[] elements, Consumer<? super E> consumer) {
      if (!isNullOrEmpty(elements)) {
         int i = 0;

         for (int elementsLength = elements.length; i < elementsLength; i++) {
            consumer.accept(elements[i]);
         }
      }
   }

   public static <E, Param> void forEach(E[] elements, Param param, BiConsumer<? super E, Param> consumer) {
      if (!isNullOrEmpty(elements)) {
         int i = 0;

         for (int elementsLength = elements.length; i < elementsLength; i++) {
            consumer.accept(elements[i], param);
         }
      }
   }

   public static <E> void forEachReplace(List<E> list, Function<? super E, ? super E> replacer) {
      try {
         if (list == null) {
            return;
         }

         int i = 0;

         for (int count = list.size(); i < count; i++) {
            E element = list.get(i);
            E replacement = (E)replacer.apply(element);
            list.set(i, replacement);
         }
      } finally {
         Pool.tryRelease(replacer);
      }
   }

   public static <K, V> V getOrCreate(HashMap<K, V> map, K key, Supplier<V> allocator) {
      V val = map.get(key);
      if (val == null) {
         val = allocator.get();
         map.put(key, val);
      }

      return val;
   }

   public static <E> void sort(Stack<E> stack, Comparator<E> comparator) {
      try {
         stack.sort(comparator);
      } finally {
         Pool.tryRelease(comparator);
      }
   }

   public static <E> void sort(List<E> list, Comparator<E> comparator) {
      try {
         list.sort(comparator);
      } finally {
         Pool.tryRelease(comparator);
      }
   }

   public static <E> boolean sequenceEqual(E[] a, List<? extends E> b) {
      return sequenceEqual(a, b, PZArrayUtil.Comparators::objectsEqual);
   }

   public static <E> boolean sequenceEqual(E[] a, List<? extends E> b, Comparator<E> comparator) {
      return a.length == b.size() && sequenceEqual(asList(a), b, comparator);
   }

   public static <E> boolean sequenceEqual(List<? extends E> a, List<? extends E> b) {
      return sequenceEqual(a, b, PZArrayUtil.Comparators::objectsEqual);
   }

   public static <E> boolean sequenceEqual(List<? extends E> a, List<? extends E> b, Comparator<E> comparator) {
      if (a.size() != b.size()) {
         return false;
      }

      boolean equals = true;
      int i = 0;

      for (int count = a.size(); i < count; i++) {
         E valA = (E)a.get(i);
         E valB = (E)b.get(i);
         if (comparator.compare(valA, valB) != 0) {
            equals = false;
            break;
         }
      }

      return equals;
   }

   public static int[] arrayAdd(int[] a, int[] b) {
      for (int i = 0; i < a.length; i++) {
         a[i] += b[i];
      }

      return a;
   }

   public static <E> void addAll(ArrayList<E> dest, List<E> src) {
      dest.ensureCapacity(dest.size() + src.size());

      if (src instanceof ArrayList<E> pzoptSrc && pzopt.LoopAb.on(pzopt.LoopAb.I_K22)) { // pzopt: loops=K22, the same calls with ArrayList's static type: get / size no longer go through this shared helper's List call site that sees every list class
         for (int i = 0; i < pzoptSrc.size(); i++) { // pzopt: loops=K22, the size read every step (dest == src grows as before)
            dest.add(pzoptSrc.get(i)); // pzopt: loops=K22
         } // pzopt: loops=K22
         return; // pzopt: loops=K22
      } // pzopt: loops=K22
      for (int i = 0; i < src.size(); i++) {
         dest.add(src.get(i));
      }
   }

   public static <E> void addAll(List<E> dest, List<E> src) {
      if (dest instanceof ArrayList<E> dest2) {
         addAll(dest2, src);
      } else {
         for (int i = 0; i < src.size(); i++) {
            dest.add(src.get(i));
         }
      }
   }

   public static <T> void addUniqueReference(List<T> list, T newItem) {
      int size = list.size();

      for (int i = 0; i < size; i++) {
         if (newItem == list.get(i)) {
            return;
         }
      }

      list.add(newItem);
   }

   public static class Comparators {
      public static <E> int referencesEqual(E a, E b) {
         return a == b ? 0 : 1;
      }

      public static <E> int objectsEqual(E a, E b) {
         return a != null && a.equals(b) ? 0 : 1;
      }

      public static int equalsIgnoreCase(String a, String b) {
         return StringUtils.equals(a, b) ? 0 : 1;
      }
   }

   public interface IListConverter1Param<S, E, T1> {
      E convert(S var1, T1 var2);
   }

   /** pzopt: B419, two plain array lists: one copy instead of an add per element. */
   public static <E> void pzoptBr419_addAll(ArrayList<E> dest, List<E> src) { // pzopt
      if (src.getClass() == ArrayList.class && dest.getClass() == ArrayList.class && src != dest) { // pzopt
         if (!src.isEmpty()) { // pzopt
            dest.addAll(src); // pzopt
         } // pzopt
      } else { // pzopt
         pzoptStock_addAll(dest, src); // pzopt
      } // pzopt
   } // pzopt

   public static <E> void pzoptBr419c_addAll(ArrayList<E> dest, List<E> src) { // pzopt: check
      ArrayList<E> ours = new ArrayList<>(dest); // pzopt
      pzoptBr419_addAll(ours, src); // pzopt
      pzoptStock_addAll(dest, src); // pzopt
      boolean same = ours.size() == dest.size(); // pzopt
      for (int i = 0; same && i < ours.size(); i++) { // pzopt
         same = ours.get(i) == dest.get(i); // pzopt
      } // pzopt
      pzopt.Br.check(419, true, same); // pzopt
   } // pzopt

   public static <E> void pzoptStock_addAll(ArrayList<E> dest, List<E> src) { // pzopt
      throw new IllegalStateException(); // pzopt
   } // pzopt

}
