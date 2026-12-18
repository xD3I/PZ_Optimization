-- pzopt harness: per-action A/B of the loop items (loop pass, 2026-12-18).
--
-- ui_script=loopab   loopab_at (6) s after the player exists, every action below is played 1 + 2 * loopab_reps (12) times:
--                    one warm-up (items on, state "warm"), then loopab_reps times with the action's loop items on and as
--                    many off, in the order on off off on on off ... (ABBA: a drift along the run weighs both alike).
--                    Before each repetition the script asks pzopt.LoopActionAb for the state (getPerformance():pzoptLoopAbSet)
--                    and waits until a frame start has applied it, then loopab_settle (3) frames; the action's Lua call is
--                    timed with the microsecond clock (one "call" row), a window that stays open is then held for loopab_hold
--                    (30) whole frames (one row per frame, wall time), and the action is undone (not timed). Rows go to
--                    Zomboid/pzopt-loopab.out (copied into the run folder); harness/loopab.py compares on against off.
--                    Needs --prop devLoopActionKeys=<the ids, or all> and the ids on in --prop loops=; without
--                    devLoopActionKeys every repetition runs as the run's constants (state "fixed": two-run comparisons).
--   loopab_actions=a,b   only these actions (names below; default all)
--   loopab_gap_ms (300)  pause between repetitions
--   ui_quit=true         quit the game when the script is done
-- With mechanics=1 (pzopt.LoopRigs, B318) this file also opens the mechanics window of the car the rig parked.

local FLAG_FILE = "pzopt-harness.txt"

local function readFlags()
    local reader = getFileReader(FLAG_FILE, false)
    if not reader then return nil end
    local flags = {}
    while true do
        local line = reader:readLine()
        if line == nil then break end
        local k, v = string.match(line, "^%s*([%w_]+)%s*=%s*(.-)%s*$")
        if k then flags[k] = v end
    end
    reader:close()
    return flags
end

local function perf() return getPerformance() end
local function micros() return perf():pzoptMicros() end
local function say(s) print("[pzopt-loopab] " .. s) end

local function pressKey(id)
    local key = getCore():getKey(id)
    triggerEvent("OnKeyStartPressed", key)
    triggerEvent("OnKeyPressed", key)
end

local S = {}

local function craftWindow() return ISEntityUI.GetWindowInstance(0, "HandcraftWindow") end
local function craftPanel() local w = craftWindow(); return w and w.handCraftPanel end
local function closeCraft()
    local w = craftWindow()
    if w then w:close(); w:removeFromUIManager() end
end
local function openCraft() if not craftWindow() then ISEntityUI.OpenHandcraftWindow(getPlayer(), nil) end end
local function closeBuild()
    local w = ISEntityUI.GetWindowInstance(0, "BuildWindow")
    if w then w:close(); w:removeFromUIManager() end
end
local function mapShown() return ISWorldMap_instance ~= nil and ISWorldMap_instance:isVisible() end
local function closeMap() if mapShown() then ISWorldMap_instance:close() end end
local function closeMenu() if S.menu then S.menu:closeAll(); S.menu = nil end end

local WORDS = { "plank", "nail", "rag", "water", "knife", "screw", "log", "sheet", "bottle", "meat", "cloth", "metal" }

local function recipeAt(k)
    local all = ScriptManager.instance:getAllCraftRecipes()
    if not all or all:size() == 0 then return nil end
    return all:get((k * 37) % all:size())
end

local function inventoryItem(k)
    local items = getPlayer():getInventory():getItems()
    local n = items:size()
    for i = 0, n - 1 do
        local it = items:get((k + i) % n)
        if not it:isEquipped() and not instanceof(it, "InventoryContainer") then return it end
    end
    return nil
end

local function worldObjects(player)
    local out = {}
    local sq = player:getCurrentSquare()
    if not sq then return out end
    for dx = -1, 1 do
        for dy = -1, 1 do
            local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
            if s then
                local objs = s:getObjects()
                for i = 0, objs:size() - 1 do table.insert(out, objs:get(i)) end
            end
        end
    end
    return out
end

local LONG_TEXT = nil
local function longText()
    if LONG_TEXT then return LONG_TEXT end
    local parts, line = {}, {}
    for i = 1, 600 do
        table.insert(line, WORDS[(i * 7) % #WORDS + 1])
        if #line >= 14 then table.insert(parts, table.concat(line, " ")); line = {} end
    end
    LONG_TEXT = table.concat(parts, "\n")
    return LONG_TEXT
end

-- name, ids (the loop items the action reaches), fn (timed), pre / post (not timed), hold (rows of whole frames with the
-- window open), waitFor (a second call row "<shown>" when it holds), finish (after the last repetition), settle (frames)
local ACTIONS = {
    { name = "craft_open", ids = "B1097,B1087,B1107,B1104,B1105,B1090,B1102,B1582,R3,B1588",
      pre = closeCraft, fn = function() ISEntityUI.OpenHandcraftWindow(getPlayer(), nil) end,
      hold = "craft_frames", post = closeCraft },
    { name = "craft_search", ids = "B1087,B1097,B1102,B1090",
      pre = openCraft, settle = 12,
      fn = function(k) craftPanel():setRecipeFilter(WORDS[k % #WORDS + 1], (k % 2 == 0) and "InputName" or "OutputName") end,
      hold = "craft_search_frames",
      post = function() local p = craftPanel(); if p then p:setRecipeFilter("", nil) end end, finish = closeCraft },
    { name = "craft_select", ids = "B1107,B1097,B1104,B1582",
      pre = openCraft, settle = 12,
      fn = function(k) local r = recipeAt(k); if r then craftPanel().logic:setRecipe(r) end end,
      hold = "craft_select_frames", finish = closeCraft },
    { name = "build_open", ids = "B1097,B1102,B1582,R3,B1588",
      pre = closeBuild, fn = function() ISEntityUI.OpenBuildWindow(getPlayer()) end,
      hold = "build_frames", post = closeBuild },
    { name = "ctx_item", ids = "B1105,B1578,B1558",
      fn = function(k)
          local pane = getPlayerInventory(0).inventoryPane
          local it = inventoryItem(k)
          if it then S.menu = ISInventoryPaneContextMenu.createMenu(0, true, { it }, pane:getAbsoluteX() + 64, pane:getAbsoluteY() + 40) end
      end, post = closeMenu },
    { name = "ctx_world", ids = "B1578",
      fn = function()
          S.menu = ISWorldObjectContextMenu.createMenu(0, worldObjects(getPlayer()), getCore():getScreenWidth() / 2, getCore():getScreenHeight() / 2)
      end, post = closeMenu },
    { name = "map_open", ids = "B1649,B1640,R3,B1588",
      pre = closeMap, fn = function() pressKey(KeybindId.MAP) end,
      waitFor = mapShown, shown = "map_shown", hold = "map_frames", post = closeMap },
    { name = "text_box", ids = "B1590,B1582,R3,B1588",
      fn = function()
          local box = ISTextEntryBox:new(longText(), 120, 120, 640, 420)
          box:initialise(); box:instantiate(); box:setMultipleLine(true); box:setMaxLines(2000); box:addToUIManager()
          S.box = box
      end,
      hold = "textbox_frames", post = function() if S.box then S.box:removeFromUIManager(); S.box = nil end end },
    { name = "inv_weight", ids = "S4",
      fn = function() local p = getPlayer(); for _ = 1, 50 do p:getInventoryWeight() end end },
    { name = "model_reset", ids = "B654", fn = function() getPlayer():resetModel() end },
    { name = "model_reset_zombies", ids = "B654",
      fn = function()
          local p, list, n = getPlayer(), getCell():getZombieList(), 0
          for i = 0, list:size() - 1 do
              local z = list:get(i)
              if n < 20 and z:DistToSquared(p) < 225 then z:resetModel(); n = n + 1 end
          end
          S.resetZombies = n
      end },
}

local rig = nil -- nil = flags not read, false = off

local function stateOf(i)
    if i == 0 then return "warm" end
    return (math.floor(i / 2) % 2 == 1) and "off" or "on"
end

local function start(now, flags)
    local only = nil
    if (flags.loopab_actions or "") ~= "" then
        only = {}
        for n in string.gmatch(flags.loopab_actions, "[^,]+") do only[n] = true end
    end
    local list = {}
    for _, a in ipairs(ACTIONS) do if not only or only[a.name] then table.insert(list, a) end end
    local keys = perf():pzoptLoopAbKeys()
    rig = { flags = flags, list = list, ai = 1, i = 0, phase = "begin", fixed = keys == "",
        reps = tonumber(flags.loopab_reps) or 12, hold = tonumber(flags.loopab_hold) or 30,
        settle = tonumber(flags.loopab_settle) or 3, gapMs = tonumber(flags.loopab_gap_ms) or 300,
        startMs = now + (tonumber(flags.loopab_at) or 6) * 1000, logMs = now }
    say("on: keys=" .. (keys == "" and "(none: state fixed)" or keys) .. " actions=" .. #list .. " reps=" .. rig.reps .. " per state, hold="
        .. rig.hold .. " frames")
end

local function step(now)
    local a = rig.list[rig.ai]
    if not a then
        say("done")
        perf():pzoptLoopAbDone()
        local quit = rig.flags.ui_quit == "true"
        rig = false
        if quit then PzoptHarnessQuit() end
        return
    end
    local total = rig.fixed and rig.reps or 2 * rig.reps
    local state = rig.fixed and (rig.i == 0 and "warm" or "fixed") or stateOf(rig.i)
    if now - rig.logMs >= 5000 then
        rig.logMs = now
        say(string.format("t=%d action=%s rep=%d/%d state=%s phase=%s", now, a.name, rig.i, total, state, rig.phase))
    end
    local ph = rig.phase
    if ph == "begin" then
        if not rig.fixed then
            local why = perf():pzoptLoopAbSet(a.ids, state ~= "off")
            if why ~= "" and not a.warned then a.warned = true; say(a.name .. ": " .. why) end
        end
        rig.phase = "ready"
    elseif ph == "ready" then
        if rig.fixed or perf():pzoptLoopAbReady() then
            if a.pre then local ok, err = pcall(a.pre, rig.i); if not ok then say(a.name .. " pre error " .. tostring(err)) end end
            rig.wait = a.settle or rig.settle
            rig.phase = "settle"
        end
    elseif ph == "settle" then
        rig.wait = rig.wait - 1
        if rig.wait <= 0 then rig.phase = "run" end
    elseif ph == "run" then
        local t0 = micros()
        local ok, err = pcall(a.fn, rig.i)
        local us = micros() - t0
        if not ok then say(a.name .. " error " .. tostring(err)) end
        perf():pzoptLoopAbCall(a.name, rig.i, state, us)
        rig.t0, rig.state = t0, state
        if a.waitFor then rig.phase = "wait"; rig.timeoutMs = now + 15000
        elseif a.hold then perf():pzoptLoopAbHold(a.hold, rig.i, state, rig.hold); rig.phase = "hold"
        else rig.phase = "post" end
    elseif ph == "wait" then
        local ok, shown = pcall(a.waitFor)
        if ok and shown then
            perf():pzoptLoopAbCall(a.shown, rig.i, rig.state, micros() - rig.t0)
            if a.hold then perf():pzoptLoopAbHold(a.hold, rig.i, rig.state, rig.hold); rig.phase = "hold" else rig.phase = "post" end
        elseif now > rig.timeoutMs then
            say(a.name .. ": " .. a.shown .. " not reached in 15 s")
            rig.phase = "post"
        end
    elseif ph == "hold" then
        if not perf():pzoptLoopAbHolding() then rig.phase = "post" end
    elseif ph == "post" then
        if a.post then local ok, err = pcall(a.post, rig.i); if not ok then say(a.name .. " post error " .. tostring(err)) end end
        rig.nextMs = now + rig.gapMs
        rig.phase = "gap"
    elseif ph == "gap" then
        if now >= rig.nextMs then
            rig.i = rig.i + 1
            if rig.i > total then
                if a.finish then pcall(a.finish) end
                if a.name == "model_reset_zombies" then say("model_reset_zombies: " .. tostring(S.resetZombies) .. " zombies a repetition") end
                rig.ai = rig.ai + 1
                rig.i = 0
            end
            rig.phase = "begin"
        end
    end
end

local function tick()
    if rig == false then return end
    if not getPlayer() then return end
    local now = getTimestampMs()
    if rig == nil then
        local flags = readFlags()
        if not flags or flags.ui_script ~= "loopab" then rig = false; return end
        start(now, flags)
        return
    end
    if now < rig.startMs then return end
    step(now)
end

-- mechanics=1 (pzopt.LoopRigs, B318): the mechanics window of the car beside the player, open for the whole run
local mech = nil
local function mechTick()
    if mech == false then return end
    local now = getTimestampMs()
    if mech == nil then
        local f = readFlags()
        local v = f and f.mechanics or ""
        if v == "" or v == "0" or v == "false" then mech = false; return end
        mech = { nextMs = now + 6000 }
        return
    end
    if now < mech.nextMs then return end
    mech.nextMs = now + 1000
    local p = getPlayer()
    if not p or not p:getCurrentSquare() then return end
    local ui = getPlayerMechanicsUI(0)
    if not ui then return end
    if ui:isReallyVisible() then pzoptLoopRigMechanicsOpen = true; return end
    pzoptLoopRigMechanicsOpen = false
    local sq, best, bestD = p:getCurrentSquare(), nil, 1000
    for dx = -8, 8 do
        for dy = -8, 8 do
            local s = getCell():getGridSquare(sq:getX() + dx, sq:getY() + dy, sq:getZ())
            local v = s and s:getVehicleContainer()
            if v and dx * dx + dy * dy < bestD then best, bestD = v, dx * dx + dy * dy end
        end
    end
    if not best then return end
    ui.vehicle = best
    ui.usedHood = nil
    ui:initParts()
    ui:setVisible(true)
    ui:addToUIManager()
    if not mech.said then mech.said = true; print("[pzopt-loopab] mechanics window opened on " .. tostring(best:getScriptName())) end
end

Events.OnTickEvenPaused.Add(function()
    local ok, err = pcall(tick)
    if not ok then print("[pzopt-loopab] rig error " .. tostring(err)); rig = false end
    local ok2, err2 = pcall(mechTick)
    if not ok2 then print("[pzopt-loopab] mechanics window error " .. tostring(err2)); mech = false end
end)
