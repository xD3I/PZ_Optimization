package pzopt;

/**
 * mc-visible (2026-12-05): the view-rectangle test behind visSquareCull / visSplashCull, the alternation names, and the
 * rule that every entry point answers "draw as stock" while its key is off.
 */
public class VisCullTest {
   public static void main(String[] args) {
      zombie.iso.IsoCamera.frameState.offscreenWidth = 1000;
      zombie.iso.IsoCamera.frameState.offscreenHeight = 500;
      zombie.iso.IsoCamera.frameState.offX = 0.0F;
      zombie.iso.IsoCamera.frameState.offY = 0.0F;
      zombie.iso.IsoCamera.frameState.zoom = 1.0F;
      Check.check(!VisCull.rectOff(10.0F, 10.0F, 20.0F, 20.0F), "a quad inside the view is kept");
      Check.check(VisCull.rectOff(-30.0F, 10.0F, -1.0F, 20.0F), "left of the view");
      Check.check(VisCull.rectOff(-30.0F, 10.0F, 0.0F, 20.0F), "ending on the left edge covers no pixel");
      Check.check(!VisCull.rectOff(-30.0F, 10.0F, 1.0F, 20.0F), "one pixel inside is kept");
      Check.check(VisCull.rectOff(1000.0F, 10.0F, 1100.0F, 20.0F), "right of the view");
      Check.check(!VisCull.rectOff(999.0F, 10.0F, 1100.0F, 20.0F), "one pixel inside on the right is kept");
      Check.check(VisCull.rectOff(10.0F, -20.0F, 20.0F, 0.0F), "above the view");
      Check.check(VisCull.rectOff(10.0F, 500.0F, 20.0F, 600.0F), "below the view");
      Check.check(!VisCull.rectOff(-5000.0F, -5000.0F, 5000.0F, 5000.0F), "a quad covering the view is kept");

      // keys off (the defaults): every entry point leaves the stock path alone
      Check.check(!Config.VIS_SQUARE_CULL && !Config.VIS_SPLASH_CULL && !Config.VIS_SPLASH_IDLE && Config.VIS_ITEM_MIN_PX == 0 && Config.VIS_TREE_CULL == 0
         && Config.DEV_VIS_CENSUS == 0 && !Config.DEV_VIS_CHECK, "every mc-visible key is off by default");
      Check.check(VisCull.splash(-5000.0F, -5000.0F, 10.0F, 10.0F) == 0, "visSplashCull off: a far-off splash is still drawn");
      Check.check(VisCull.squareBegin(null, VisCull.WALK_ITEMS) == 0, "visSquareCull off: drawn as stock");
      Check.check(!VisCull.splashIdle(), "visSplashIdle off: the walk runs");
      Check.check(!VisCull.itemTiny(null), "visItemMinPx off: drawn");
      Check.check(!VisCull.treeHidden(null, null), "visTreeCull off: baked");
      Check.check(VisCull.section("splashes").equals("splashes"), "no GPU section split without an alternation");
      Check.check(!Config.VIS_SPLASH_BATCH && !VisCull.splashBatch() && !VisCull.splashStateKept(0), "visSplashBatch off: every splash sets its state");
      Check.check(VisAb.bit("visSplashBatch") == 1L << 47, "visSplashBatch alternates on bit 47");

      // alternation names: bit 47 of GtAb's mask, their own bits here
      Check.check(VisAb.bit("visAll") == 1L << 47 && VisAb.bit("visSquareCull") == 1L << 47 && VisAb.bit("visNoop") == 1L << 47, "names map to GtAb bit 47");
      Check.check(VisAb.bit("tileRecordParallel") == 0L && VisAb.bit("") == 0L, "other names are not ours");
      Check.check(VisAb.on(VisAb.SQUARE) && VisAb.on(VisAb.TREE) && VisAb.phase1() == 1, "no alternation: every key reads on");
      System.out.println("VisCullTest ok");
   }
}
