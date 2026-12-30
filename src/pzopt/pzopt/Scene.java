package pzopt;

import zombie.GameTime;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.iso.weather.ClimateManager;

/**
 * Scene conditions for a harness run (the run.sh presets): time of day, weather and the player's
 * torch. Read from the flag file:
 * <ul>
 *   <li>{@code time_of_day=H} — game hour (0-24, fractional ok) forced when the world is up, so the
 *       lighting rebake a jump to night causes is over before the route;</li>
 *   <li>{@code weather=storm|clear} — {@code storm} stops the save's own weather period and
 *       weather generation, then pins the climate overrides a stock STAGE_STORM sets (rain 1.0,
 *       full cloud, wind, dark ambient) every frame, plus a lightning strike next to the player every
 *       {@code thunder_secs} seconds (default 6) so the flash + forced grid-stack recalc is part of
 *       every run at the same instants; {@code clear} stops weather and pins the fair-weather values; with
 *       {@code time_of_day} the light follows that hour (the storm's dimming on top: a rainy night stays night), without it the
 *       light is pinned to daylight as before;</li>
 *   <li>{@code season=spring|summer|autumn|winter} — the world's date moved into that season while it loads
 *       ({@link Season}: erosion's tree / plant sprites, the climate, the sun); winter adds snow on the ground and makes
 *       the {@code weather=} precipitation fall as snow;</li>
 *   <li>{@code fog=heavy|off|0..1} — pins the fog intensity ({@code heavy} = 1.0, the value a stock
 *       BLIZZARD stage without its own roll uses; a storm stage rolls at most 0.5) every frame. On its own it
 *       stops the save's weather period too (every WeatherPeriod stage re-pins fog to 0) but leaves the other
 *       climate values to the save; combined with {@code weather=storm} the stock storm fog tint is pinned as
 *       well, so {@code storm} + {@code fog=heavy} is the heaviest STAGE_STORM the game can roll. Rendered by
 *       {@code ImprovedFog} (options {@code fogQuality} 0/1) or the legacy fog circle + particles (2); the
 *       sandbox {@code MaxFogIntensity} cap is logged, not overridden;</li>
 *   <li>{@code see_all=true} — the native lighting marks every square seen and visible (the spectator view a
 *       dead player had in B41; {@code LightingJNI} override): the never-seen black behind buildings is gone, so a
 *       dense downtown (Louisville preset) is fully drawn. More visible tiles and characters than a normal view;
 *       compare only runs with the same value;</li>
 *   <li>{@code population=N|max} — sandbox zombie population multipliers (ZombieConfig.PopulationMultiplier,
 *       PopulationStartMultiplier and PopulationPeakMultiplier, 0-4, {@code max} = 4) pushed to the native
 *       population manager at world-ready ({@code onConfigReloaded}). Cells the bench save never visited get
 *       their zombies generated with the new multiplier when their chunks first load, so with a far
 *       {@code start=} teleport (Louisville preset) the whole route is populated at that density; already
 *       visited cells keep their saved population;</li>
 *   <li>{@code car_spawn=1..5} — sandbox CarSpawnRate (1 none, 2 very low, 3 low, 4 normal, 5 high) forced at
 *       world-ready, before the {@code start=} teleport: chunks the bench save never visited spawn their parked
 *       cars with it when they first load ({@code IsoChunk.AddVehicles}); the summary counts {@code vehicles_loaded}
 *       (vehicle-spawn rig, 2026-09-23);</li>
 *   <li>{@code zone_stories=1..7} — sandbox ZoneStoryChance (1 never, 7 always) forced at world-ready, before the
 *       {@code start=} teleport: the camps, wrecks and picnics of the zones whose chunks the bench save never visited
 *       (loops=E9, E11, D15: {@code start=9845,6590}, a beach);</li>
 *   <li>{@code zombies=off} — no zombies at all: the population multipliers go to 0 (as {@code population=0})
 *       and every zombie loaded with the save or streamed in later is removed from the world on each tick
 *       (the game's own removeFromWorld + removeFromSquare pair), so a manual walk on a copy of a real save
 *       is not interrupted by grabs;</li>
 *   <li>{@code torch=on|off} — {@code on} puts a lit Base.HandTorch in the player's primary hand
 *       (a cone light that follows the facing, so with {@code turn} it sweeps the lighting grid);
 *       {@code off} makes sure no light item is equipped;</li>
 *   <li>{@code torch_toggle=S} — with {@code torch=on}: the torch switches off and on every S seconds, a console line
 *       ({@code harness: torch toggled on|off epoch_ms=}) per switch (2026-09-29, the flashlight "burn-in image" repro);</li>
 *   <li>{@code visible=true} — the bench player is not made invisible (the harness default, so zombies
 *       ignore the player, is what {@code LightingJNI.playerSet} receives as ghost mode). Not needed for the
 *       torch: the beam draws with the invisible player too (seen live on every night-torch run of
 *       2026-09-20); it only never shows in the {@code --shot-at} captures, which hold the player still for
 *       2 s first;</li>
 *   <li>{@code helicopter=true} — the stock helicopter meta event ({@code IsoWorld.helicopter.setTarget(player)}) at the
 *       route start, moved next to the player at once (stock spawns it 1000 tiles out and it takes ~60 s to arrive),
 *       so it hovers / searches over the route for its 60 s and adds its 500-radius world sound at the stock random
 *       cadence (~every 10 s) from wherever it is, a moving big source. A state line every 5 s;
 *       {@code helicopter=} in pzopt-bench.out with the {@code devWorldSoundTiming} big-sound bucket, which on the
 *       bench route (no vehicles) is exactly the helicopter's calls;</li>
 *   <li>{@code sound=R} — a stock world sound of radius R (volume R, no source) every {@code sound_every}
 *       frames (default 1: what {@code zombie.iso.Alarm.update} does for the ~49 s a house alarm rings, at 600)
 *       from the player's square, or from the square of the first call with {@code sound_fixed=true} (a
 *       ringing alarm sits still; the memo in the FishSchoolManager override only helps a still source).
 *       {@code addSound} is timed on the game thread; {@code sound_parts=true} also times its two public
 *       sub-steps with an extra call each (the fish-scaring walk, the native population scan). A summary line
 *       every 5 s in the console and {@code sound_stats=} in pzopt-bench.out. Rig of 2026-09-22, runs
 *       {@code sound-*}.</li>
 *   <li>{@code house_alarm=D}, {@code car_alarm=D}, {@code sound_probe=true} — the stock house and car alarms placed
 *       next to the route at its start, and the once-a-second census of the sound engine: {@link SoundProbe}.</li>
 * </ul>
 * Unset keys leave the save as it is. Nothing here is written back: runs use the bench save copy.
 */
public final class Scene {
   private static float timeOfDay = -1f;
   private static String weather = "";
   private static float fog = -1f;
   static float wind = -1f; // wind=0..1: the wind intensity pinned (foliage sway runs); -1 = the save's / the weather flag's
   private static float cloud = -1f; // cloud=0..1: with weather=, the cloud intensity it pins (a storm with the sun partly through: 0.8); -1 = the weather's own
   private static float windAngle = 0.7f; // wind_angle=-1..1: the climate's wind angle intensity (its sign is the downwind screen side)
   private static String torch = "";
   private static int fires; // fire=N: N fires lit near the player at the route start (HDR scenes)
   private static int burn; // burn=N: the N zombies nearest the player set on fire at the route start (they take no fire damage and spread none, so they burn the whole run)
   private static boolean headlights;
   /** snow=N parsed (Ground.frameStart calls {@link #pinSnow} at every render start: after the climate update of the frame). */
   public static volatile boolean snowPin;

   /**
    * The snow on the ground at the pinned amount (game thread). The game draws ground snow only in winter or with Core's force
    * snow (FBORenderSnow.SnowGrid.init): outside winter the snow=N flag showed nothing (ground-tracks' snow run, 2026-10-24).
    * Force snow makes the climate set the target to 70 on its climate ticks; pinned again at the render start (after the
    * climate update) the bake never sees that value, so no invalidateAll churn.
    */
   public static void pinSnow() {
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      if (snow < 0 || cell == null) {
         return;
      }
      snowStep();
      if (snow > 0 && !zombie.core.Core.getInstance().isForceSnow()) {
         zombie.core.Core.getInstance().setForceSnow(true);
      }
      if (cell.getSnowTarget() != Math.min(100, snow)) {
         cell.setSnowTarget(Math.min(100, snow));
      }
   }

   /** snow_at=S:N,...: from S seconds after the first pinned frame on the pin is N (snow falling and melting inside a run, 2026-12-23). */
   private static void snowStep() {
      if (snowAt.isEmpty()) {
         return;
      }
      long now = System.nanoTime();
      if (snowAtNs == 0L) {
         snowAtNs = now;
      }
      while (snowAtNext < snowAt.split(",").length) {
         String[] e = snowAt.split(",")[snowAtNext].split(":");
         if ((now - snowAtNs) / 1e9 < Double.parseDouble(e[0].trim())) {
            return;
         }
         snow = Integer.parseInt(e[1].trim());
         snowAtNext++;
         Log.info("harness: snow_at: pinned " + snow + " epoch_ms " + System.currentTimeMillis());
      }
   }

   /** fog_at=S:V,... with fog=: from S seconds after the first pinned frame on the fog is V (fog coming and lifting inside a run, 2026-12-23). */
   private static void fogStep() {
      if (fogAt.isEmpty()) {
         return;
      }
      long now = System.nanoTime();
      if (fogAtNs == 0L) {
         fogAtNs = now;
      }
      String[] steps = fogAt.split(",");
      while (fogAtNext < steps.length) {
         String[] e = steps[fogAtNext].split(":");
         if ((now - fogAtNs) / 1e9 < Double.parseDouble(e[0].trim())) {
            return;
         }
         fog = parseFog(e[1].trim());
         fogAtNext++;
         Log.info("harness: fog_at: pinned " + fog + " epoch_ms " + System.currentTimeMillis());
      }
   }

   private static String fogAt = "";
   private static long fogAtNs;
   private static int fogAtNext;
   private static String snowAt = "";
   private static long snowAtNs;
   private static int snowAtNext;
   private static int snowLogs;
   private static long snowLogNs;
   private static int snow = -1; // snow=0..100: the snow on the ground pinned (IsoCell snow target, the sandbox's snow-on-ground switch on; ground and grass scenes, 2026-10-24)
   private static float puddleMud = -1F; // puddle_mud=V: the puddles' mud pinned (0 = clear puddles, as in a shower's first minutes; rain raises it to muddy)
   private static float puddles = -1F; // puddles=V: wet ground and puddle size pinned to V (0..1) through the puddles' admin overrides (HDR glint scenes) // headlights=on: the player's vehicle keeps its headlights on (HDR night drives)
   private static String lights = ""; // lights=on: grid power on and every light switch within 50 tiles on (HDR scenes); lights=nogrid: the switches on, the grid off (a generator's house only)
   private static boolean visible;
   private static float thunderSecs = 6f;
   private static float population = -1f;
   private static int carSpawn = -1;
   private static int zoneStories = -1; // zone_stories=
   private static boolean zombiesOff;
   private static int zombiesRemoved;
   private static volatile boolean seeAll;
   private static long lastThunderNs;
   private static int thunderCount;
   private static InventoryItem torchItem;
   private static long lastTorchLogNs;
   private static long torchToggleNs; // torch_toggle=S: the torch switches off / on every S seconds (0 = never)
   private static long lastToggleNs;
   private static int carLightsWaits;
   private static long carLightsToggleNs; // headlights_toggle=S (with exit_car=true): the left car's headlights off / on every S seconds
   private static long lastCarLightsNs;
   /** headlights_toggle: why a car's lights may stay dark (the battery, the light parts as the game's updateLights reads them). */
   static String carLights(zombie.vehicles.BaseVehicle v) {
      StringBuilder sb = new StringBuilder(" | ").append(v.getScriptName()).append(" battery=").append(v.getBatteryCharge()).append(" canEmit=").append(v.getHeadlightCanEmmitLight())
         .append(" engine=").append(v.isEngineRunning()).append(" lights=").append(v.getLightCount());
      for (String id : new String[] {"Battery", "HeadlightLeft", "HeadlightRight", "HeadlightRearLeft", "HeadlightRearRight"}) {
         zombie.vehicles.VehiclePart part = v.getPartById(id);
         sb.append(' ').append(id).append('=').append(part == null ? "none" : part.getInventoryItem() == null ? "missing" : "cond" + part.getCondition());
      }
      return sb.toString();
   }
   static zombie.vehicles.BaseVehicle leftCar; // exit_car=true: the car the player was seated in (Harness, before the start teleport)
   private static java.lang.reflect.Field jniActiveTorches;
   // sound=R: a world sound of radius R (volume R) at the player's square every sound_every frames (default 1,
   // the stock house-alarm pattern: Alarm.update() adds a 600-radius sound each frame for ~49 s), timed per call;
   // sound_parts=true also times the two public sub-steps on their own (extra calls, only for the breakdown)
   private static int soundRadius;
   private static int soundEvery = 1;
   private static boolean soundParts;
   private static boolean soundFixed;
   private static boolean helicopter;
   private static long lastHeliLogNs; // sound_fixed=true: every call from the square of the first one (a house alarm), not the moving player
   private static int soundX = Integer.MIN_VALUE, soundY;
   private static long soundFrames, soundCalls, soundTotalNs, soundMaxNs, soundFishNs, soundPopNs, soundFishMaxNs, soundPopMaxNs, lastSoundLogNs;

   private Scene() {
   }

   /** burn=N sets N zombies on fire. The horde showcase reads the same flag as true | false (its own ignition): those mean 0 here. */
   static int parseBurn(String v) {
      String s = v.trim();
      return s.isEmpty() || "false".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) ? 0 : Integer.parseInt(s);
   }

   /** Read the flags once (called at world-ready) and apply them to the player and the climate. */
   static void apply(IsoPlayer p) {
      timeOfDay = Float.parseFloat(HarnessFlags.get("time_of_day", "-1"));
      weather = HarnessFlags.get("weather", "").trim().toLowerCase(java.util.Locale.ROOT);
      fog = parseFog(HarnessFlags.get("fog", ""));
      wind = Float.parseFloat(HarnessFlags.get("wind", "-1").trim());
      windAngle = Float.parseFloat(HarnessFlags.get("wind_angle", "0.7").trim());
      cloud = Float.parseFloat(HarnessFlags.get("cloud", "-1").trim());
      fogTintDark = "dark".equalsIgnoreCase(HarnessFlags.get("fog_tint", "").trim());
      hideUi = Boolean.parseBoolean(HarnessFlags.get("hide_ui", "false").trim());
      torch = HarnessFlags.get("torch", "").trim().toLowerCase(java.util.Locale.ROOT);
      torchToggleNs = (long)(Float.parseFloat(HarnessFlags.get("torch_toggle", "0").trim()) * 1e9);
      carLightsToggleNs = (long)(Float.parseFloat(HarnessFlags.get("headlights_toggle", "0").trim()) * 1e9);
      thunderSecs = Float.parseFloat(HarnessFlags.get("thunder_secs", "6"));
      visible = Boolean.parseBoolean(HarnessFlags.get("visible", "false"));
      population = parsePopulation(HarnessFlags.get("population", ""));
      carSpawn = Integer.parseInt(HarnessFlags.get("car_spawn", "-1").trim());
      zoneStories = Integer.parseInt(HarnessFlags.get("zone_stories", "-1").trim());
      zombiesOff = "off".equalsIgnoreCase(HarnessFlags.get("zombies", "").trim());
      if (zombiesOff && population < 0f) {
         population = 0f;
      }
      seeAll = Boolean.parseBoolean(HarnessFlags.get("see_all", "false"));
      soundRadius = Integer.parseInt(HarnessFlags.get("sound", "0").trim());
      soundEvery = Math.max(1, Integer.parseInt(HarnessFlags.get("sound_every", "1").trim()));
      soundParts = Boolean.parseBoolean(HarnessFlags.get("sound_parts", "false"));
      soundFixed = Boolean.parseBoolean(HarnessFlags.get("sound_fixed", "false"));
      helicopter = Boolean.parseBoolean(HarnessFlags.get("helicopter", "false"));
      fires = Integer.parseInt(HarnessFlags.get("fire", "0").trim());
      burn = parseBurn(HarnessFlags.get("burn", "0"));
      lights = HarnessFlags.get("lights", "").trim().toLowerCase(java.util.Locale.ROOT);
      headlights = "on".equalsIgnoreCase(HarnessFlags.get("headlights", "").trim());
      puddles = Float.parseFloat(HarnessFlags.get("puddles", "-1").trim());
      puddleMud = Float.parseFloat(HarnessFlags.get("puddle_mud", "-1").trim());
      snow = Integer.parseInt(HarnessFlags.get("snow", "-1").trim());
      snowAt = HarnessFlags.get("snow_at", "").trim();
      fogAt = HarnessFlags.get("fog_at", "").trim();
      snowPin = snow >= 0;
      Showcase.apply(); // showcase=horde
      RoomLightRig.init(); // room_light=auto (PR #26 HDR rig)
      Showcase.worldReady(p); // showcase=horde: god mode, unseen, power off, the area cleared until the scene starts
      Explore.worldReady(p); // explore=restaurant: the walk through the nearest restaurant
      TreeWalk.worldReady(p); // explore=trees: from tree to tree, circling and watching each
      LightWalk.worldReady(p); // explore=lights: out of the car, round it, from lamp to lamp (floating light orbs report)
      SoundProbe.apply(); // house_alarm / car_alarm / sound_probe
      if (soundRadius > 0) {
         Log.info("harness: sound=" + soundRadius + " every " + soundEvery + " frame(s) from the player's square, hearing="
               + zombie.SandboxOptions.instance.lore.hearing.getValue() + " (1=pinpoint x3, 2=normal x1, 3=poor x0.45)" + (soundParts ? ", parts timed" : "") + (soundFixed ? ", fixed square" : ""));
      }
      Season.tick(); // season=winter: snow from world-ready, before the settle (the climate's first update had cleared it)
      if (!requested()) {
         return;
      }
      if (seeAll) {
         Log.info("harness: see_all: every square is marked seen and visible by the native lighting (LightingJNI override)");
      }
      if (population >= 0f) {
         // before any chunk of the route loads (Harness teleports to start= right after this): the native
         // popman reads these at chunk-add time for cells without saved population data
         zombie.SandboxOptions.ZombieConfig cfg = zombie.SandboxOptions.instance.zombieConfig;
         cfg.populationMultiplier.setValue(population);
         cfg.populationStartMultiplier.setValue(population);
         cfg.populationPeakMultiplier.setValue(population);
         zombie.popman.ZombiePopulationManager.instance.onConfigReloaded();
         float past = Float.parseFloat(HarnessFlags.get("population_x", "0").trim()); // population_x=N (with population=max): past the sandbox limit of 4, to find the largest crowd the game can load
         if (past > 0f) {
            zombie.popman.ZombiePopulationManager.pzoptPopulation(past);
         }
         Log.info("harness: zombie population multipliers forced to " + (past > 0f ? past : population) + " (start/peak too); zombies loaded now: " + zombiesLoaded());
      }
      if (carSpawn > 0) {
         zombie.SandboxOptions.instance.carSpawnRate.setValue(carSpawn); // read per chunk in IsoChunk.AddVehicles
         Log.info("harness: car spawn rate forced to " + carSpawn + " (1 none .. 5 high)");
      }
      if (zoneStories > 0) {
         zombie.SandboxOptions.instance.zoneStoryChance.setValue(zoneStories); // read per zone when its first chunk loads
         Log.info("harness: zone story chance forced to " + zoneStories + " (1 never .. 7 always)");
      }
      if (zombiesOff) {
         removeZombies();
         Log.info("harness: zombies=off: " + zombiesRemoved + " zombies removed at world-ready; any that stream in later are removed too");
      }
      if (visible) {
         p.getCheats().set(zombie.characters.CheatType.INVISIBLE, false); // 42.23: setInvisible(b, forced) is gone, the cheat set directly (no role check) as the forced call did // ghost mode off for the native lighting (opt-in; zombies then react to the player)
         Log.info("harness: player visible (ghost mode off; god mode " + p.isGodMod() + ")");
      }
      if (timeOfDay >= 0f) {
         GameTime gt = GameTime.getInstance();
         float h = timeOfDay % 24f;
         gt.setLastTimeOfDay(h);
         gt.setTimeOfDay(h);
         // the cached day info (dawn/dusk) is per date, which does not change; night strength is recomputed
         // from the hour on every climate tick. (forceDayInfoUpdate() here NPEs: currentDay is still null before
         // the first climate tick, preset-night-torch-1.)
         Log.info("harness: time of day forced to " + h + " h");
      }
      if (!weather.isEmpty()) {
         ClimateManager cm = ClimateManager.getInstance();
         if ("storm".equals(weather) || "clear".equals(weather) || "rain".equals(weather) || "nightrain".equals(weather)) {
            cm.stopWeatherAndThunder();          // the save's own weather period would fight the overrides
            cm.setEnabledWeatherGeneration(false); // ... and no new one may start mid-route
            assertWeather(cm);
            Log.info("harness: weather forced to " + weather + ("storm".equals(weather) ? ", lightning every " + thunderSecs + " s" : ""));
         } else {
            Log.warn("harness: unknown weather '" + weather + "' (storm|rain|clear); leaving the save's weather");
            weather = "";
         }
      }
      if (fog >= 0f) {
         ClimateManager cm = ClimateManager.getInstance();
         if (weather.isEmpty()) {
            // a running weather period re-pins FOG_INTENSITY to 0 on every stage but STORM/BLIZZARD, so the
            // fog flag alone still has to stop it; the other climate values stay the save's own
            cm.stopWeatherAndThunder();
            cm.setEnabledWeatherGeneration(false);
         }
         assertFog(cm);
         int maxFog = zombie.SandboxOptions.instance.maxFogIntensity.getValue();
         int fogCycle = zombie.SandboxOptions.instance.fogCycle.getValue();
         Log.info("harness: fog forced to " + fog + (fog > 0f && "storm".equals(weather) ? " with the storm tint" : "")
               + "; fogQuality=" + zombie.core.PerformanceSettings.fogQuality + " (0/1 ImprovedFog, 2 legacy circle)"
               + ", sandbox MaxFogIntensity=" + maxFog + " FogCycle=" + fogCycle);
         if (maxFog != 1) {
            Log.warn("harness: sandbox MaxFogIntensity=" + maxFog + " caps the rendered fog (1 = uncapped, 2 = 0.75, 3 = 0.5, 4 = none)");
         }
         if (fogCycle > 1) {
            Log.warn("harness: sandbox FogCycle=" + fogCycle + " drives its own fog override; the pinned value may not hold");
         }
      }
      if (wind >= 0f) {
         ClimateManager cm = ClimateManager.getInstance();
         if (weather.isEmpty()) {
            cm.stopWeatherAndThunder(); // a weather period pins its own wind
            cm.setEnabledWeatherGeneration(false);
         }
         assertWind(cm);
         Log.info("harness: wind forced to " + wind + " (angle intensity " + windAngle + ")");
      }
      if ("on".equals(torch) || "off".equals(torch)) {
         // strip every light the character already carries: the bench save's pistol has an always-on weapon light
         // (setActivated(false) does nothing for it) and getActiveLightItem prefers the secondary hand, so torch=off
         // would still leave a player light
         java.util.ArrayList<InventoryItem> lights = p.getActiveLightItems(new java.util.ArrayList<>());
         for (InventoryItem lit : lights) {
            lit.setActivated(false);
            if (lit.isEmittingLight()) {
               if (p.getPrimaryHandItem() == lit) p.setPrimaryHandItem(null);
               if (p.getSecondaryHandItem() == lit) p.setSecondaryHandItem(null);
               p.removeAttachedItem(lit);
               Log.info("harness: unequipped always-on light " + lit.getFullType());
            } else {
               Log.info("harness: deactivated light " + lit.getFullType());
            }
         }
      }
      if ("on".equals(torch)) {
         try {
            // torch_item=<full type> (default Base.HandTorch), torch_slot=primary|secondary|<attached location, e.g. "Webbing
            // Right Walkie">, torch_part=<weapon part full type> (a weapon light: torch_item=Base.Pistol torch_part=Base.GunLight)
            // (2026-10-03, the torchSource rig: every kind of carried light)
            String[] types = HarnessFlags.get("torch_item", "Base.HandTorch").split("[;/]");
            String[] slots = HarnessFlags.get("torch_slot", "primary").split("[;/]");
            String[] parts = HarnessFlags.get("torch_part", "").split("[;/]", -1);
            for (int ti = 0; ti < types.length; ti++) {
               String type = types[ti].trim();
               String slot = ti < slots.length ? slots[ti].trim().replace('_', ' ') : "primary"; // Webbing_Right_Walkie = "Webbing Right Walkie"
               String part = ti < parts.length ? parts[ti].trim() : "";
               InventoryItem it = p.getInventory().AddItem(type);
               if (it == null) {
                  Log.warn("harness: could not create " + type);
                  continue;
               }
               if (ti == 0) {
                  torchItem = it;
               }
               if (!part.isEmpty() && it instanceof zombie.inventory.types.HandWeapon w) {
                  InventoryItem pi = zombie.inventory.InventoryItemFactory.CreateItem(part);
                  if (pi instanceof zombie.inventory.types.WeaponPart wp) {
                     w.attachWeaponPart(p, wp);
                  } else {
                     Log.warn("harness: torch_part " + part + " is not a weapon part");
                  }
               }
               if (slot.equalsIgnoreCase("primary")) {
                  p.setPrimaryHandItem(it);
               } else if (slot.equalsIgnoreCase("secondary")) {
                  p.setSecondaryHandItem(it);
               } else if (slot.equalsIgnoreCase("both")) {
                  p.setPrimaryHandItem(it);
                  p.setSecondaryHandItem(it);
               } else {
                  p.setAttachedItem(slot, it);
               }
               it.setActivated(true);
               Log.info("harness: torch on (" + type + " in " + slot + (part.isEmpty() ? "" : " with " + part) + ", strength " + it.getLightStrength() + ", distance " + it.getLightDistance()
                     + ", cone " + it.isTorchCone() + ", emitting " + it.isEmittingLight() + "); player torch strength "
                     + p.getTorchStrength() + " distance " + p.getLightDistance() + " cone " + p.isTorchCone());
            }
            p.resetEquippedHandsModels();
         } catch (Exception e) {
            Log.warn("harness: torch on failed: " + e);
         }
      } else if ("off".equals(torch)) {
         Log.info("harness: torch off; player torch strength " + p.getTorchStrength() + " (active light item " + (p.getActiveLightItem() == null ? "none" : p.getActiveLightItem().getFullType()) + ")");
      } else if (!torch.isEmpty()) {
         Log.warn("harness: unknown torch '" + torch + "' (on|off)");
         torch = "";
      }
   }

   private static int crowd = -1;
   private static long crowdAtNs;

   /**
    * crowd=N (2026-09-25, the sun shadow rig): N zombies spawned once, 3 s after the first tick, on dry outdoor squares
    * 4-14 squares around the player (who is a ghost in bench runs: they stand and wander, a steady crowd on screen);
    * crowd_min= / crowd_max= change the ring, crowd_ahead=D keeps it within D degrees of the player's facing (2026-09-27:
    * zombies right in front of a torch, crowd_min=2 crowd_max=5 crowd_ahead=30).
    */
   private static void crowdTick(IsoPlayer p, long nowNs) {
      if (crowd < 0) {
         crowd = Integer.parseInt(HarnessFlags.get("crowd", "0").trim());
         crowdAtNs = nowNs + 3_000_000_000L;
      }
      if (crowdWalkNs > 0L && !CROWD.isEmpty() && nowNs >= crowdWalkAtNs) {
         crowdWalk(nowNs);
      }
      if (crowdHair == 0 && !CROWD.isEmpty() && nowNs > crowdAtNs + 2_000_000_000L) { // (the game dresses them on their first updates)
         crowdHair = 1;
         CROWD.forEach(Scene::crowdHair);
      }
      if (crowd <= 0 || nowNs < crowdAtNs) {
         return;
      }
      int want = crowd;
      crowd = 0;
      // the crowd must not end the run: cs-shade1 / cs-shade2 (2026-09-25) died to it on foot (setGodMod and the cheat flag
      // leave the player mortal outside debug mode); the zombies are made useless below
      p.getCheats().set(zombie.characters.CheatType.GOD_MODE, true);
      p.getCheats().set(zombie.characters.CheatType.INVISIBLE, true); // 42.23: setInvisible(b, forced) is gone, the cheat set directly (no role check) as the forced call did
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      java.util.ArrayList<zombie.iso.IsoGridSquare> ground = new java.util.ArrayList<>();
      int px = (int)Math.floor(p.getX()), py = (int)Math.floor(p.getY());
      int rMin = Integer.parseInt(HarnessFlags.get("crowd_min", "4").trim()), rMax = Integer.parseInt(HarnessFlags.get("crowd_max", "14").trim());
      double ahead = Math.cos(Math.toRadians(Double.parseDouble(HarnessFlags.get("crowd_ahead", "180").trim())));
      zombie.iso.Vector2 fwd = p.getForwardDirection();
      for (int y = py - rMax; y <= py + rMax; y++) {
         for (int x = px - rMax; x <= px + rMax; x++) {
            int d2 = (x - px) * (x - px) + (y - py) * (y - py);
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, 0);
            double cosA = d2 == 0 ? 1.0 : ((x + 0.5 - p.getX()) * fwd.x + (y + 0.5 - p.getY()) * fwd.y) / Math.sqrt(d2) / Math.max(1e-4, fwd.getLength());
            if (d2 >= rMin * rMin && d2 <= rMax * rMax && cosA >= ahead && sq != null && sq.isOutside() && sq.isFree(false) && !sq.isWaterSquare()) {
               ground.add(sq);
            }
         }
      }
      java.util.Collections.shuffle(ground, new java.util.Random(42));
      int spawned = 0;
      for (int i = 0; i < ground.size() && spawned < want; i++) {
         zombie.iso.IsoGridSquare sq = ground.get(i);
         java.util.ArrayList<zombie.characters.IsoZombie> list = zombie.Lua.LuaManager.GlobalObject.addZombiesInOutfit(sq.x, sq.y, 0, 1, null, 50);
         if (list != null) {
            for (zombie.characters.IsoZombie z : list) {
               z.setUseless(true); // never targets anyone (IsoZombie spotted / RespondToSound): stands and idles, still animated
               CROWD.add(z);
            }
            spawned += list.size();
         }
      }
      Log.info("harness: crowd: " + spawned + " zombies spawned around " + px + "," + py + " (" + ground.size() + " outdoor squares)");
      double walkS = Double.parseDouble(HarnessFlags.get("crowd_walk", "0").trim());
      if (walkS > 0.0) {
         crowdWalkNs = (long)(walkS * 1e9);
         crowdWalkAtNs = nowNs;
         crowdX = px;
         crowdY = py;
         crowdRMin = rMin;
         crowdRMax = rMax;
      }
   }

   /** crowd_hair=f:F_TTRP_Jinx,m:M_Mitsuru (2026-12-23, realHairMods): the crowd wears these styles in turn, each zombie the next of its sex. */
   private static void crowdHair(zombie.characters.IsoZombie z) {
      String[] all = HarnessFlags.get("crowd_hair", "").trim().split("[, ]+");
      String sex = z.isFemale() ? "f:" : "m:";
      for (int i = 0; i < all.length && !all[0].isEmpty(); i++) {
         String k = all[(crowdHair + i) % all.length];
         if (k.startsWith(sex)) {
            crowdHair = (crowdHair + i) % all.length + 1;
            z.getHumanVisual().setHairModel(k.substring(2));
            z.resetModelNextFrame();
            return;
         }
      }
   }

   private static int crowdHair;

   // crowd_walk=S (2026-10-24, the ground tracks' stamping cost with a horde that walks): every S seconds each crowd zombie
   // paths to a new random outdoor point of the crowd's ring (they stay useless: they walk, never target the ghost player)
   private static final java.util.ArrayList<zombie.characters.IsoZombie> CROWD = new java.util.ArrayList<>();
   private static long crowdWalkNs, crowdWalkAtNs;
   private static int crowdX, crowdY, crowdRMin, crowdRMax, crowdWalks;
   private static final java.util.Random CROWD_RNG = new java.util.Random(7);

   private static void crowdWalk(long nowNs) {
      crowdWalkAtNs = nowNs + crowdWalkNs;
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int moved = 0;
      for (zombie.characters.IsoZombie z : CROWD) {
         if (z == null || z.isDead() || z.getCurrentSquare() == null) {
            continue;
         }
         for (int tries = 0; tries < 8; tries++) {
            double a = CROWD_RNG.nextDouble() * Math.PI * 2.0, r = crowdRMin + CROWD_RNG.nextDouble() * (crowdRMax - crowdRMin);
            int tx = crowdX + (int)Math.round(Math.cos(a) * r), ty = crowdY + (int)Math.round(Math.sin(a) * r);
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(tx, ty, 0);
            if (sq != null && sq.isOutside() && sq.isFree(false) && !sq.isWaterSquare()) {
               z.pathToLocation(tx, ty, 0);
               moved++;
               break;
            }
         }
      }
      if (crowdWalks++ < 3) {
         Log.info("harness: crowd walk: " + moved + " of " + CROWD.size() + " zombies given a new point");
      }
   }

   private static final String[][] PLANT = {{"e_riverbirchJUMBOXL_1_0", "e_riverbirchJUMBOXL_1_4"}, {"e_dogwoodJUMBO_1_0", "e_dogwoodJUMBO_1_8"}};

   /**
    * plant_trees=N (2026-09-27, the detailed shadow rig): N trees (river birch XL and dogwood JUMBO with their summer
    * foliage) planted at the route start on bare outdoor squares (a floor and nothing else) 5-14 squares from the player,
    * at least 4 squares apart: trees on open pavement, where their sun shadows can be judged.
    */
   private static void plantTrees(IsoPlayer p, int want) {
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int px = (int)Math.floor(p.getX()), py = (int)Math.floor(p.getY());
      java.util.ArrayList<int[]> planted = new java.util.ArrayList<>();
      StringBuilder where = new StringBuilder();
      for (int r = 5; r <= 14 && planted.size() < want; r++) {
         for (int y = py - r; y <= py + r && planted.size() < want; y++) {
            for (int x = px - r; x <= px + r && planted.size() < want; x++) {
               if (Math.max(Math.abs(x - px), Math.abs(y - py)) != r) {
                  continue;
               }
               zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, 0);
               if (sq == null || !sq.isOutside() || sq.getObjects().size() > 1 || sq.getFloor() == null || sq.isWaterSquare() || !sq.isFree(false)) {
                  continue;
               }
               boolean spaced = true;
               for (int[] q : planted) {
                  if (Math.abs(q[0] - x) < 4 && Math.abs(q[1] - y) < 4) {
                     spaced = false;
                  }
               }
               if (!spaced) {
                  continue;
               }
               String[] kind = PLANT[planted.size() % PLANT.length];
               try {
                  zombie.iso.objects.IsoTree tree = new zombie.iso.objects.IsoTree(sq, kind[0]);
                  zombie.iso.sprite.IsoSprite leaves = zombie.iso.sprite.IsoSpriteManager.instance.getSprite(kind[1]);
                  if (leaves != null) {
                     if (tree.attachedAnimSprite == null) {
                        tree.attachedAnimSprite = new java.util.ArrayList<>();
                     }
                     tree.attachedAnimSprite.add(zombie.iso.sprite.IsoSpriteInstance.get(leaves));
                  }
                  sq.AddTileObject(tree);
                  planted.add(new int[] {x, y});
                  where.append(' ').append(kind[0]).append('@').append(x).append(',').append(y);
               } catch (Throwable t) {
                  Log.warn("harness: plant_trees: " + t);
                  return;
               }
            }
         }
      }
      Log.info("harness: plant_trees: " + planted.size() + " planted:" + where);
   }

   private static int animals = -1;
   private static String animalType; // null: mixed kinds (ANIMAL_TYPES)
   private static long animalsAtNs;
   private static final String[] ANIMAL_TYPES = {"cow", "ewe", "sow", "hen", "doe", "bull", "ram", "boar", "cockerel", "buck", "turkeyhen", "rabdoe"};

   /**
    * animals=N[:type] (2026-09-27): N animals spawned once, 3 s after the first tick, on free outdoor squares around the
    * player. With a type (the animal line-of-sight rig of the game-thread offload pass): that type (default breed random),
    * 4-20 squares out; without (the detailed shadow rig): farm and wild animals of mixed kinds (cows, sheep, pigs, chickens,
    * deer, turkeys, rabbits: every skeleton the shadow passes meet), 3-12 squares out. animals_noflee=true (loop pass, B375):
    * the spawned kinds no longer flee zombies (pzopt.LoopRigs logs the count).
    */
   private static void animalsTick(IsoPlayer p, long nowNs) {
      if (animals < 0) {
         String v = HarnessFlags.get("animals", "0").trim();
         int c = v.indexOf(':');
         if (c > 0) {
            animalType = v.substring(c + 1);
            v = v.substring(0, c);
         }
         animals = Integer.parseInt(v);
         animalsAtNs = nowNs + 3_000_000_000L;
      }
      if (animals <= 0 || nowNs < animalsAtNs) {
         return;
      }
      int want = animals;
      animals = 0;
      zombie.characters.animals.AnimalDefinitions def = animalType == null ? null : zombie.characters.animals.AnimalDefinitions.getDef(animalType);
      if (animalType != null && def == null) {
         Log.warn("harness: animals: no animal type " + animalType);
         return;
      }
      int rMin = animalType == null ? 3 : 4, rMax = animalType == null ? 12 : 20;
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      java.util.ArrayList<zombie.iso.IsoGridSquare> ground = new java.util.ArrayList<>();
      int px = (int)Math.floor(p.getX()), py = (int)Math.floor(p.getY());
      for (int y = py - rMax; y <= py + rMax; y++) {
         for (int x = px - rMax; x <= px + rMax; x++) {
            int d2 = (x - px) * (x - px) + (y - py) * (y - py);
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, 0);
            if (d2 >= rMin * rMin && d2 <= rMax * rMax && sq != null && sq.isOutside() && sq.isFree(false) && !sq.isWaterSquare()) {
               ground.add(sq);
            }
         }
      }
      java.util.Collections.shuffle(ground, new java.util.Random(7));
      int spawned = 0;
      StringBuilder kinds = new StringBuilder();
      for (int i = 0; i < ground.size() && spawned < want; i++) {
         zombie.iso.IsoGridSquare sq = ground.get(i);
         if (def != null) {
            zombie.characters.animals.IsoAnimal a = new zombie.characters.animals.IsoAnimal(cell, sq.x, sq.y, 0, animalType, def.getRandomBreed());
            a.addToWorld();
            spawned++;
            continue;
         }
         String type = ANIMAL_TYPES[spawned % ANIMAL_TYPES.length];
         try {
            zombie.characters.animals.AnimalDefinitions d = zombie.characters.animals.AnimalDefinitions.getDef(type);
            if (d == null || d.getBreeds() == null || d.getBreeds().isEmpty()) {
               continue;
            }
            zombie.characters.animals.IsoAnimal a = new zombie.characters.animals.IsoAnimal(cell, sq.x, sq.y, 0, type, d.getBreeds().get(0));
            a.addToWorld();
            spawned++;
            kinds.append(' ').append(type);
         } catch (Throwable t) {
            Log.warn("harness: animals: " + type + " failed: " + t);
            want--;
         }
      }
      Log.info("harness: animals: " + spawned + " " + (animalType == null ? "mixed:" + kinds : animalType) + " spawned around " + px + "," + py + " (" + ground.size() + " outdoor squares)");
      if ("true".equalsIgnoreCase(HarnessFlags.get("animals_noflee", "").trim())) {
         // loop pass rig (B375): no vanilla definition sets fleeZombies=false, so the item's path needs the spawned kinds told so
         StringBuilder set = new StringBuilder();
         for (String type : animalType != null ? new String[]{animalType} : ANIMAL_TYPES) {
            zombie.characters.animals.AnimalDefinitions d = zombie.characters.animals.AnimalDefinitions.getDef(type);
            if (d != null && d.fleeZombies) {
               d.fleeZombies = false;
               set.append(' ').append(type);
            }
         }
         Log.info("harness: animals_noflee=true: set not to flee zombies:" + set);
      }
   }

   /** Per-frame upkeep while the run is live: keep the overrides pinned and fire the scheduled lightning. */
   // hide_ui=true (2026-10-07, the Workshop cards): the game's own hide-all-UI state held every tick (clock bar, car dashboard)
   private static boolean hideUi;

   static void tick(IsoPlayer p, long nowNs) {
      if (snow >= 0 && zombie.iso.IsoWorld.instance.currentCell != null) {
         if (!zombie.SandboxOptions.instance.enableSnowOnGround.getValue()) {
            zombie.SandboxOptions.instance.enableSnowOnGround.setValue(true);
            Log.info("harness: snow on the ground pinned to " + snow + " (sandbox snow on ground switched on)");
         }
         pinSnow();
         if (snowLogs < 3 && nowNs - snowLogNs > 2_000_000_000L) {
            snowLogNs = nowNs; // (2026-10-24: a snow=100 run showed no snow; what the game holds)
            snowLogs++;
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            Log.info("harness: snow target " + zombie.iso.IsoWorld.instance.currentCell.getSnowTarget() + " (sandbox snow on ground "
               + zombie.SandboxOptions.instance.enableSnowOnGround.getValue() + ", climate snow " + (cm == null ? -1F : cm.getSnowFracNow())
               + ", force snow " + zombie.core.Core.getInstance().isForceSnow() + ", debug snow " + zombie.debug.DebugOptions.instance.weather.snow.getValue()
               + ", snow anywhere " + zombie.iso.fboRenderChunk.FBORenderSnow.getInstance().isSnowAnywhere() + ")");
         }
      }
      Season.tick(); // season=winter: the snow on the ground stays pinned
      weatherAt();
      if (hideUi) {
         // what the hide-UI key does (ISUIHandler.setVisibleAllUI): every visible element hidden (the clock, the car's
         // dashboard: Lua UI the Java switch alone leaves on), then the switch; every tick (entering a car shows the dashboard)
         java.util.ArrayList<zombie.ui.UIElementInterface> ui = zombie.ui.UIManager.getUI();
         for (int i = 0; i < ui.size(); i++) {
            zombie.ui.UIElementInterface e = ui.get(i);
            if (e instanceof zombie.ui.UIElement el && Boolean.TRUE.equals(el.isVisible())) {
               el.setVisible(false);
            } else if (e instanceof zombie.ui.AtomUI a && Boolean.TRUE.equals(a.isVisible())) {
               a.setVisible(false);
            }
         }
         zombie.ui.UIManager.setVisibleAllUI(false);
      }
      if (headlights && p.getVehicle() != null && p.getVehicle().hasHeadlights() && !p.getVehicle().getHeadlightsOn()) {
         p.getVehicle().setHeadlightsOn(true);
         Log.info("harness: headlights on (" + p.getVehicle().getScriptName() + "), battery " + p.getVehicle().getBatteryCharge()
               + ", can emit light " + p.getVehicle().getHeadlightCanEmmitLight());
      }
      keepWornItems(p); // the bench player keeps their glasses (screen blur otherwise; see pinWornItems)
      Showcase.tick(p, nowNs); // showcase=horde: aim, fire, keep the lights on
      Explore.tick(p, nowNs); // explore=restaurant: walk, look around
      TreeWalk.tick(p, nowNs); // explore=trees: walk, circle, watch; the trees' screen rectangles
      LightWalk.tick(p, nowNs); // explore=lights: walk, circle, watch; the lights' screen positions
      RoomLightRig.tick(p, nowNs); // room_light=auto: the room light off / on timeline
      ManyPathsRig.tick(p, nowNs); // path_many=N: the nearest of N places, asked again and again
      ThumpRig.tick(p, nowNs); // thump=N: zombies thumping a door off-screen (the thump-burst repro)
      CarGlassRig.tick(p, nowNs); // car_rig=N: a ring of parked cars around the player (the car glass rig)
      GateRig.tick(p, nowNs); // gate=auto|place: the double gate toggled / everything re-baked in turn
      LiquidRig.tick(p, nowNs); // liquid_rig=blood: the same wounds at a wall, once per variant
      GlassRig.tick(p, nowNs); // glass_rig=show|cost: house windows broken by different causes (glassShatter)
      DoorRig.tick(p, nowNs); // find=sundoor: the sunlit door toggled open / closed
      SoundFixRig.tick(p, nowNs); // sound_fix=true: a radio left behind, a door to the right, full panic (the fixes of the stock sound bugs)
      CarSiege.tick(p, nowNs); // siege=N: zombies around the player's parked car (the "crowd the car, never attack" repro)
      BrawlRig.tick(p, nowNs); // brawl=N: hostile zombies round a visible player (the zombie behaviour check, 2026-10-13)
      MeleeRig.tick(p, nowNs); // melee=N: the player swings a melee weapon at standing zombies (the phasing repro, 2026-10-18)
      RunOverRig.tick(p, nowNs); // run_over=x,gap,groups: the car through groups of standing zombies (2026-12-17)
      ExplosionRig.tick(p, nowNs); // explosion=zombies,rounds: a pipe bomb in a crowd (the ragdoll comparison, 2026-12-17)
      RagdollRig.tick(p, nowNs); // ragdoll_rig=N: rows of zombies shot on fixed body parts (the ragdoll comparison, 2026-12-17)
      RagdollTouch.tick(p, nowNs); // ragdoll_touch=N: when a ragdolling zombie can be hit and looted (2026-12-17)
      RagdollMeleeWalk.tick(p, nowNs); // ragdoll_melee_walk=singles|groups: the player walks to standing zombies and swings (2026-12-17)
      RagdollMeleeRig.tick(p, nowNs); // ragdoll_melee=N: rounds of zombies knocked down and killed by blows of four weapons (2026-12-17)
      RagdollStairsRig.tick(p, nowNs); // ragdoll_stairs=N: zombies shot, struck dead and knocked down on three flights of stairs (2026-12-17)
      AimRig.tick(p, nowNs); // aim_rig=<px/s>: a gun held up while the pointer sweeps the screen (the cursor under simRateHz, 2026-12-19)
      HairRig.tick(p, nowNs); // hair_rig=m:Messy,...: one look after the other, the game's hair and realHair's (2026-12-22)
      LimbRig.tick(p, nowNs); // limb_rig=1,2,4,axe,away: rows of zombies killed on their limbs (ragdollLimbs, 2026-12-17)
      RagdollPileRig.tick(p, nowNs); // ragdoll_pile=N: zombies shot on one spot one after another (ragdollPile, 2026-12-17)
      SnowBodiesRig.tick(p, nowNs); // snow_bodies=N: bodies fall round the player and are taken away (groundTracksBodies, 2026-12-28)
      RagdollDragRig.tick(p, nowNs); // ragdoll_drag=head-back,...: corpses picked up, dragged along a path and laid down (ragdollDrag, 2026-12-17)
      crowdTick(p, nowNs); // crowd=N: a crowd around the player (the capsule shadow rig)
      animalsTick(p, nowNs); // animals=N[:type]: animals around the player (the animal line-of-sight rig; mixed kinds: the detailed shadow rig)
      LoopRigs.tick(p, nowNs); // loop pass rigs: sneak=1, mechanics=1, car_doors=1, sink=1, unexplored=1, animals_noflee=true
      if (zombiesOff && !LiquidBleedRig.begun() && !SnowBodiesRig.active()) { // (liquid_rig=bleed brings its own)
         removeZombies();
      }
      if (soundRadius > 0) {
         fireSound(p, nowNs);
      }
      SoundProbe.tick(p, nowNs);
      if (helicopter && nowNs - lastHeliLogNs >= 5_000_000_000L) {
         lastHeliLogNs = nowNs;
         Log.info("harness: helicopter " + helicopterState());
      }
      if (torchToggleNs > 0 && torchItem != null) {
         if (lastToggleNs == 0) {
            lastToggleNs = nowNs;
         } else if (nowNs - lastToggleNs >= torchToggleNs) {
            lastToggleNs = nowNs;
            torchItem.setActivated(!torchItem.isActivated());
            Log.info("harness: torch toggled " + (torchItem.isActivated() ? "on" : "off") + " epoch_ms=" + System.currentTimeMillis());
         }
      }
      if (carLightsToggleNs > 0 && leftCar == null && p.getVehicle() == null) {
         float best = CarGlassRig.active() ? 144F : 64F; // no seated car recorded (the save had the player out already): the nearest car within 8 squares
         for (zombie.vehicles.BaseVehicle v : zombie.iso.IsoWorld.instance.currentCell.getVehicles()) {
            float dx = v.getX() - p.getX(), dy = v.getY() - p.getY();
            if (dx * dx + dy * dy < best && v.hasHeadlights()) {
               best = dx * dx + dy * dy;
               leftCar = v;
            }
         }
         if (leftCar != null) {
            Log.info("harness: headlights_toggle: nearest car " + leftCar.getScriptName() + " at " + (int)leftCar.getX() + "," + (int)leftCar.getY() + ", headlights " + leftCar.getHeadlightsOn() + carLights(leftCar));
         } else if (!CarGlassRig.active() || (carLightsWaits += 1) > 1200) { // (car_rig=N parks its cars a few seconds in)
            carLightsToggleNs = 0;
            Log.info("harness: headlights_toggle: no car with headlights within 8 squares");
         }
      }
      if (carLightsToggleNs > 0 && leftCar != null) {
         if (lastCarLightsNs == 0) {
            lastCarLightsNs = nowNs;
         } else if (nowNs - lastCarLightsNs >= carLightsToggleNs) {
            lastCarLightsNs = nowNs;
            leftCar.setHeadlightsOn(!leftCar.getHeadlightsOn());
            for (zombie.vehicles.BaseVehicle v : zombie.iso.IsoWorld.instance.currentCell.getVehicles()) { // (car_rig=N: every car of the ring)
               if (CarGlassRig.active() && v != leftCar && v.hasHeadlights() && Math.abs(v.getX() - p.getX()) + Math.abs(v.getY() - p.getY()) < 20F) {
                  v.setHeadlightsOn(leftCar.getHeadlightsOn());
               }
               for (int k = 0; CarGlassRig.active() && k < v.getLightCount(); k++) { // (a parked car nobody has started does not update its parts)
                  v.getLightByIndex(k).setLightActive(v.getHeadlightsOn());
               }
            }
            Log.info("harness: car lights toggled " + (leftCar.getHeadlightsOn() ? "on" : "off") + " epoch_ms=" + System.currentTimeMillis() + carLights(leftCar));
         }
      }
      if (!torch.isEmpty() && nowNs - lastTorchLogNs >= 5_000_000_000L) {
         lastTorchLogNs = nowNs;
         Log.info("harness: torch check: player strength " + p.getTorchStrength() + " dist " + p.getLightDistance() + " cone " + p.isTorchCone()
               + " primary=" + (p.getPrimaryHandItem() == null ? "none" : p.getPrimaryHandItem().getFullType())
               + " activated=" + (torchItem != null && torchItem.isActivated()) + " inInventory=" + (torchItem != null && p.getInventory().contains(torchItem))
               + " jniTorches=" + jniTorchCount() + " invisible=" + p.isInvisible() + " night=" + GameTime.getInstance().getNight()
               + " | square lighting (player, +3, +6 tiles ahead): " + squareLight(p, 0) + " " + squareLight(p, 3) + " " + squareLight(p, 6));
      }
      if (weather.isEmpty() && fog < 0f && wind < 0f) {
         return;
      }
      ClimateManager cm = ClimateManager.getInstance();
      if (!weather.isEmpty()) {
         assertWeather(cm);
      }
      if (wind >= 0f) {
         assertWind(cm);
      }
      if (fog >= 0f) {
         fogStep();
         assertFog(cm);
      }
      if ("storm".equals(weather) && thunderSecs > 0f) {
         if (lastThunderNs == 0L) {
            lastThunderNs = nowNs; // first strike one interval after the route starts, not on frame one
         } else if (nowNs - lastThunderNs >= (long)(thunderSecs * 1e9)) {
            lastThunderNs = nowNs;
            thunderCount++;
            // a strike 60 tiles from the player: inside the 7500-tile lightning range at near-full strength,
            // so ThunderStorm applies the flash (dayLightStrength ramp + dirtyRecalcGridStackTime = 1 for ~100 frames)
            cm.getThunderStorm().triggerThunderEvent((int)p.getX() + 60, (int)p.getY() - 60, true, true, true);
         }
      }
   }

   /** sound=R: one stock addSound call from the player's square, timed; a summary line every 5 s. */
   private static void fireSound(IsoPlayer p, long nowNs) {
      if (soundFrames++ % soundEvery != 0) {
         return;
      }
      int x = (int) p.getX(), y = (int) p.getY();
      if (soundFixed) {
         if (soundX == Integer.MIN_VALUE) {
            soundX = x;
            soundY = y;
         }
         x = soundX;
         y = soundY;
      }
      long t0 = System.nanoTime();
      zombie.WorldSoundManager.WorldSound s = zombie.WorldSoundManager.instance.addSound(null, x, y, 0, soundRadius, soundRadius);
      long dt = System.nanoTime() - t0;
      soundCalls++;
      soundTotalNs += dt;
      if (dt > soundMaxNs) soundMaxNs = dt;
      if (soundParts && s != null) {
         long t1 = System.nanoTime();
         zombie.iso.FishSchoolManager.getInstance().addSoundNoise(x, y, soundRadius / 6); // what WorldSound.init does (single player)
         long fish = System.nanoTime() - t1;
         long t2 = System.nanoTime();
         zombie.popman.ZombiePopulationManager.instance.addWorldSound(s, false); // the native popman scan
         long pop = System.nanoTime() - t2;
         soundFishNs += fish;
         soundPopNs += pop;
         if (fish > soundFishMaxNs) soundFishMaxNs = fish;
         if (pop > soundPopMaxNs) soundPopMaxNs = pop;
      }
      if (nowNs - lastSoundLogNs >= 5_000_000_000L) {
         lastSoundLogNs = nowNs;
         Log.info("harness: sound=" + soundRadius + ": " + soundStats());
      }
   }

   private static String soundStats() {
      if (soundCalls == 0) return "no calls";
      String out = String.format(java.util.Locale.ROOT, "%d calls, addSound mean %.3f ms max %.3f ms", soundCalls, soundTotalNs / 1e6 / soundCalls, soundMaxNs / 1e6);
      if (soundParts) {
         out += String.format(java.util.Locale.ROOT, "; parts: FishSchoolManager.addSoundNoise mean %.3f max %.3f ms, ZombiePopulationManager.addWorldSound mean %.3f max %.3f ms",
               soundFishNs / 1e6 / soundCalls, soundFishMaxNs / 1e6, soundPopNs / 1e6 / soundCalls, soundPopMaxNs / 1e6);
      }
      out += "; world sounds live=" + zombie.WorldSoundManager.instance.soundList.size();
      if (Config.DEV_WORLD_SOUND_TIMING) {
         out += "; sections: " + zombie.WorldSoundManager.pzoptTiming();
      }
      return out;
   }

   /** The JNI lighting of the square n tiles along the player's facing: canSee/darkMulti/target/rgb. */
   private static String squareLight(IsoPlayer p, int ahead) {
      try {
         float fx = p.getForwardDirectionX(), fy = p.getForwardDirectionY();
         zombie.iso.IsoGridSquare sq = p.getCell().getGridSquare((int)(p.getX() + fx * ahead), (int)(p.getY() + fy * ahead), (int)p.getZ());
         if (sq == null) return "null";
         zombie.iso.IsoGridSquare.ILighting l = sq.lighting[p.getIndex()];
         if (l == null) return "nolighting";
         return String.format(java.util.Locale.ROOT, "[see=%b dark=%.2f target=%.2f rgb=%.2f,%.2f,%.2f]", l.bCanSee(), l.darkMulti(), l.targetDarkMulti(),
               l.lightInfo().r, l.lightInfo().g, l.lightInfo().b);
      } catch (Exception e) {
         return "err:" + e;
      }
   }

   /** Number of torches LightingJNI handed to the native lighting on its last pass (private static list, read reflectively). */
   private static int jniTorchCount() {
      try {
         if (jniActiveTorches == null) {
            jniActiveTorches = zombie.iso.LightingJNI.class.getDeclaredField("activeTorches");
            jniActiveTorches.setAccessible(true);
         }
         return ((java.util.List<?>)jniActiveTorches.get(null)).size();
      } catch (Exception e) {
         return -1;
      }
   }

   /** Reset the per-run counters (route start), so the strike cadence is counted from the route. */
   static void routeStart(long nowNs) {
      GateRig.routeStart(nowNs);
      DoorRig.routeStart(nowNs);
      SoundFixRig.routeStart(nowNs);
      lastThunderNs = nowNs;
      thunderCount = 0;
      if (helicopter) {
         startHelicopter();
      }
      if (burn > 0) {
         startBurning();
      }
      if (fires > 0) {
         startFires();
      }
      if (puddles >= 0F) {
         zombie.iso.IsoPuddles ip = zombie.iso.IsoPuddles.getInstance();
         for (int id : new int[] {1, 3}) { // wet ground, puddle size
            ip.getPuddlesFloat(id).setEnableAdmin(true);
            ip.getPuddlesFloat(id).setAdminValue(puddles);
         }
         Log.info("harness: puddles pinned to " + puddles + " (wet ground + puddle size, admin override)");
      }
      if (puddleMud >= 0F) {
         zombie.iso.IsoPuddles.getInstance().getPuddlesFloat(2).setEnableAdmin(true); // FLOAT_MUDDYPUDDLES
         zombie.iso.IsoPuddles.getInstance().getPuddlesFloat(2).setAdminValue(puddleMud);
         Log.info("harness: puddle mud pinned to " + puddleMud);
      }
      if ("on".equals(lights) || "lamps".equals(lights)) {
         lightsOn();
      } else if ("nogrid".equals(lights)) {
         lightsNoGrid(IsoPlayer.getInstance());
      }
      String gen = HarnessFlags.get("generator", "").trim();
      if (!gen.isEmpty()) {
         placeGenerator(gen, Integer.parseInt(HarnessFlags.get("generator_range", "0").trim()));
      }
      int plant = Integer.parseInt(HarnessFlags.get("plant_trees", "0").trim());
      if (plant > 0) {
         plantTrees(IsoPlayer.getInstance(), plant);
      }
      int treeMap = Integer.parseInt(HarnessFlags.get("tree_map", "0").trim());
      if (treeMap > 0) {
         logTreeMap(IsoPlayer.getInstance(), treeMap);
      }
      int groundMap = Integer.parseInt(HarnessFlags.get("ground_map", "0").trim());
      if (groundMap > 0) {
         logGroundMap(IsoPlayer.getInstance(), groundMap);
      }
      SoundProbe.routeStart(IsoPlayer.getInstance(), nowNs);
   }

   /** burn=N: the N zombies nearest the player burn from the route start on (the fire lamps, the flames, the spreading light). */
   private static void startBurning() {
      try {
         IsoPlayer p = IsoPlayer.getInstance();
         java.util.ArrayList<zombie.characters.IsoZombie> list = new java.util.ArrayList<>(zombie.iso.IsoWorld.instance.currentCell.getZombieList());
         list.removeIf(z -> z == null || z.isDead() || z.isOnFire() || z.getCurrentSquare() == null);
         list.sort(java.util.Comparator.comparingDouble(z -> z.DistToSquared(p)));
         int lit = Math.min(burn, list.size());
         for (int i = 0; i < lit; i++) {
            zombie.characters.IsoZombie z = list.get(i);
            z.setFireKillRate(0F);
            z.setFireSpreadProbability(0);
            z.SetOnFire();
         }
         Log.info("harness: burn=" + burn + ": " + lit + " zombies set on fire" + (lit > 0 ? ", the farthest " + Math.round(Math.sqrt(list.get(lit - 1).DistToSquared(p))) + " squares away" : ""));
      } catch (Exception e) {
         Log.warn("harness: burn failed: " + e);
      }
   }

   /** fire=N: N fires in a row 4 tiles south-east of the player, 2 tiles apart (IsoFireManager, may spread). */
   private static void startFires() {
      try {
         IsoPlayer p = IsoPlayer.getInstance();
         zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
         int px = (int)p.getX(), py = (int)p.getY(), pz = (int)p.getZ(), lit = 0;
         for (int i = 0; i < fires; i++) {
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(px + 4 + 2 * i, py + 4 - i, pz);
            if (sq != null) {
               zombie.iso.objects.IsoFireManager.StartFire(cell, sq, true, 100);
               lit++;
            }
         }
         Log.info("harness: fire=" + fires + ": " + lit + " fires started near " + px + "," + py + "," + pz);
      } catch (Exception e) {
         Log.warn("harness: fire start failed: " + e);
      }
   }

   /** lights=on: grid power on (hydro power and the sandbox's ElecShutModifier past the world's age: a switch and a
    *  street lamp only light while {@code hasGridPower()}, i.e. worldAgeDays <= ElecShutModifier, and the bench save is
    *  past it), then every light switch within 50 tiles (levels 0-3) switched on, electricity check ignored. */
   private static void lightsOn() {
      IsoPlayer p = IsoPlayer.getInstance();
      lightsOnAround((int)p.getX(), (int)p.getY(), "lamps".equals(lights));
   }

   /**
    * tree_map=N (2026-09-27, the detailed shadow rig): every object within N squares of the player at the route start whose
    * sprite or texture looks like a tree or a bush (names with tree / vegetation / JUMBO), one line each: square, class,
    * sprite, texture, attached overlays, and whether IsoGridSquare.getTree() finds it (the tree shadows' source).
    */
   private static void logTreeMap(IsoPlayer p, int n) {
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int px = (int)Math.floor(p.getX()), py = (int)Math.floor(p.getY());
      int found = 0;
      for (int z = 0; z < 2; z++) {
         for (int y = py - n; y <= py + n; y++) {
            for (int x = px - n; x <= px + n; x++) {
               zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, z);
               if (sq == null) {
                  continue;
               }
               for (int i = 0; i < sq.getObjects().size(); i++) {
                  zombie.iso.IsoObject o = sq.getObjects().get(i);
                  zombie.iso.sprite.IsoSprite s = o.getSprite();
                  String sn = s == null ? "" : String.valueOf(s.name);
                  zombie.core.textures.Texture t = s == null ? null : s.getTextureForCurrentFrame(o.getDir(), o);
                  String tn = t == null ? "" : String.valueOf(t.getName());
                  String l = (sn + " " + tn).toLowerCase(java.util.Locale.ROOT);
                  if (!(o instanceof zombie.iso.objects.IsoTree) && !l.contains("tree") && !l.contains("vegetation") && !l.contains("jumbo") || l.contains("street")) {
                     continue;
                  }
                  StringBuilder att = new StringBuilder();
                  if (o.attachedAnimSprite != null) {
                     for (zombie.iso.sprite.IsoSpriteInstance a : o.attachedAnimSprite) {
                        att.append(' ').append(a == null || a.parentSprite == null ? "-" : a.parentSprite.name);
                     }
                  }
                  Log.info("harness: tree map " + x + "," + y + "," + z + " " + o.getClass().getSimpleName() + " sprite=" + sn + " tex=" + tn
                     + (t == null ? "" : " " + t.getWidthOrig() + "x" + t.getHeightOrig()) + " attached=[" + att.toString().trim() + "] getTree=" + (sq.getTree() == o));
                  found++;
               }
            }
         }
      }
      Log.info("harness: tree map: " + found + " tree / vegetation objects within " + n + " squares of " + px + "," + py);
   }

   /** ground_map=N: the level-0 squares within N tiles of the player at the route start, one console line per row
    *  (x grows to the right, y downwards: world axes, not the screen's): P the player's square, W water, # a dry floor that is
    *  not natural ground, natural ground by material (GroundTiles: g grass, d dirt, D dark dirt, s sand, v gravel, c clay;
    *  upper case with grass / plants lying on it),
    *  . no floor / not loaded; then the player's square (floor sprite, water, water squares within 1 and 2 tiles). The
    *  standing-spot check of the preview shots (is the character on the dock, not over the river). */
   private static void logGroundMap(IsoPlayer p, int n) {
      zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
      int px = (int)p.getX(), py = (int)p.getY();
      int w1 = 0, w2 = 0;
      for (int y = py - n; y <= py + n; y++) {
         StringBuilder row = new StringBuilder();
         for (int x = px - n; x <= px + n; x++) {
            zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, 0);
            boolean water = sq != null && sq.isWaterSquare();
            if (water) {
               int d = Math.max(Math.abs(x - px), Math.abs(y - py));
               if (d <= 1) w1++;
               if (d <= 2) w2++;
            }
            int gc = sq == null ? 0 : GroundTiles.square(sq); // ground and grass (2026-10-24): natural ground by material
            char gch = GroundTiles.natural(gc) ? "?gdsv?" .charAt(Math.min(5, GroundTiles.material(gc))) : '#';
            if (GroundTiles.natural(gc) && GroundTiles.material(gc) == GroundTiles.CLAY) gch = 'c';
            if (GroundTiles.natural(gc) && GroundTiles.material(gc) == GroundTiles.DARK_DIRT) gch = 'D';
            if (gch != '#' && (gc & GroundTiles.F_OVERLAY) != 0) gch = Character.toUpperCase(gch) == gch ? gch : Character.toUpperCase(gch);
            row.append(x == px && y == py ? 'P' : water ? 'W' : sq != null && sq.getFloor() != null ? gch : '.');
         }
         Log.info("harness: ground map y=" + y + " x=" + (px - n) + ".." + (px + n) + ": " + row);
      }
      // the floor sprites of the area, most common first, with their ground class (GroundTiles)
      java.util.HashMap<String, int[]> census = new java.util.HashMap<>();
      for (int y = py - n; y <= py + n; y++) {
         for (int x = px - n; x <= px + n; x++) {
            zombie.iso.IsoGridSquare s2 = cell.getGridSquare(x, y, 0);
            zombie.iso.IsoObject f2 = s2 == null ? null : s2.getFloor();
            if (f2 != null && f2.getSprite() != null) {
               census.computeIfAbsent(String.valueOf(f2.getSprite().getName()), k -> new int[] {0, GroundTiles.of(f2.getSprite())})[0]++;
            }
         }
      }
      StringBuilder cs = new StringBuilder();
      census.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(16)
         .forEach(e -> cs.append(' ').append(e.getKey()).append('=').append(e.getValue()[0]).append("(0x").append(Integer.toHexString(e.getValue()[1])).append(')'));
      Log.info("harness: ground map floors:" + cs);
      zombie.iso.IsoGridSquare sq = cell.getGridSquare(px, py, 0);
      zombie.iso.IsoObject floor = sq == null ? null : sq.getFloor();
      Log.info("harness: ground under the player " + px + "," + py + ": floor=" + (floor == null || floor.getSprite() == null ? "none" : floor.getSprite().getName())
            + " water=" + (sq != null && sq.isWaterSquare()) + " water within 1 tile=" + w1 + " within 2 tiles=" + w2);
   }

   static boolean lightsFlag() {
      return "on".equals(lights) || "lamps".equals(lights);
   }

   /** The same around a spot (explore=restaurant: the restaurant, loaded once the walk gets near it). */
   static void lightsOnAround(int px, int py) {
      lightsOnAround(px, py, false);
   }

   /**
    * lampsOnly (lights=lamps, 2026-10-25, the static-light shadow rig): the lamps / wall lights / street lamps (switches
    * with their own light, not lightRoom) on and every room's ceiling light (lightRoom switches) off, so a lamp is the
    * only light of its room.
    */
   static void lightsOnAround(int px, int py, boolean lampsOnly) {
      try {
         zombie.iso.IsoWorld.instance.setHydroPowerOn(true);
         zombie.SandboxOptions so = zombie.SandboxOptions.instance;
         int shut = (int)Math.ceil(zombie.iso.IsoWorld.instance.getWorldAgeDays()) + 30;
         if (so.getElecShutModifier() < shut) {
            so.elecShutModifier.setValue(shut);
         }
         zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
         int on = 0, off = 0;
         for (int z = 0; z < 4; z++) {
            for (int y = py - 50; y <= py + 50; y++) {
               for (int x = px - 50; x <= px + 50; x++) {
                  zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, z);
                  if (sq == null) {
                     continue;
                  }
                  for (int i = 0; i < sq.getObjects().size(); i++) {
                     if (sq.getObjects().get(i) instanceof zombie.iso.objects.IsoLightSwitch ls) {
                        if (lampsOnly && ls.lightRoom) {
                           if (ls.isActivated()) {
                              ls.setActive(false, false, true);
                              off++;
                           }
                        } else if (!ls.isActivated()) {
                           ls.setActive(true, false, true);
                           on++;
                        }
                     }
                  }
               }
            }
         }
         Log.info("harness: lights=on: hydro power on, ElecShutModifier " + so.getElecShutModifier() + " (world age "
               + (int)zombie.iso.IsoWorld.instance.getWorldAgeDays() + " days), grid power " + zombie.SandboxOptions.instance.doesPowerGridExist()
               + ", " + on + " light switches switched on" + (lampsOnly ? " (lamps only, " + off + " room lights off)" : "") + " within 50 tiles of " + px + "," + py);
      } catch (Exception e) {
         Log.warn("harness: lights on failed: " + e);
      }
   }

   /**
    * lights=nogrid (2026-10-25, the ceiling-light shadows on a generator): the power grid off (hydro power off, the sandbox's
    * ElecShutModifier -1: hasGridPower() false everywhere, street lamps included) and every light switch within 50 tiles
    * switched on all the same: only what a generator powers lights.
    */
   private static void lightsNoGrid(IsoPlayer p) {
      try {
         zombie.iso.IsoWorld.instance.setHydroPowerOn(false);
         zombie.SandboxOptions.instance.elecShutModifier.setValue(-1);
         zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
         int px = (int)p.getX(), py = (int)p.getY(), on = 0;
         for (int z = 0; z < 4; z++) {
            for (int y = py - 50; y <= py + 50; y++) {
               for (int x = px - 50; x <= px + 50; x++) {
                  zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, z);
                  for (int i = 0; sq != null && i < sq.getObjects().size(); i++) {
                     if (sq.getObjects().get(i) instanceof zombie.iso.objects.IsoLightSwitch ls && !ls.isActivated()) {
                        ls.setActive(true, false, true);
                        on++;
                     }
                  }
               }
            }
         }
         Log.info("harness: lights=nogrid: hydro power off, ElecShutModifier -1, grid power " + zombie.SandboxOptions.instance.doesPowerGridExist() + ", "
               + on + " light switches switched on within 50 tiles of " + px + "," + py);
      } catch (Exception e) {
         Log.warn("harness: lights=nogrid failed: " + e);
      }
   }

   /**
    * generator=X,Y[,Z] (2026-10-25): a generator (Base.Generator) placed on that square, full of fuel, condition 100, connected
    * and running, so the squares in its range have electricity; generator_range=N sets the sandbox's GeneratorTileRange first
    * (default 20: a house next door is powered too).
    */
   private static void placeGenerator(String spec, int range) {
      try {
         String[] a = spec.split(",");
         int x = Integer.parseInt(a[0].trim()), y = Integer.parseInt(a[1].trim()), z = a.length > 2 ? Integer.parseInt(a[2].trim()) : 0;
         if (range > 0) {
            zombie.SandboxOptions.instance.generatorTileRange.setValue(range);
         }
         zombie.iso.IsoGridSquare sq = zombie.iso.IsoWorld.instance.currentCell.getGridSquare(x, y, z);
         if (sq == null) {
            Log.warn("harness: generator: square " + spec + " not loaded");
            return;
         }
         InventoryItem item = zombie.inventory.InventoryItemFactory.CreateItem("Base.Generator");
         zombie.iso.objects.IsoGenerator g = new zombie.iso.objects.IsoGenerator(item, zombie.iso.IsoWorld.instance.currentCell, sq);
         g.setConnected(true);
         g.setFuel(g.getMaxFuel());
         g.setCondition(100);
         g.setActivated(true);
         Log.info("harness: generator at " + x + "," + y + "," + z + " running=" + g.isActivated() + " fuel " + g.getFuelPercentage() + " %, range "
               + zombie.SandboxOptions.instance.generatorTileRange.getValue() + " tiles, exterior " + sq.has(zombie.iso.SpriteDetails.IsoFlagType.exterior)
               + ", electricity here " + sq.haveElectricity());
      } catch (Exception e) {
         Log.warn("harness: generator failed: " + e);
      }
   }

   /** helicopter=true: the stock event, started at the route start and placed 40 tiles from the player. */
   private static void startHelicopter() {
      try {
         IsoPlayer p = IsoPlayer.getInstance();
         zombie.iso.Helicopter h = zombie.iso.IsoWorld.instance.helicopter;
         h.setTarget(p); // stock: 1000 tiles out, State.Arriving, "chopper: activated" in the log
         heliPos(h, p.getX() + 40f, p.getY() - 40f); // pzopt rig: within the loaded grid at once; Arriving reaches the target in a few ticks
         Log.info("harness: helicopter started at " + (int) heliX(h) + "," + (int) heliY(h) + " (player " + (int) p.getX() + "," + (int) p.getY()
               + "); stock 500-radius world sound about every 10 s from its position");
      } catch (Exception e) {
         Log.warn("harness: helicopter start failed: " + e);
      }
   }

   // 42.23 made Helicopter.x / y private (clientSync sets them on MP clients only): the rig reads and places it by reflection
   private static java.lang.reflect.Field heliField(String name) throws ReflectiveOperationException {
      java.lang.reflect.Field f = zombie.iso.Helicopter.class.getDeclaredField(name);
      f.setAccessible(true);
      return f;
   }

   private static float heliX(zombie.iso.Helicopter h) {
      try { return heliField("x").getFloat(h); } catch (ReflectiveOperationException e) { return Float.NaN; }
   }

   private static float heliY(zombie.iso.Helicopter h) {
      try { return heliField("y").getFloat(h); } catch (ReflectiveOperationException e) { return Float.NaN; }
   }

   private static void heliPos(zombie.iso.Helicopter h, float x, float y) throws ReflectiveOperationException {
      heliField("x").setFloat(h, x);
      heliField("y").setFloat(h, y);
   }

   private static String helicopterState() {
      zombie.iso.Helicopter h = zombie.iso.IsoWorld.instance.helicopter;
      IsoPlayer p = IsoPlayer.getInstance();
      float hx = heliX(h), hy = heliY(h);
      String out = "active=" + h.isActive() + " at " + (int) hx + "," + (int) hy;
      if (p != null) {
         out += " dist=" + (int) Math.sqrt((hx - p.getX()) * (hx - p.getX()) + (hy - p.getY()) * (hy - p.getY()));
      }
      if (Config.DEV_WORLD_SOUND_TIMING) {
         out += "; " + zombie.WorldSoundManager.pzoptTiming();
      }
      return out;
   }

   /** liquid_rig=waters: another weather ({@code null}: as it is) or hour (-1: as it is) from now on. */
   static void weather(String w, float hour) {
      weather = w == null ? weather : w;
      if (hour >= 0F) {
         timeOfDay = hour;
         GameTime.getInstance().setLastTimeOfDay(hour);
         GameTime.getInstance().setTimeOfDay(hour);
      }
   }

   private static String weatherSteps; // weather_at= still to come
   private static long weatherStart;

   /** {@code weather_at=S:clear,T:storm}: another weather S seconds after the first tick of the scene. */
   private static void weatherAt() {
      if (weatherSteps == null) {
         weatherSteps = HarnessFlags.get("weather_at", "").trim();
         weatherStart = System.nanoTime();
      }
      while (!weatherSteps.isEmpty()) {
         int comma = weatherSteps.indexOf(','), colon = weatherSteps.indexOf(':');
         if (colon < 0 || (System.nanoTime() - weatherStart) / 1e9 < Double.parseDouble(weatherSteps.substring(0, colon).trim())) {
            return;
         }
         String w = comma < 0 ? weatherSteps.substring(colon + 1) : weatherSteps.substring(colon + 1, comma);
         weatherSteps = comma < 0 ? "" : weatherSteps.substring(comma + 1);
         weather(w.trim(), -1F);
         Log.info("harness: weather_at: " + w + ", epoch_ms=" + System.currentTimeMillis());
      }
   }

   private static void assertWeather(ClimateManager cm) {
      // the values WeatherPeriod.update pins during STAGE_STORM with a strength-0.95 front (see the decompiled
      // zombie.iso.weather.WeatherPeriod, case 3): full rain and cloud, strong wind, dim desaturated light
      boolean storm = "storm".equals(weather);
      if ("nightrain".equals(weather)) {
         // repro night-puddles-zoom (2026-10-16): full rain, the climate's own light left alone (a night stays dark)
         set(cm, ClimateManager.FLOAT_PRECIPITATION_INTENSITY, 1.0f);
         set(cm, ClimateManager.FLOAT_CLOUD_INTENSITY, cloud >= 0f ? Math.min(1f, cloud) : 1.0f);
         set(cm, ClimateManager.FLOAT_WIND_INTENSITY, 0.3f);
         set(cm, ClimateManager.FLOAT_WIND_ANGLE_INTENSITY, 0.2f);
         if (fog < 0f) {
            set(cm, ClimateManager.FLOAT_FOG_INTENSITY, 0.0f);
         }
         cm.getClimateBool(ClimateManager.BOOL_IS_SNOW).setOverride(Season.winter()); // season=winter: the rain falls as snow
         return;
      }
      // rain (2026-10-05, the manhole report): full rain in daylight, the storm's dim light left out so the puddles show
      set(cm, ClimateManager.FLOAT_PRECIPITATION_INTENSITY, storm || "rain".equals(weather) ? 1.0f : 0.0f);
      set(cm, ClimateManager.FLOAT_CLOUD_INTENSITY, cloud >= 0f ? Math.min(1f, cloud) : storm ? 1.0f : 0.0f);
      set(cm, ClimateManager.FLOAT_WIND_INTENSITY, storm ? 0.9f : 0.1f);
      set(cm, ClimateManager.FLOAT_WIND_ANGLE_INTENSITY, storm ? 0.7f : 0.0f);
      if (fog < 0f) {
         set(cm, ClimateManager.FLOAT_FOG_INTENSITY, 0.0f); // no fog flag: a storm/clear run has no fog (the 2026-09-20 baselines)
      }
      set(cm, ClimateManager.FLOAT_DESATURATION, storm ? 0.3f : 0.0f);
      // the light: with a forced hour (time_of_day=) the climate's own value for that hour, times the storm's dimming (a
      // night stays night: weather=rain|storm|clear at 01:00); without one the old daylight pin (the weather= baselines)
      light(cm, ClimateManager.FLOAT_GLOBAL_LIGHT_INTENSITY, storm ? 0.4f : 1.0f);
      light(cm, ClimateManager.FLOAT_AMBIENT, storm ? 0.45f : 1.0f);
      light(cm, ClimateManager.FLOAT_DAYLIGHT_STRENGTH, storm ? 0.45f : 1.0f);
      cm.getClimateBool(ClimateManager.BOOL_IS_SNOW).setOverride(Season.winter()); // season=winter: the rain falls as snow
   }

   // fog_tint=dark: a near-black fog (the storm tint 0.5/0.45/0.4 glowed beige over a pitch-black night, cine-jev1)
   private static boolean fogTintDark;
   private static final zombie.iso.weather.ClimateColorInfo DARK_FOG = new zombie.iso.weather.ClimateColorInfo(0.06f, 0.06f, 0.07f, 1.0f, 0.06f, 0.06f, 0.07f, 1.0f);

   private static void assertWind(ClimateManager cm) {
      set(cm, ClimateManager.FLOAT_WIND_INTENSITY, Math.max(0f, Math.min(1f, wind)));
      set(cm, ClimateManager.FLOAT_WIND_ANGLE_INTENSITY, Math.max(-1f, Math.min(1f, windAngle)));
   }

   private static void assertFog(ClimateManager cm) {
      set(cm, ClimateManager.FLOAT_FOG_INTENSITY, fog);
      if (fog > 0f && "storm".equals(weather)) {
         // what WeatherPeriod.update pins for a STAGE_STORM whose stage rolled fog (case 3, fogStrength > 0)
         cm.getClimateColor(ClimateManager.COLOR_NEW_FOG).setOverride(fogTintDark ? DARK_FOG : cm.getFogTintStorm(), 1.0f);
      } else if (fog > 0f && fogTintDark) {
         cm.getClimateColor(ClimateManager.COLOR_NEW_FOG).setOverride(DARK_FOG, 1.0f);
      }
   }

   /** {@code heavy} = 1, {@code off} = 0, a number = that intensity (clamped to 0..1); unset or unknown = -1. */
   private static float parseFog(String raw) {
      String v = raw.trim().toLowerCase(java.util.Locale.ROOT);
      if (v.isEmpty()) return -1f;
      if ("heavy".equals(v) || "on".equals(v)) return 1f;
      if ("off".equals(v) || "none".equals(v)) return 0f;
      try {
         return Math.max(0f, Math.min(1f, Float.parseFloat(v)));
      } catch (NumberFormatException e) {
         Log.warn("harness: unknown fog '" + raw + "' (heavy|off|0..1); leaving the save's fog");
         return -1f;
      }
   }

   /** A light float under weather=: the hour's own value x the weather's factor when the hour is forced, else the factor itself (daylight). */
   private static void light(ClimateManager cm, int id, float factor) {
      if (timeOfDay >= 0f) {
         ClimateManager.ClimateFloat f = cm.getClimateFloat(id);
         f.setOverride(f.getInternalValue() * factor, 1.0f);
      } else {
         set(cm, id, factor);
      }
   }

   private static void set(ClimateManager cm, int id, float value) {
      cm.getClimateFloat(id).setOverride(value, 1.0f);
   }

   static boolean requested() {
      return timeOfDay >= 0f || !weather.isEmpty() || fog >= 0f || wind >= 0f || !torch.isEmpty() || visible || population >= 0f || carSpawn > 0 || zoneStories > 0 || seeAll || zombiesOff || soundRadius > 0 || helicopter || fires > 0 || burn > 0 || !lights.isEmpty() || headlights || puddles >= 0F || puddleMud >= 0F || snow >= 0 || SoundProbe.requested() || CarGlassRig.active();
   }

   /** Flag see_all=true: read by the LightingJNI override on every player update (false until apply() ran). */
   public static boolean seeAll() {
      return seeAll;
   }

   /**
    * Nothing the bench player wears may fall off during a run. God mode only cancels the health loss of a zombie
    * hit or a fall: {@code BodyDamage.AddRandomDamageFromZombie} and {@code handleLandingImpact} still roll
    * {@code helmetFall}, which drops a hat or glasses with {@code Clothing.chanceToFall} and fires
    * {@code OnClothingUpdated}. A short-sighted character who loses their glasses then gets
    * {@code blurFactorTarget = 1}: {@code screen.frag} blurs the whole world outside a small circle around the
    * player for the rest of the run (Louisville preset, 2026-09-22: the horde bumps the ghost player, the
    * optimized side of the video looked soft, the stock side had kept its glasses by chance). A zero chance
    * makes {@code helmetFallFromWornItems} skip the item, so the character keeps every worn item and the
    * screen stays as sharp as the save left it. Called after god / ghost mode; returns the items pinned.
    */
   static int pinWornItems(IsoPlayer p) {
      zombie.characters.WornItems.WornItems worn = p.getWornItems();
      pinnedWorn.clear();
      wornRestored = 0;
      if (worn == null) {
         return 0;
      }
      int pinned = 0;
      for (int i = 0; i < worn.size(); i++) {
         InventoryItem item = worn.getItemByIndex(i);
         if (item instanceof zombie.inventory.types.Clothing clothing) {
            if (clothing.getChanceToFall() > 0) {
               clothing.setChanceToFall(0);
               pinned++;
            }
            // the slot it is worn in, not the item script's own location: a mod's clothing can name a location the
            // character's body-location group does not hold (a 650-mod collection, 2026-10-21: setWornItem then threw
            // a NullPointerException every frame from BodyLocationGroup.isMultiItem and the pass never started)
            pinnedWorn.put(worn.get(i).getLocation(), clothing);
         }
      }
      return pinned;
   }

   private static final java.util.LinkedHashMap<zombie.scripting.objects.ItemBodyLocation, zombie.inventory.types.Clothing> pinnedWorn = new java.util.LinkedHashMap<>();
   private static int wornRestored;

   /**
    * Every frame: a pinned item that left its body location (the first pinned Louisville run still ended with
    * {@code eyes=none}: the zero chance stops {@code helmetFall}, other paths such as a broken item's
    * {@code Clothing.setCondition} unwear and drop it) is worn again and the vision effects are recomputed at once,
    * so the blur target never flips. The dropped copy on the floor of the bench save is left alone.
    */
   /** An item the scene takes off on purpose (HordeTactics.buffs: the glasses) is no longer put back by keepWornItems. */
   static void unpinWorn(zombie.inventory.InventoryItem item) {
      pinnedWorn.values().removeIf(c -> c == item);
   }

   static void keepWornItems(IsoPlayer p) {
      if (pinnedWorn.isEmpty()) {
         return;
      }
      boolean changed = false;
      for (java.util.Map.Entry<zombie.scripting.objects.ItemBodyLocation, zombie.inventory.types.Clothing> e : pinnedWorn.entrySet()) {
         zombie.inventory.types.Clothing item = e.getValue();
         if (p.getWornItem(e.getKey()) == item) {
            continue;
         }
         zombie.characters.WornItems.WornItems worn = p.getWornItems();
         if (worn == null || worn.getBodyLocationGroup().getLocation(e.getKey()) == null) {
            continue; // (a location the group does not know: the game's setWornItem would throw)
         }
         if (!p.getInventory().contains(item)) {
            p.getInventory().AddItem(item);
         }
         p.setWornItem(e.getKey(), item);
         wornRestored++;
         changed = true;
      }
      if (changed) {
         p.resetModelNextFrame();
         p.updateVisionEffects();
      }
   }

   /** Times keepWornItems had to put a pinned item back (a hit that would have blurred the screen). */
   static int wornRestored() {
      return wornRestored;
   }

   /** One line for the console: eyewear, the short-sighted trait and the screen blur the vision effects apply. */
   static String visionState(IsoPlayer p) {
      InventoryItem eyes = p.getWornItem(zombie.scripting.objects.ItemBodyLocation.EYES);
      return "eyes=" + (eyes == null ? "none" : eyes.getFullType() + (eyes.isVisualAid() ? " (visual aid)" : ""))
         + " shortSighted=" + p.hasTrait(zombie.scripting.objects.CharacterTrait.SHORT_SIGHTED)
         + " blur=" + String.format(java.util.Locale.ROOT, "%.2f", p.getBlurFactor())
         + " wornRestored=" + wornRestored;
   }

   /** "" = leave the save's sandbox values (-1); "max" = 4 (the sandbox ceiling); numbers are clamped to 0-4. */
   static float parsePopulation(String v) {
      v = v.trim().toLowerCase(java.util.Locale.ROOT);
      if (v.isEmpty()) return -1f;
      if ("max".equals(v) || "insane".equals(v)) return 4f;
      return Math.max(0f, Math.min(4f, Float.parseFloat(v)));
   }

   /** Real (non-virtual) zombies in the loaded cell right now. */
   /** zombies=off: every zombie in the cell's list leaves the world (the pair IsoZombie.update uses for a zombie with no square). */
   private static void removeZombies() {
      try {
         java.util.ArrayList<zombie.characters.IsoZombie> list = new java.util.ArrayList<>(zombie.iso.IsoWorld.instance.getCell().getZombieList());
         for (zombie.characters.IsoZombie z : list) {
            if (ThumpRig.isRigZombie(z)) {
               continue;
            }
            z.removeFromWorld();
            z.removeFromSquare();
            zombiesRemoved++;
         }
      } catch (Exception e) {
         Log.warn("harness: zombies=off: removal failed: " + e);
      }
   }

   static int zombiesLoaded() {
      try {
         return zombie.iso.IsoWorld.instance.getCell().getZombieList().size();
      } catch (Exception e) {
         return -1;
      }
   }

   /** Lines for pzopt-bench.out. */
   static String summary() {
      float night = -1f;
      float precip = -1f;
      float fogNow = -1f;
      float fogFx = -1f;
      try {
         ClimateManager cm = ClimateManager.getInstance();
         night = cm.getNightStrength();
         precip = cm.getPrecipitationIntensity();
         fogNow = cm.getFogIntensity();
         zombie.iso.weather.fx.IsoWeatherFX fx = zombie.iso.IsoWorld.instance.getCell().getWeatherFX();
         if (fx != null) fogFx = fx.getFogIntensity(); // the stepped value the renderer reached (ramps 0.005/tick)
      } catch (Exception ignored) {
      }
      return "time_of_day=" + (timeOfDay >= 0f ? Float.toString(timeOfDay) : "save")
            + "\ngame_hour=" + GameTime.getInstance().getTimeOfDay()
            + "\nweather=" + (weather.isEmpty() ? "save" : weather)
            + "\nfog=" + (fog >= 0f ? Float.toString(fog) : "save")
            + "\ntorch=" + (torch.isEmpty() ? "save" : torch) + "\nvisible=" + visible
            + "\nnight_strength=" + night + "\nprecipitation=" + precip + "\nfog_intensity=" + fogNow + "\nfog_fx=" + fogFx
            + "\nfog_quality=" + zombie.core.PerformanceSettings.fogQuality + "\nlightning_strikes=" + thunderCount
            + "\npopulation=" + (population >= 0f ? Float.toString(population) : "save") + "\nzombies_loaded=" + zombiesLoaded() + "\nzombies_removed=" + zombiesRemoved
            + "\nsee_all=" + seeAll + Season.summary()
            + (carSpawn > 0 ? "\ncar_spawn=" + carSpawn + "\nvehicles_loaded=" + zombie.iso.IsoWorld.instance.currentCell.getVehicles().size() : "")
            + (soundRadius > 0 ? "\nsound_radius=" + soundRadius + "\nsound_every=" + soundEvery + "\nsound_stats=" + soundStats() : "")
            + (helicopter ? "\nhelicopter=" + helicopterState() : "") + ThumpRig.summary() + CarSiege.summary() + BrawlRig.summary() + MeleeRig.summary() + RagdollRig.summary() + RagdollTouch.summary() + RagdollStairsRig.summary() + RagdollMeleeRig.summary() + RagdollMeleeWalk.summary() + RagdollDragRig.summary() + RagdollPileRig.summary() + LimbRig.summary() + RunOverRig.summary() + HitBraking.report() + ExplosionRig.summary() + SoundProbe.summary() + Showcase.summary();
   }
}
