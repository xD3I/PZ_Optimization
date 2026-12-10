-- Restart & continue (maintainer, 2026-12-06): the PZ Optimization screen's RESTART & CONTINUE (pzopt_mainscreen_menu.lua,
-- PzoptMainMenu:restartNow) writes the loaded game's mode and save folder to Zomboid/Lua/pzopt-continue.txt, then restarts
-- the game through pzopt.Restart with the stock quit to desktop (which saves the world first). Here, in the next process,
-- the main menu reads the marker once, empties it before anything else (a load that fails must not loop) and opens that
-- save the way the main menu's Continue does (MainScreen.continueLatestSave: mods of the save, the conversion prompt).
-- A marker older than MAX_AGE_S (a restart that never came) is dropped.

local MARK = "pzopt-continue.txt"
local MAX_AGE_S = 600

local state = { checked = false }

local function readMark()
    local r = getFileReader(MARK, false)
    if not r then return nil end
    local t, mode, world = r:readLine(), r:readLine(), r:readLine()
    r:close()
    if not t or t == "" then return nil end
    return { t = tonumber(t), mode = mode, world = world }
end

local function clearMark()
    pcall(function()
        local w = getFileWriter(MARK, true, false)
        w:close()
    end)
end

local function tick(self)
    if state.checked or self.inGame or (self.delay or 0) > 0 then return end
    if self.bottomPanel and not self.bottomPanel:isVisible() then return end -- another screen (click to start, a dialog) is up
    state.checked = true
    -- a harness run (harness/run.sh's flag file) starts its own bench save and never loads a player's: leave the marker
    local hr = getFileReader("pzopt-harness.txt", false)
    if hr then
        local line = hr:readLine()
        hr:close()
        if line and line ~= "" then return end
    end
    local m = readMark()
    if not m then return end
    clearMark()
    local age = m.t and (getTimestamp() - m.t) or math.huge
    if age < 0 or age > MAX_AGE_S or not m.mode or m.mode == "" or not m.world or m.world == "" then
        print("[pzopt] restart & continue: marker dropped (" .. tostring(m.mode) .. "/" .. tostring(m.world) .. ", " .. tostring(age) .. " s old)")
        return
    end
    print("[pzopt] restart & continue: loading " .. m.mode .. "/" .. m.world)
    local ok, err = pcall(MainScreen.continueLatestSave, m.mode, m.world)
    if not ok then print("[pzopt] restart & continue: could not load the save: " .. tostring(err)) end
end

local function install()
    if not MainScreen or MainScreen.pzoptRestartContinue then return end
    MainScreen.pzoptRestartContinue = true
    -- the menu's own frame event, not MainScreen.prerender: 42.23.0-RC3 refuses the Continue (getSaveInfo) when a mod
    -- function is anywhere on the Lua stack, and a mod that wraps MainScreen.prerender would be
    Events.OnFETick.Add(function()
        if not MainScreen.instance then return end
        local ok, err = pcall(tick, MainScreen.instance)
        if not ok then
            state.checked = true
            print("[pzopt] restart & continue: " .. tostring(err))
        end
    end)
end

install()
Events.OnGameBoot.Add(install)
