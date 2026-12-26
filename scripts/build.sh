#!/usr/bin/env bash
# Compile the class overrides in src/ against the game's projectzomboid.jar.
#
# Output: build/classes/ — a package tree of .class files that install.sh
# copies over the game directory, plus build/classes/pzopt/build-info.properties
# recording which game build they were compiled against.
#
# The overridden game classes (OVERRIDES below) are compiled from Vineflower
# output of the shipped jar (see scripts/regen-overrides.sh), with our changes
# on top. New helper classes live in src/pzopt/ under the pzopt.* package.
#
# Compiles with --release <game JRE version> so the bytecode the game's bundled
# JRE loads is never newer than it can read.
set -euo pipefail

source "$(dirname "${BASH_SOURCE[0]}")/pz-env.sh"
source "$(dirname "${BASH_SOURCE[0]}")/toolchain.sh"
JAR="$PZ_DIR/projectzomboid.jar"
REPO="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$REPO/src"
BUILD="$REPO/build"
OUT="$BUILD/classes"
RELEASE="${RELEASE:-25}"   # java.class.version 69 in the shipped jar

# Game classes we shadow. Every inner class of these is shadowed too.
# The edited decompiled copies live in src/overrides/ (not committed); the two org.lwjglx classes are
# The Indie Stone's LWJGL 2 compatibility shim (HiDPI/Wayland fix, see docs/override-edits.md);
# TISLogoState is a from-scratch replacement in src/shims/ (committed).
OVERRIDES=(zombie/network/statistics/data/PerformanceStatistic zombie/core/skinnedmodel/animation/AnimationMultiTrack zombie/core/skinnedmodel/animation/AnimationTrack zombie/iso/IsoChunk zombie/iso/WorldStreamer zombie/iso/ChunkSaveWorker zombie/core/VBO/GLVertexBufferObject zombie/iso/fboRenderChunk/FBORenderCell zombie/GameWindow zombie/gameStates/TISLogoState org/lwjglx/opengl/Display org/lwjglx/input/Mouse zombie/fileSystem/FileSystemImpl zombie/tileDepth/TileDepthTextures zombie/core/textures/TextureIDAssetManager zombie/MapCollisionData zombie/iso/IsoMetaGrid zombie/scripting/ScriptParser zombie/iso/IsoMetaCell zombie/buildingRooms/BuildingRoomsEditor zombie/gameStates/GameLoadingState se/krka/kahlua/luaj/compiler/LuaCompiler zombie/core/skinnedmodel/advancedanimation/AnimationSet zombie/core/skinnedmodel/model/AnimationAssetManager zombie/fileSystem/TexturePackDevice zombie/scripting/objects/Item zombie/core/PerformanceSettings zombie/core/skinnedmodel/model/Model zombie/core/textures/ImageData zombie/iso/weather/fx/WeatherFxMask zombie/iso/objects/IsoLightSwitch se/krka/kahlua/j2se/KahluaTableImpl zombie/core/opengl/RenderThread zombie/iso/fboRenderChunk/FBORenderCutaways zombie/audio/parameters/ParameterZone zombie/iso/IsoChunkMap zombie/core/opengl/VBORenderer zombie/iso/IsoPuddles zombie/iso/weather/fx/ParticleRectangle zombie/iso/weather/fx/WeatherParticleDrawer zombie/iso/LightingJNI zombie/iso/weather/fog/ImprovedFog zombie/iso/weather/fog/ImprovedFogDrawer zombie/core/textures/MultiTextureFBO2 zombie/network/NetChecksum zombie/network/CoopMaster zombie/WorldSoundManager zombie/iso/FishSchoolManager zombie/characters/IsoZombie zombie/ai/State zombie/GameProfiler zombie/core/skinnedmodel/animation/AnimationPlayer zombie/MovingObjectUpdateScheduler zombie/characters/IsoPlayer zombie/characters/ecs/ECSComponent zombie/characters/ecs/ECSEntity zombie/characters/action/conditions/CharacterVariableCondition zombie/core/skinnedmodel/advancedanimation/AnimatedModel zombie/characters/IsoGameCharacter zombie/characters/action/ActionContext zombie/iso/IsoWorld zombie/core/textures/TextureDraw zombie/core/skinnedmodel/model/ModelInstance zombie/iso/IsoCamera zombie/iso/weather/WeatherShader zombie/iso/WaterShader zombie/iso/PuddlesShader zombie/core/skinnedmodel/ModelManager zombie/savefile/SavefileThumbnail zombie/gameStates/MainScreenState zombie/popman/ZombiePopulationManager zombie/core/properties/PropertyContainer zombie/core/textures/PNGDecoder zombie/tileDepth/TileDepthTexture zombie/iso/zones/Zone zombie/AmbientStreamManager zombie/Lua/Event zombie/vispoly/VisibilityPolygon2 zombie/iso/sprite/IsoCursor zombie/input/GameKeyboard zombie/input/KeyboardStateCache zombie/input/KeyboardState zombie/input/MouseStateCache zombie/input/MouseState zombie/input/ControllerStateCache zombie/core/input/Input zombie/input/Mouse zombie/pathfind/PolygonalMap2 zombie/core/opengl/ShaderUnit zombie/core/opengl/ShaderProgram fmod/fmod/FMODSoundEmitter zombie/audio/ObjectAmbientEmitters zombie/audio/FMODAmbientWalls zombie/FliesSound zombie/core/opengl/ShaderUniformSetter zombie/core/skinnedmodel/DeadBodyAtlas zombie/core/textures/TextureID zombie/core/textures/TextureFBO zombie/iso/RoomDef zombie/randomizedWorld/randomizedBuilding/RBTrashed zombie/viewCone/ChunkRenderShader zombie/iso/fboRenderChunk/FBORenderTrees zombie/core/physics/WorldSimulation zombie/iso/PlayerCamera zombie/characters/animals/IsoAnimal zombie/audio/parameters/ParameterShoeType zombie/MovingObjectUpdateSchedulerUpdateBucket zombie/iso/IsoMovingObject zombie/ai/ZombieGroupManager zombie/Lua/LuaEventManager zombie/characters/AttachedItems/AttachedItems zombie/pathfind/PathFindBehavior2 zombie/GameTime zombie/util/FrameDelay zombie/ai/states/WalkTowardState zombie/statistics/StatisticsManager zombie/iso/fboRenderChunk/FBORenderShadows zombie/ui/UIManager zombie/worldMap/streets/WorldMapStreet zombie/worldMap/streets/WorldMapStreets zombie/worldMap/streets/StreetRenderData zombie/ui/UIElement zombie/worldMap/WorldMapVisited zombie/characters/Stats zombie/ai/StateMachine zombie/LoadGridsquarePerformanceWorkaround zombie/iso/worldgen/WorldGenUtils se/krka/kahlua/integration/LuaCaller zombie/VirtualZombieManager zombie/core/sprite/SpriteRendererStates zombie/core/opengl/IOpenGLState zombie/IndieGL zombie/iso/IsoObject zombie/iso/sprite/IsoSprite zombie/iso/IsoGridSquare zombie/core/SpriteRenderer zombie/characters/SurvivorDesc se/krka/kahlua/integration/expose/caller/MethodCaller zombie/core/skinnedmodel/model/IsoObjectModelDrawer zombie/core/textures/TextureCombiner zombie/core/skinnedmodel/model/ModelSlotRenderData zombie/FileGuidTable zombie/core/skinnedmodel/advancedanimation/AnimationVariableHandlePool zombie/core/logger/ExceptionLogger zombie/debug/DebugLogStream se/krka/kahlua/vm/KahluaThread se/krka/kahlua/vm/Prototype se/krka/kahlua/vm/Coroutine se/krka/kahlua/integration/expose/LuaJavaInvoker se/krka/kahlua/integration/expose/MultiLuaJavaInvoker se/krka/kahlua/stdlib/StringLib se/krka/kahlua/converter/KahluaConverterManager zombie/core/profiling/AbstractPerformanceProfileProbe zombie/inventory/types/Food zombie/inventory/types/Clothing zombie/ai/states/ZombieIdleState zombie/ai/states/PathFindState zombie/core/skinnedmodel/advancedanimation/AnimationVariableSlot zombie/iso/worldgen/WorldGenChunk zombie/iso/IsoLightSource zombie/entity/UsingPlayerUpdateSystem zombie/entity/GameEntity zombie/characters/ZombieGroup zombie/core/skinnedmodel/HelperFunctions zombie/iso/IsoCell zombie/iso/IsoChunkLevel zombie/iso/IsoWater zombie/iso/fboRenderChunk/FBORenderChunkManager zombie/characters/action/ActionStateContainer zombie/iso/IsoWaterFlow zombie/util/list/PZArrayUtil zombie/iso/BentFences zombie/characters/HairOutfitDefinitions zombie/core/skinnedmodel/population/HairStyles zombie/AchievementManager zombie/core/skinnedmodel/CharacterTextures zombie/Lua/MapObjects zombie/inventory/ItemPickerJava zombie/characters/animals/AnimalZone zombie/iso/IsoWaterGeometry zombie/erosion/categories/NatureTrees zombie/erosion/categories/NatureGeneric zombie/vehicles/VehicleParts zombie/audio/parameters/ParameterInside zombie/audio/parameters/ParameterZoneWaterSide zombie/audio/parameters/ParameterRoomTypeEx zombie/core/skinnedmodel/model/IsoObjectAnimations zombie/core/physics/CarController zombie/iso/sprite/IsoSpriteGrid zombie/vehicles/SurroundVehicle zombie/characters/ThumpAnimations zombie/iso/IsoMetaChunk zombie/entity/EngineEntityManager zombie/entity/EntityBucket zombie/basements/Basements zombie/pathfind/nativeCode/ChunkUpdateTask zombie/pathfind/nativeCode/SquareUpdateTask zombie/erosion/ErosionWorld zombie/iso/BuildingDef zombie/iso/areas/IsoRoom zombie/iso/areas/isoregion/regions/IsoChunkRegion zombie/iso/areas/isoregion/regions/IsoWorldRegion zombie/iso/areas/isoregion/data/DataRoot zombie/iso/areas/isoregion/data/DataChunk zombie/iso/areas/isoregion/metagrid/WorldRegionToMetaGrid zombie/iso/IsoPuddlesGeometry zombie/vehicles/VehiclesDB2 zombie/iso/worldgen/WorldGenTile zombie/iso/worldgen/roads/RoadGenerator zombie/core/utils/WrappedBuffer zombie/core/utils/DirectBufferAllocator zombie/core/utils/BooleanGrid zombie/core/textures/Mask zombie/randomizedWorld/randomizedBuilding/RBReverend zombie/randomizedWorld/randomizedBuilding/RBNolans zombie/randomizedWorld/randomizedBuilding/RBBurntFireman zombie/randomizedWorld/randomizedBuilding/RBClinic zombie/randomizedWorld/randomizedBuilding/RBBasic zombie/randomizedWorld/randomizedBuilding/RBSafehouse zombie/randomizedWorld/randomizedBuilding/RBPoliceSiege zombie/randomizedWorld/randomizedBuilding/RBJoanHartford zombie/randomizedWorld/randomizedBuilding/RBCafe zombie/randomizedWorld/randomizedBuilding/RandomizedBuildingBase zombie/randomizedWorld/randomizedBuilding/RBBurntCorpse zombie/randomizedWorld/randomizedBuilding/RBBurnt zombie/randomizedWorld/randomizedBuilding/RBOffice zombie/randomizedWorld/randomizedBuilding/RBLooted zombie/randomizedWorld/randomizedBuilding/RBWoodcraft zombie/randomizedWorld/randomizedBuilding/RBTwiggy zombie/randomizedWorld/randomizedBuilding/RBGunstoreSiege zombie/randomizedWorld/randomizedBuilding/RBJudge zombie/randomizedWorld/randomizedBuilding/RBStripclub zombie/randomizedWorld/randomizedBuilding/RBMayorWestPoint zombie/randomizedWorld/randomizedDeadSurvivor/RDSBanditRaid zombie/randomizedWorld/randomizedDeadSurvivor/RDSRatInfested zombie/iso/areas/IsoBuilding zombie/popman/animal/AnimalInstanceManager zombie/iso/CellLoader zombie/iso/worldgen/zombie/ZombieVoronoi zombie/iso/worldgen/zones/ZoneGenerator zombie/iso/worldgen/attachments/AttachmentsHandler zombie/pathfind/nativeCode/PathfindNative zombie/pathfind/nativeCode/PathfindNativeThread zombie/randomizedWorld/randomizedZoneStory/RandomizedZoneStoryBase zombie/randomizedWorld/randomizedVehicleStory/RandomizedVehicleStoryBase zombie/randomizedWorld/randomizedBuilding/RBDorm zombie/randomizedWorld/randomizedBuilding/RBSchool zombie/randomizedWorld/randomizedBuilding/RBJackieJaye zombie/randomizedWorld/randomizedBuilding/RBPizzaWhirled zombie/randomizedWorld/randomizedBuilding/RBPileOCrepe zombie/randomizedWorld/randomizedBuilding/RBOther zombie/randomizedWorld/randomizedBuilding/RBBarn zombie/randomizedWorld/randomizedBuilding/RBSpiffo zombie/randomizedWorld/randomizedBuilding/RBHairSalon zombie/randomizedWorld/randomizedBuilding/RBBar zombie/core/stash/StashSystem zombie/iso/objects/IsoDeadBody zombie/chat/ChatElement zombie/iso/worldgen/veins/OreVein zombie/iso/IsoRoofFixer zombie/entity/components/crafting/recipe/CraftRecipeData zombie/entity/components/crafting/recipe/CraftRecipeManager zombie/entity/components/crafting/BaseCraftingLogic zombie/entity/components/crafting/recipe/CraftRecipeListNodeCollection zombie/entity/components/crafting/recipe/InputItemNodeCollection zombie/iso/areas/DesignationZoneAnimal zombie/worldMap/WorldMapRenderer zombie/ui/TextManager zombie/ui/UITextBox2 zombie/ui/ISUIWrapper/ISContextMenuWrapper zombie/scripting/objects/Fixing zombie/inventory/FixingManager zombie/network/ServerLOS zombie/network/ServerMap zombie/vehicles/VehicleManager zombie/vehicles/VehicleInterpolation zombie/core/ActionManager zombie/network/GameClient zombie/worldMap/ImagePyramid zombie/characters/ClothingWetnessSync zombie/vehicles/BaseVehicle zombie/vehicles/PolyPolyIntersect zombie/worldMap/WorldMapBinary zombie/core/WordsFilter zombie/core/skinnedmodel/population/PopTemplateManager zombie/core/skinnedmodel/model/SkinningBoneHierarchy zombie/vehicleSound/VehicleSounds zombie/characters/Moodles/Moodles zombie/ui/MoodlesUI zombie/popman/ObjectPool zombie/core/rendering/ShaderPropertyBlock zombie/characters/BodyDamage/BodyDamage zombie/core/skinnedmodel/advancedanimation/LiveAnimNode zombie/entity/components/fluids/FluidContainer zombie/CombatManager zombie/util/IPooledObject zombie/core/skinnedmodel/advancedanimation/AdvancedAnimator zombie/core/skinnedmodel/advancedanimation/AnimationVariableWhileAliveFlagsContainer zombie/vehicles/VehiclePedestrianContactTracking zombie/util/Pool zombie/characters/action/ActionState zombie/characters/action/ActionContextEvents zombie/characters/traits/CharacterTraits zombie/scripting/objects/CharacterTrait zombie/characters/CharacterStat zombie/characters/ZombieVocalsManager zombie/core/opengl/ShaderPrograms zombie/core/TilePropertyAliasMap zombie/scripting/objects/ItemTag zombie/vehicles/VehiclePart zombie/core/opengl/Shader zombie/characters/component/StateMachineComponent zombie/core/opengl/MatrixStack zombie/util/io/BitHeader zombie/core/utils/ByteBlock zombie/scripting/ScriptBucket zombie/scripting/ScriptManager zombie/core/Core zombie/core/textures/Texture zombie/core/skinnedmodel/animation/AnimationClip zombie/core/skinnedmodel/animation/LiveAnimationTrackEntries zombie/core/skinnedmodel/model/jassimp/ImportedSkeleton zombie/core/skinnedmodel/advancedanimation/AnimState zombie/core/skinnedmodel/advancedanimation/events/AnimEventBroadcaster zombie/scripting/ScriptBucketCollection zombie/characters/animals/AnimalDefinitions zombie/core/Translator zombie/scripting/objects/MoodleType zombie/iso/fboRenderChunk/FBORenderObjectPicker zombie/core/physics/BallisticsTarget zombie/iso/objects/IsoWindow zombie/iso/objects/IsoTree zombie/iso/objects/IsoCurtain zombie/iso/objects/IsoDoor zombie/iso/objects/IsoBarricade zombie/iso/objects/IsoFireManager zombie/radio/devices/DeviceData zombie/inventory/types/AlarmClock zombie/inventory/types/AlarmClockClothing zombie/iso/sprite/IsoReticle zombie/iso/objects/IsoZombieGiblets zombie/MainThread)

[[ -f "$JAR" ]] || { echo "jar not found: $JAR" >&2; exit 1; }
command -v javac >/dev/null || { echo "javac not on PATH" >&2; exit 1; }

rm -rf "$OUT" "$BUILD/stock"
mkdir -p "$OUT" "$BUILD/stock"

echo "compiling src/ against $JAR (--release $RELEASE)"
# src/vendor: third-party pure-Java libraries (javif, the menu clips' AV1 / AVIF decoder, MPL-2.0: src/vendor/javif)
mapfile -t sources < <(find "$SRC/overrides" "$SRC/shims" "$SRC/pzopt" "$SRC/vendor" -name '*.java' | sort)
javac --release "$RELEASE" -nowarn -Xlint:-options -parameters -g \
  -cp "$JAR" -d "$OUT" "${sources[@]}"

# Experiment: the C++ LOS pass (Config playerLosNative). Only with PZOPT_NATIVE=1, so the shipped build never
# carries a native library; lands under natives/ like the game's own .so files.
if [[ "${PZOPT_NATIVE:-0}" == "1" && -f "$SRC/native/pzopt_los.cpp" ]]; then
  command -v g++ >/dev/null || { echo "PZOPT_NATIVE=1 but no g++" >&2; exit 1; }
  mkdir -p "$OUT/natives" "$BUILD/native"
  g++ -O2 -shared -fPIC -o "$BUILD/native/libpzopt_los64.so" "$SRC/native/pzopt_los.cpp"
  cp "$BUILD/native/libpzopt_los64.so" "$OUT/natives/"
  echo "built natives/libpzopt_los64.so (playerLosNative experiment; copy kept in build/native/)"
fi

# The DLSS shim (Config upscaler=dlss; src/native/pzopt_ngx.cpp, docs/plan-upscalers.md): Vulkan + NGX on the GL
# context's GPU, images shared with GL. Built when the DLSS SDK checkout is present (PZOPT_DLSS_SDK, default
# ~/.local/share/nvidia-dlss-sdk: git clone --depth 1 https://github.com/NVIDIA/DLSS) and g++ + the Vulkan headers
# are installed; PZOPT_DLSS=0 skips it. The DLSS library itself (lib/Linux_x86_64/rel/libnvidia-ngx-dlss.so.*) is
# copied next to the shim under natives/, where the shim tells NGX to look. Without either the key falls back to fsr1.
DLSS_SDK="${PZOPT_DLSS_SDK:-$HOME/.local/share/nvidia-dlss-sdk}"
if [[ "${PZOPT_DLSS:-1}" == "1" && -f "$SRC/native/pzopt_ngx.cpp" && -f "$DLSS_SDK/lib/Linux_x86_64/libnvsdk_ngx.a" ]] \
   && command -v g++ >/dev/null && [[ -f /usr/include/vulkan/vulkan.h ]]; then
  mkdir -p "$OUT/natives" "$BUILD/native"
  if [[ ! -f "$BUILD/native/libpzopt_ngx64.so" || "$SRC/native/pzopt_ngx.cpp" -nt "$BUILD/native/libpzopt_ngx64.so" ]]; then
    g++ -O2 -shared -fPIC -std=c++17 -fvisibility=hidden -I"$DLSS_SDK/include" -o "$BUILD/native/libpzopt_ngx64.so" \
      "$SRC/native/pzopt_ngx.cpp" "$DLSS_SDK/lib/Linux_x86_64/libnvsdk_ngx.a" -ldl -lpthread 2>&1 | grep -v -i "deprecated\|SR_DEPRECATED\|note:\|^\s*[0-9]* |\|^\s*|" || true
    [[ -f "$BUILD/native/libpzopt_ngx64.so" ]] || { echo "the DLSS shim did not build" >&2; exit 1; }
  fi
  cp "$BUILD/native/libpzopt_ngx64.so" "$OUT/natives/"
  dlss_lib=$(ls "$DLSS_SDK"/lib/Linux_x86_64/rel/libnvidia-ngx-dlss.so.* 2>/dev/null | head -1)
  if [[ -n "$dlss_lib" ]]; then
    cp "$dlss_lib" "$OUT/natives/"
    echo "built natives/libpzopt_ngx64.so with $(basename "$dlss_lib") (upscaler=dlss)"
  else
    echo "built natives/libpzopt_ngx64.so; no DLSS library in $DLSS_SDK/lib/Linux_x86_64/rel (upscaler=dlss needs it under natives/)"
  fi
fi

# Loose Lua under src/lua/ ships next to the classes: install copies build/classes/ onto the
# game dir, so build/classes/media/lua/client/pzopt/*.lua lands in media/lua/client/pzopt/.
if [[ -d "$SRC/lua" ]]; then
  # the PZ OPTIMIZATION screen's search index of which Java classes read each Config key
  python3 "$REPO/scripts/option-classes.py"
  # ...and the release date of each key (the "Release date" sort), from the release tags
  python3 "$REPO/scripts/option-dates.py"
  mkdir -p "$OUT/media/lua"
  cp -r "$SRC/lua/." "$OUT/media/lua/"
  # Every file must compile the way a game launched with -debug compiles it: there a function declaring more than
  # 200 locals throws and the whole file is skipped (issue #58, 2026-10-04: the options tab vanished for -debug players).
  mapfile -t lua_files < <(find "$SRC/lua" -name '*.lua' | sort)
  java -cp "$JAR" "$REPO/scripts/LuaDebugCompile.java" "${lua_files[@]}" \
    || { echo "LUA DEBUG COMPILE FAILED: split the function named above (scripts/LuaDebugCompile.java)" >&2; exit 1; }
  # Every resource a setting's impact chart moves (EFFECTS) needs its reason in the entry's `why`, and none without one.
  lua_bin=$(command -v luajit || command -v lua5.1 || command -v lua || true)
  if [[ -n "$lua_bin" ]]; then
    (cd "$REPO" && "$lua_bin" tests/lua/effect-why.lua) \
      || { echo "SETTINGS REASONS FAILED: give each resource above its reason (tests/lua/effect-why.lua)" >&2; exit 1; }
    # A switch with a choice puts its value on a leaf row named in the layout's `leaves` (no switch + dropdown on one row).
    (cd "$REPO" && "$lua_bin" tests/lua/setting-leaves.lua) \
      || { echo "SETTING LEAVES FAILED: name each leaf above in PzoptSettingsLayout.leaves (tests/lua/setting-leaves.lua)" >&2; exit 1; }
  fi
fi
# Other loose media (src/media/ui/pzopt/compare/*.gif and *.avif: the PZ OPTIMIZATION screen's stock-vs-optimized clips,
# harness/menu-gifs.py) lands under the game dir's media/ the same way.
if [[ -d "$SRC/media" ]]; then
  mkdir -p "$OUT/media"
  cp -r "$SRC/media/." "$OUT/media/"
fi
# The licence of every vendored library ships beside the classes (src/vendor/<name>/LICENSE -> pzopt/licenses/<name>/)
for lic in "$SRC"/vendor/*/LICENSE; do
  [[ -f "$lic" ]] || continue
  name=$(basename "$(dirname "$lic")")
  mkdir -p "$OUT/pzopt/licenses/$name"
  cp "$lic" "$(dirname "$lic")/README.md" "$OUT/pzopt/licenses/$name/" 2>/dev/null || cp "$lic" "$OUT/pzopt/licenses/$name/"
done
# The uninstallers that stay in the game folder (2026-10-07, docs/findings-uninstall-2026-10-07.md): this release's own
# installers under pzopt/uninstall/ (.bash: the Workshop uploader bans .sh) and the wrappers at the top of the folder
# (Uninstall-PZ-Optimization.cmd to double-click, uninstall-pz-optimization.bash). They are release files like the
# classes, so every installer, the updater and the boot repair list them and every uninstall removes them.
mkdir -p "$OUT/pzopt/uninstall"
cp "$REPO/install.ps1" "$OUT/pzopt/uninstall/install.ps1"
cp "$REPO/install.sh" "$OUT/pzopt/uninstall/install.bash"
cp "$SRC/uninstall/Uninstall-PZ-Optimization.cmd" "$SRC/uninstall/uninstall-pz-optimization.bash" "$OUT/"
# Puddle shader variants for Config.puddleEarlyZ (media/shaders/pzopt_puddles_*), derived from the installed game's
# puddle shaders so a game update is picked up: the entry files with the include renamed, the .h prototype stubs
# copied, and the two shader units changed in one place each. The vertex unit also writes the depth attribute to
# gl_Position.z; the fragment unit loses its gl_FragDepth writes. Any assignment to gl_FragDepth in a fragment
# program, even in a function never called, makes the depth shader-written and switches the early depth test off.
sh="$(dirname "$JAR")/media/shaders"
if [[ -f "$sh/puddles_common.frag.glsl" && -f "$sh/puddles_common.vert.glsl" ]]; then
  osh="$OUT/media/shaders"
  mkdir -p "$osh"
  for q in hq mq lq; do
    sed 's/#include "puddles_common\.vert"/#include "pzopt_puddles_common.vert"/' "$sh/puddles_$q.vert" > "$osh/pzopt_puddles_$q.vert"
    sed 's/#include "puddles_common\.frag"/#include "pzopt_puddles_common.frag"/' "$sh/puddles_$q.frag" > "$osh/pzopt_puddles_$q.frag"
    grep -q pzopt_puddles_common "$osh/pzopt_puddles_$q.vert" && grep -q pzopt_puddles_common "$osh/pzopt_puddles_$q.frag" \
      || { echo "puddles_$q shader entry has no puddles_common include; puddleEarlyZ shaders not generated" >&2; exit 1; }
  done
  cp "$sh/puddles_common.vert.h" "$osh/pzopt_puddles_common.vert.h"
  cp "$sh/puddles_common.frag.h" "$osh/pzopt_puddles_common.frag.h"
  # pzoptDepthShift: the camera jiggle's share of the depth for puddleVbo batches packed without it (PuddleVbo; 0 otherwise)
  sed -e 's/^\(\s*\)vDepth = aFragDepth;/\1vDepth = aFragDepth + pzoptDepthShift;\n\1gl_Position.z = (vDepth * 2.0 - 1.0) * gl_Position.w; \/\/ pzopt: depth from the vertex (puddleEarlyZ, drawn with GL_DEPTH_CLAMP)/' \
      -e 's/^uniform mat4 ModelViewProjection;/uniform mat4 ModelViewProjection;\nuniform float pzoptDepthShift;/' \
    "$sh/puddles_common.vert.glsl" > "$osh/pzopt_puddles_common.vert.glsl"
  grep -v 'gl_FragDepth = vDepth;' "$sh/puddles_common.frag.glsl" > "$osh/pzopt_puddles_common.frag.glsl"
  grep -q 'gl_Position.z = (vDepth' "$osh/pzopt_puddles_common.vert.glsl" && grep -q '^uniform float pzoptDepthShift;' "$osh/pzopt_puddles_common.vert.glsl" \
    && ! grep -q 'gl_FragDepth' "$osh/pzopt_puddles_common.frag.glsl" \
    || { echo "puddles_common shader units changed shape; puddleEarlyZ shaders not generated" >&2; exit 1; }
else
  echo "puddle shaders not found next to the jar; the puddleEarlyZ shaders are not generated" >&2
fi
# Car glass programs for Config.carGlass (media/shaders/pzopt_glass_*): plain copies of the installed game's vehicle
# shaders, so the stock vehicle programs stay exactly the game's (the glass code inflates a program's registers and cut
# every car fragment's speed to a quarter when it lived in them, 2026-10-01) and only these copies get the glass patch at
# load time (pzopt.CarGlass.patchShader); Model.drawVehicle draws them over the windows after the stock draw.
if [[ -f "$sh/vehicle_multiuv.frag" ]]; then
  osh="$OUT/media/shaders"
  mkdir -p "$osh"
  for v in vehicle vehicle_multiuv vehicle_norandom_multiuv vehicle_noreflect vehicle_multiuv_noreflect vehicle_norandom_multiuv_noreflect; do
    for f in "$v.frag" "$v.vert" "${v}_static.vert"; do
      [[ -f "$sh/$f" ]] && cp "$sh/$f" "$osh/pzopt_glass_$f"
      [[ -f "$sh/$f" ]] && cp "$sh/$f" "$osh/pzopt_carwet_$f" # liquidCars: the program over a wet or bloody body (pzopt.LiquidCarsGpu)
    done
  done
else
  echo "vehicle shaders not found next to the jar; the car glass programs are not generated" >&2
fi
# Vision-cone blur split for Config.visBlurReduce (media/shaders/pzopt_visBlurReduce.*, pzopt_visibilityBlur.*), derived
# from the installed game's visibilityBlur shader: its 25-tap sum depends only on the blur-texture texel a screen pixel
# maps to, so pzopt_visBlurReduce runs the stock loop once per blur texel into a float texture and pzopt_visibilityBlur is
# the stock screen pass with the loop replaced by one texelFetch of that sum. The loop is copied verbatim; the build
# fails if the stock shader no longer has it.
if [[ -f "$sh/visibilityBlur.frag" && -f "$sh/visibilityBlur.vert" ]]; then
  osh="$OUT/media/shaders"
  mkdir -p "$osh"
  python3 - "$sh/visibilityBlur.frag" "$osh" <<'PY' || { echo "visibilityBlur shader changed shape; visBlurReduce shaders not generated" >&2; exit 1; }
import re, sys
src = open(sys.argv[1]).read()
out = sys.argv[2]
loop = re.search(r"\n([ \t]*for \(int y = -BLUR_RANGE; y <= BLUR_RANGE; y\+\+\)\s*\{\s*for \(int x = -BLUR_RANGE; x <= BLUR_RANGE; x\+\+\)\s*\{.*?alpha \+= sam\.a;\s*\}\s*\})", src, re.S)
head = src[:src.index("void main()")]
assert loop and "uniform sampler2D depth;" in src and "ivec2 pixel = ivec2(gl_FragCoord.xy / screenSize * texSize);" in src
assert "vec2 maxUV = texSize / TextureSize;" in src and "vec2 pixelStep = vec2(1.0, 1.0) / TextureSize;" in src
# the reduce pass: one fragment per blur texel, the stock loop verbatim, the raw sum out
reduce = head + """void main()
{
    // pzopt: visBlurReduce, the stock screen pass's 25-tap sum for the blur texel this fragment covers
    vec2 maxUV = texSize / TextureSize;
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    vec2 pixelStep = vec2(1.0, 1.0) / TextureSize;
    float alpha = 0.0;
""" + loop.group(1) + """
    colour = vec4(alpha, 0.0, 0.0, 1.0);
}
"""
open(out + "/pzopt_visBlurReduce.frag", "w").write(reduce)
screen = src.replace("uniform sampler2D depth;", "uniform sampler2D depth;\nuniform sampler2D reduced; // pzopt: visBlurReduce", 1)
screen = screen.replace(loop.group(1), "    alpha = texelFetch(reduced, clamp(pixel, ivec2(0), ivec2(texSize) - 1), 0).r; // pzopt: visBlurReduce, the 25-tap sum from pzopt_visBlurReduce", 1)
open(out + "/pzopt_visibilityBlur.frag", "w").write(screen)
PY
  cp "$sh/visibilityBlur.vert" "$osh/pzopt_visBlurReduce.vert"
  cp "$sh/visibilityBlur.vert" "$osh/pzopt_visibilityBlur.vert"
fi
# Horde model draws for Config.hordeBatch (media/shaders/pzopt_horde.*, 2026-10-13): the installed game's basicEffect
# character program with every per-draw uniform turned into a global filled from a draw record in a shader storage
# buffer (and the bone palette read from a second one), so a run of character draws needs one integer uniform each
# instead of ~25 uniforms and a 60-matrix palette. The main() bodies are the game's, verbatim; the build fails if a
# uniform appears that the loader does not fill.
if [[ -f "$sh/basicEffect.vert" && -f "$sh/basicEffect.frag" && -f "$sh/basicEffect_static.vert" ]]; then
  osh="$OUT/media/shaders"
  mkdir -p "$osh"
  python3 - "$sh/basicEffect.vert" "$sh/basicEffect.frag" "$osh" "$sh/basicEffect_static.vert" <<'PY' || { echo "basicEffect shader changed shape; hordeBatch shaders not generated" >&2; exit 1; }
import re, sys
vsrc, fsrc, out = open(sys.argv[1]).read(), open(sys.argv[2]).read(), sys.argv[3]
ssrc = open(sys.argv[4]).read()
STRUCT = """struct PzoptHordeDraw {
	mat4 mvp;
	vec4 tintAlpha;
	vec4 ambientHue;
	vec4 uvDepthScale;
	vec4 misc;
	ivec4 ibase;
	vec4 lightDir[5];
	vec4 lightCol[5];
};
layout(std430, binding = 12) readonly buffer PzoptHordeDraws { PzoptHordeDraw pzoptDraws[]; };
"""
VFILL = {"ModelViewProjection": "d.mvp", "targetDepth": "d.uvDepthScale.z", "DepthBias": "d.misc.x", "UVScale": "d.uvDepthScale.xy",
         "HighResDepthMultiplier": "d.misc.y", "FinalScale": "d.uvDepthScale.w"}
FFILL = {"Alpha": "d.tintAlpha.w", "LightingAmount": "d.misc.z", "TintColour": "d.tintAlpha.xyz", "AmbientColour": "d.ambientHue.xyz",
         "HueChange": "d.ambientHue.w"}
for i in range(5):
    FFILL["Light%dDirection" % i] = "d.lightDir[%d].xyz" % i
    FFILL["Light%dColour" % i] = "d.lightCol[%d].xyz" % i
UNI = re.compile(r"^[ \t]*uniform[ \t]+(\w+)[ \t]+(\w+)(\[\d+\])?[ \t]*(=[^;]*)?;.*$", re.M)
def convert(src, fill, keep, version, header, loadhead):
    if not src.lstrip().startswith(version[0]):
        raise SystemExit("version line changed: " + src.splitlines()[0])
    seen = set()
    def rep(m):
        name = m.group(2)
        if name in keep:
            return m.group(0)
        if name == "MatrixPalette":
            seen.add(name); return "// pzopt: hordeBatch, MatrixPalette from the palette buffer"
        if name not in fill or m.group(3):
            raise SystemExit("unexpected uniform " + name)
        seen.add(name)
        return "%s %s; // pzopt: hordeBatch, from the draw record" % (m.group(1), name)
    body = UNI.sub(rep, src)
    missing = set(fill) - seen
    if missing:
        raise SystemExit("uniforms no longer declared: " + ", ".join(sorted(missing)))
    body = body.replace(version[0], version[1] + "\n" + header, 1)
    load = "void pzoptLoad()\n{\n\tPzoptHordeDraw d = pzoptDraws[" + loadhead[0] + "];\n" + "".join("\t%s = %s;\n" % (k, v) for k, v in fill.items()) + loadhead[1] + "}\n\n"
    m = re.search(r"void main\(\)\s*\{", body)
    if not m:
        raise SystemExit("no main()")
    return body[:m.start()] + load + body[m.start():m.end()] + "\n\tpzoptLoad(); // pzopt: hordeBatch" + body[m.end():]
vhead = STRUCT + "layout(std430, binding = 13) readonly buffer PzoptHordePalette { layout(row_major) mat4 pzoptPalette[]; };\nlayout (location = 15) in int pzoptDrawIndex; // the draw's record: an instanced attribute over 0, 1, 2..., the draw's base instance picks it\nflat out int pzoptDraw;\nint pzoptPaletteBase;\n"
v = convert(vsrc, VFILL, set(), ("#version 330", "#version 430"), vhead, ("pzoptDrawIndex", "\tpzoptPaletteBase = d.ibase.x;\n\tpzoptDraw = pzoptDrawIndex;\n"))
if v.count("MatrixPalette[") != 4:
    raise SystemExit("MatrixPalette indexing changed")
v = v.replace("MatrixPalette[", "pzoptPalette[pzoptPaletteBase + ")
fhead = STRUCT + "flat in int pzoptDraw;\n"
f = convert(fsrc, FFILL, {"Texture"}, ("#version 110", "#version 430 compatibility"), fhead, ("pzoptDraw", ""))
# the fixed-function alpha test (GREATER 0.01, DrawChar's) as a discard: the driver leaves a 4.30 program's output to it
# alone (devHordeCheck: fading zombies wrote depth where the stock program's fragments were dropped)
end = f.rstrip().rfind("}")
if "gl_FragColor" not in f[f.index("void main()"):]:
    raise SystemExit("basicEffect.frag no longer writes gl_FragColor")
f = f[:end] + "\tif (!(gl_FragColor.a > 0.01))\n\t\tdiscard; // pzopt: hordeBatch, the stock draw's alpha test (GL_GREATER 0.01)\n" + f[end:]
# the static variant (an attached item: one transform instead of the palette; the record's palette base points at it)
SFILL = dict(VFILL)
SFILL["transform"] = "pzoptPalette[d.ibase.x]"
sv = convert(ssrc, SFILL, set(), ("#version 330", "#version 430"), vhead, ("pzoptDrawIndex", "\tpzoptPaletteBase = d.ibase.x;\n\tpzoptDraw = pzoptDrawIndex;\n"))
open(out + "/pzopt_horde_static.vert", "w").write(sv)
open(out + "/pzopt_horde.vert", "w").write(v)
open(out + "/pzopt_horde.frag", "w").write(f)
# hordeBatchUnits (horde round 2, 2026-10-14): the same programs with the character texture taken from a sampler array,
# the draw record's unit (ibase.y) picking the element: a batch run binds its textures in chunks of up to 16 units
# instead of one bind before every draw (the index is dynamically uniform: one record a draw)
if f.count("uniform sampler2D Texture;") != 1:
    raise SystemExit("basicEffect.frag's Texture sampler changed")
fu = f.replace("uniform sampler2D Texture;", "uniform sampler2D pzoptTex[16]; // pzopt: hordeBatchUnits, the run's textures by unit\nint pzoptUnit; // pzopt: hordeBatchUnits, from the draw record\n#define Texture pzoptTex[pzoptUnit]")
fu = fu.replace("\tPzoptHordeDraw d = pzoptDraws[pzoptDraw];\n", "\tPzoptHordeDraw d = pzoptDraws[pzoptDraw];\n\tpzoptUnit = d.ibase.y;\n", 1)
if "pzoptUnit = d.ibase.y" not in fu:
    raise SystemExit("hordeBatchUnits: pzoptLoad not found")
open(out + "/pzopt_hordeu_static.vert", "w").write(sv)
open(out + "/pzopt_hordeu.vert", "w").write(v)
open(out + "/pzopt_hordeu.frag", "w").write(fu)
PY
else
  echo "basicEffect shaders not found next to the jar; the hordeBatch shaders are not generated" >&2
fi

# Extract the stock copies of the overridden classes for comparison.
patterns=()
for c in "${OVERRIDES[@]}"; do patterns+=("$c.class" "$c\$*.class"); done
( cd "$BUILD/stock" && for pat in "${patterns[@]}"; do unzip -q -o "$JAR" "$pat" || [[ $? -eq 11 ]]; done )  # 11 = pattern matched nothing (a class without inner classes)

# Every class file the jar has for an override must exist in our output too,
# otherwise the loose top-level class would load against the jar's inner class.
missing=0
while IFS= read -r f; do
  [[ -f "$OUT/$f" ]] || { echo "MISSING from build: $f" >&2; missing=1; }
done < <(cd "$BUILD/stock" && find . -name '*.class' | sed 's|^\./||' | sort)
[[ $missing -eq 0 ]]

# Structural check: every member other game classes can link against
# (everything but private) must still exist with the same descriptor in our
# build. Added members are fine; removed or changed ones would break linking.
# (-UsePerfData: a JVM warning about a locked /tmp/hsperfdata file goes to stdout and read as a changed member)
# `synchronized` is an implementation attribute (ACC_SYNCHRONIZED), not part of a member's linkage, so javap
# printing it must not read as a changed signature: the locked FMODSoundEmitter and StatisticsManager methods
# otherwise fail this check as "stock members missing or changed" on a clean tree (reported on PR #35, where
# all 20 FMODSoundEmitter members showed as SIGNATURE MISMATCH on Linux). The locked sets themselves are
# pinned at the bytecode level by EmitterDeferTest and StatisticsLockTest.
# ACC_NATIVE is not part of the linkage either: LightingJNI's native methods are plain methods in our build that
# dispatch to the library's or to pzopt.LightEngine (lightEngine, 2026-12-26). Only for that class.
sig() { javap -J-XX:-UsePerfData -J-Xlog:disable -p -cp "$1" "$2" 2>/dev/null | grep -vE '^\s*(private|Compiled from|})' | grep -v 'lambda\$' | sed -E 's/ synchronized / /' | sort; }
for c in "${OVERRIDES[@]}"; do
  cls="${c//\//.}"
  if [[ "$c" == zombie/iso/LightingJNI ]]; then
    missing_members=$(comm -23 <(sig "$BUILD/stock" "$cls" | sed 's/ native / /' | sort) <(sig "$OUT" "$cls" | sed 's/ native / /' | sort))
  else
    missing_members=$(comm -23 <(sig "$BUILD/stock" "$cls") <(sig "$OUT" "$cls"))
  fi
  if [[ -n "$missing_members" ]]; then
    echo "SIGNATURE MISMATCH in $cls — stock members missing or changed in build:" >&2
    echo "$missing_members" | head -20 >&2
    exit 1
  fi
done

# Bytecode parity (2026-09-23): every override method without a pzopt edit must compile to what the jar has.
# Vineflower mis-renders compile fine (the parking-lot loop that spawned one row of cars, a float divide for a
# double one); scripts/bytecode-audit.py catches them. A mismatch is a decompiler bug to fix in src/overrides,
# or an unmarked edit that needs its `// pzopt:` marker.
python3 "$REPO/scripts/bytecode-audit.py" --classes "$OUT" --stock "$BUILD/stock" --src "$SRC/overrides" \
  || { echo "BYTECODE AUDIT FAILED: see the MISMATCH lines above (scripts/CLAUDE.md, bytecode-audit.py)" >&2; exit 1; }

# Record what we built against. The overrides read this at runtime and
# disable themselves if the loaded game's revision differs.
# the edited override methods and the switches each reads, for pzopt.ModCompat (Java mods patching our classes)
python3 "$REPO/scripts/override-methods.py" "$OUT/pzopt"
revision=$(javap -constants -cp "$JAR" zombie.GitVersion | sed -n 's/.*REVISION = "\([^"]*\)".*/\1/p')
[[ -n "$revision" ]] || { echo "could not read zombie.GitVersion.REVISION from jar" >&2; exit 1; }
jar_sha=$(sha256sum "$JAR" | cut -d' ' -f1)
{
  echo "# generated by scripts/build.sh $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "revision=$revision"
  echo "jar.sha256=$jar_sha"
  echo "jar.size=$(stat -c %s "$JAR")"
  echo "release=$RELEASE"
  # what this build is, for the in-game updater (pzopt.Updater): the short commit the release tag
  # b<version>-<yyyymmdd>-<hhmm>-<commit> carries ("-dirty" when src/ has uncommitted changes) and the build time. A version
  # branch's zip (scripts/versions.conf) goes into the release of a master commit: release.sh --for passes that commit, so
  # commit= equals the tag's and the updater does not offer the release it came from again; source= is the branch's own commit.
  # A build on a laptop (harness/queue.sh submit build) has no git: the desktop passes both (PZOPT_GIT_HEAD, PZOPT_GIT_DIRTY).
  dirty=$( [[ -n "$(git -C "$REPO" status --porcelain -- src scripts/build.sh 2>/dev/null)" ]] && echo -dirty || true )
  head=$(git -C "$REPO" rev-parse --short HEAD 2>/dev/null || echo unknown)
  if [[ -n "${PZOPT_GIT_HEAD:-}" ]]; then head="$PZOPT_GIT_HEAD"; dirty="${PZOPT_GIT_DIRTY:-}"; fi
  echo "commit=${PZOPT_RELEASE_COMMIT:-$head}$dirty"
  echo "source=$head$dirty"
  echo "built=$(date -u +%s)"
  echo "overrides=$(IFS=,; echo "${OVERRIDES[*]}")"
  # sha256 of each stock class we shadow, so a same-revision hotfix is caught too
  while IFS= read -r f; do
    echo "stock.$(echo "$f" | tr '/$' '._' | sed 's/\.class$//')=$(sha256sum "$BUILD/stock/$f" | cut -d' ' -f1)"
  done < <(cd "$BUILD/stock" && find . -name '*.class' | sed 's|^\./||' | sort)
} > "$OUT/pzopt/build-info.properties"

n=$(find "$OUT" -name '*.class' | wc -l)
echo "built $n class files into build/classes for game revision $revision"

# The game's integrity report must keep running (42.22.1 on, docs/findings-signed-jar-2026-11-04.md). MainScreenState's main
# carries pzopt edits, so the bytecode audit skips it: this is the check that the merge kept the report's start.
if unzip -Z1 "$JAR" zombie/core/IntegrityReport.class >/dev/null 2>&1; then
  for c in "${OVERRIDES[@]}"; do
    [[ "$c" != zombie/core/IntegrityReport* ]] || { echo "$c must not be overridden: it is the game's integrity report" >&2; exit 1; }
  done
  javap -J-XX:-UsePerfData -J-Xlog:disable -p -c -cp "$OUT:$JAR" zombie.gameStates.MainScreenState | grep 'zombie/core/IntegrityReport.collectInBackground' >/dev/null \
    || { echo "the MainScreenState override does not start the game's IntegrityReport as the jar does" >&2; exit 1; }
  [[ ! -f "$OUT/zombie/core/IntegrityReport.class" ]] || { echo "build/classes holds a zombie/core/IntegrityReport.class" >&2; exit 1; }
fi

# A signed jar (42.22.1 on): unsigned classes in its packages stop the game before main, so ours leave the class path root
# for pzopt/overrides/ and src/agent's Java agent supplies them when the jar's classes load. An unsigned jar builds as before.
if unzip -Z1 "$JAR" 'META-INF/*' 2>/dev/null | grep -E '^META-INF/[^/]+\.SF$' >/dev/null; then
  echo "projectzomboid.jar is signed: the overrides load through the agent"
  ( cd "$OUT" && find . -name '*.class' -not -path './pzopt/*' -not -path './media/*' | sed 's|^\./||' ) | while IFS= read -r f; do
    mkdir -p "$OUT/pzopt/overrides/$(dirname "$f")"
    mv "$OUT/$f" "$OUT/pzopt/overrides/$f"
  done
  find "$OUT" -mindepth 1 -type d -empty -not -path "$OUT/pzopt/*" -delete
  rm -rf "$BUILD/agent"; mkdir -p "$BUILD/agent/classes" "$OUT/pzopt/agent"
  javac --release "$RELEASE" -nowarn -Xlint:-options -g -d "$BUILD/agent/classes" "$SRC"/agent/pzoptagent/*.java
  printf 'Premain-Class: pzoptagent.Agent\n' > "$BUILD/agent/manifest.txt"
  # the same bytes on every machine and in every build of the same classes: one date, not compressed
  jar --create --file "$OUT/pzopt/agent/pzopt-agent.jar" --manifest "$BUILD/agent/manifest.txt" --no-compress --date=2026-01-01T00:00:00Z -C "$BUILD/agent/classes" .
  # The conditions pass (2026-12-17): src/branches holds the new methods for game classes we do not replace. Only their pzoptBr members are ever used: the
  # agent puts them into the jar's own class when -Dpzopt.branch asks for it. The tool builds and verifies every form and lists the sizes.
  if [[ -d "$SRC/branches" ]]; then
    mkdir -p "$OUT/pzopt/branches"
    mapfile -t branch_sources < <(find "$SRC/branches" -name '*.java' | sort)
    javac --release "$RELEASE" -nowarn -Xlint:-options -parameters -g -cp "$OUT:$OUT/pzopt/overrides:$JAR" -d "$OUT/pzopt/branches" "${branch_sources[@]}"
    java -cp "$BUILD/agent/classes:$OUT:$OUT/pzopt/overrides:$JAR" pzoptagent.Branches "$OUT/pzopt" "$JAR" > "$BUILD/branch-forms.tsv" \
      || { grep '^ERROR' "$BUILD/branch-forms.tsv" | head -40 >&2; echo "BRANCH FORMS FAILED" >&2; exit 1; }
    tail -1 "$BUILD/branch-forms.tsv"
    find "$OUT/pzopt/branches" -name '*.class' | while IFS= read -r f; do grep -q pzoptBr "$f" || rm -f "$f"; done
  fi
  # Windows: Steam starts ProjectZomboid64.exe from the game folder, where Windows does not find java.dll / jli.dll for the
  # agent's instrument.dll, and the JVM exits before console.txt. pzopt-launch.cmd (tieeeeen1994's fix, src/launch/) puts
  # jre64\bin on PATH for one launch; the player sets it as the Steam launch option. A release file like the uninstallers.
  cp "$SRC/launch/pzopt-launch.cmd" "$OUT/"
fi
