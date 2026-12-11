-- Harness runs only: harness/run.sh and run-mac.sh copy this file into the game's own media/lua/client/ and remove it when
-- the run ends. Without Zomboid/Lua/pzopt-harness.txt (a run's flag file) it does nothing.
--
-- Why it is not in the harness mod (2026-12-10, 42.23.0-RC3): LuaManager.disallowModCallers now refuses a call when any
-- mod function is on the Lua stack (RC2 looked at the nearest Lua frame only), and MainScreen.continueLatestSaveAux calls
-- getSaveInfo, which mods may not call: "LuaManager$GlobalObject.getSaveInfo is not available to mods (mod pzopt-harness)"
-- and the run stayed at the main menu. The harness mod therefore only asks (PzoptHarnessContinue); the Continue runs here,
-- from this file's own event handler. The conversion-prompt wrapper is here for the same reason: a wrapper in the mod is
-- itself a mod function on the stack.

require "OptionScreens/MainScreen"

-- 42.23.0-RC4: getFileReader is for mods only (it throws here), and a stock run has none of our Java to read with. The
-- harness mod reads the flag file when it loads, after this file, and says so in PzoptHarnessInRun; everything below asks
-- for it when it runs, so a copy of this file left behind by a killed run changes nothing in a player's game.
local flag = GameFile and "PzoptHarnessInRun"
if not flag then
    local reader = getFileReader("pzopt-harness.txt", false)
    if not reader then return end
    flag = reader:readLine()
    reader:close()
end
if not flag or flag == "" then return end

PzoptHarnessTrusted = true

-- 42.23 (2026-12-03): continueLatestSaveAux asks "This save needs to be converted" (a modal waiting for YES) when the
-- save's worldVersion is below the game's, and asks again after the Lua reset for the save's mod set. The game converts
-- the bench save on load anyway (WorldConverter), so a run answers YES. Older builds ignore the extra argument.
if MainScreen and MainScreen.continueLatestSaveAux and not MainScreen.pzoptSkipConvertPrompt then
    local aux = MainScreen.continueLatestSaveAux
    MainScreen.continueLatestSaveAux = function(fromResetLua, ...)
        if GameFile and not PzoptHarnessInRun then return aux(fromResetLua, ...) end
        return aux(fromResetLua, false)
    end
    MainScreen.pzoptSkipConvertPrompt = true
end

Events.OnFETick.Add(function()
    local req = PzoptHarnessContinue
    if not req then return end
    PzoptHarnessContinue = nil
    MainScreen.continueLatestSave(req.mode, req.world)
end)
