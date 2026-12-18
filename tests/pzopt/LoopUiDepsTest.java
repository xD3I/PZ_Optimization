package pzopt;

/** UiDepsTest with loops=L12 and its check: the planned validation gives the answers of the full one. */
public class LoopUiDepsTest {
   public static void main(String[] args) throws Exception {
      System.setProperty("pzopt.loops", "L12");
      System.setProperty("pzopt.devLoopCheck", "true");
      Check.check(LoopAb.L12 && LoopCheck.ON, "loops=L12 and the check are on");
      repeats();
      getters();
      UiDepsTest.main(args);
      Check.check(LoopCheck.diffs(LoopAb.I_L12) == 0, "left-out calls: " + LoopCheck.describe());
      Check.check(LoopCheck.checks(LoopAb.I_L12) > 10, "calls were left out");
      System.out.println("LoopUiDepsTest: ok (" + LoopCheck.describe() + ")");
   }

   /** The same getter asked several times: asked once at the check, again after an update call, and every change is seen. */
   private static void repeats() throws Exception {
      UiDepsTest.Item a = new UiDepsTest.Item(), b = new UiDepsTest.Item();
      // one Method object per getter, as the game's MethodCaller holds it (getMethod makes a new one each time)
      java.lang.reflect.Method name = UiDepsTest.m("getName"), age = UiDepsTest.m("getAge"), update = UiDepsTest.m("updateAge");
      UiDeps.Log log = new UiDeps.Log();
      UiDeps.begin(log, null);
      for (int i = 0; i < 6; i++) {
         UiDepsTest.call(name, a);
         UiDepsTest.call(name, b);
         UiDepsTest.call(age, a);
      }
      UiDepsTest.call(update, a);
      UiDepsTest.call(age, a);
      UiDeps.end(log);
      UiDeps.reset();
      Check.check(log.n == 20 && log.nck == 5, "20 calls, 5 to ask: " + log.n + ", " + log.nck);
      Check.check(UiDepsTest.validate(log) == UiDeps.VALID, "repeated getters, nothing changed: valid");
      b.name = "Hammer";
      Check.check(UiDepsTest.validate(log) == UiDeps.INVALID, "a repeated getter's answer changed: invalid");
      b.name = "Axe";
      Check.check(UiDepsTest.validate(log) == UiDeps.VALID, "back to the recorded answer: valid");
      a.hidden = 9;
      Check.check(UiDepsTest.validate(log) == UiDeps.INVALID, "the getter after the update call is asked again: invalid");
   }

   /** Each getter called directly gives what Method.invoke gives. */
   private static void getters() throws Exception {
      zombie.ui.UIElement parent = new zombie.ui.UIElement(), u = new zombie.ui.UIElement();
      parent.setX(100.0);
      parent.setY(200.0);
      u.setParent(parent);
      u.setX(3.0);
      u.setY(5.0);
      u.setWidth(70.0);
      u.setHeight(90.0);
      java.lang.reflect.Field ops = UiDeps.class.getDeclaredField("OPS");
      ops.setAccessible(true);
      java.lang.reflect.Method opOf = UiDeps.class.getDeclaredMethod("opOf", java.lang.reflect.Method.class);
      java.lang.reflect.Method call = UiDeps.class.getDeclaredMethod("call", UiDeps.Log.class, int.class, byte.class);
      opOf.setAccessible(true);
      call.setAccessible(true);
      String[] names = (String[])ops.get(null);
      UiDeps.Log log = new UiDeps.Log();
      for (byte i = 1; i < names.length; i++) {
         java.lang.reflect.Method m = zombie.ui.UIElement.class.getMethod(names[i]);
         Check.check((Byte)opOf.invoke(null, m) == i, names[i] + " has its number");
         log.m[0] = m;
         log.self[0] = u;
         log.args[0] = null;
         Object want = m.invoke(u), got = call.invoke(null, log, 0, i);
         Check.check(want == got || want != null && want.equals(got) && want.getClass() == got.getClass(), names[i] + ": " + got + " for " + want);
      }
   }
}
