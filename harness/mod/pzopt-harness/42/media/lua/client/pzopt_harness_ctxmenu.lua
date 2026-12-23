-- pzopt harness: right-click menu rig (2026-12-23, "freezes of seconds on a right click with 600 mods").
--
-- Flags (harness/run.sh --flag, read from ~/Zomboid/Lua/pzopt-harness.txt):
--   ctxmenu=100,400,1600     open the world menu and the inventory menu with that many options added by "mods": handlers on
--                            OnFillWorldObjectContextMenu / OnFillInventoryObjectContextMenu that each add ten options of
--                            the menu, one with a submenu of five and two with tooltips
--   ctxmenu_delay=4          seconds after the player exists
--   ctxmenu_reps=5           openings per level and way (the first of each level is a warm-up and not counted)
--   ctxmenu_ab=true          both ways within the run: the game's ISContextMenu.calcWidth ("game") and the one in place ("fast":
--                            PZ Optimization's, or another mod's over it, then PZ Optimization's alone too as "ours")
--   ctxmenu_check=true       (with ctxmenu_ab) the comparison: PARITY cases below, each menu built both ways, every number and
--                            option of the menu tree compared
--   ctxmenu_max_ms=12000     a level whose opening took longer is the last one of its way
-- Lines: "[pzopt-ctx] open menu=world way=game n=400 options=<root options> all=<with submenus> rep= us=<createMenu>",
-- "[pzopt-ctx] parts ..." (one more opening with the parts timed: width = calcWidth, size = calcHeight / setWidth / setHeight,
-- submenu = getNew, tooltip = addToolTip, handlers = everything inside the event, game = the rest of createMenu, draw = the
-- mean render of the open menu) and "[pzopt-ctx] parity <case> same|DIFFERENT".

local FLAG_FILE = "pzopt-harness.txt"

local function readFlags()
    local reader = getFileReader(FLAG_FILE, false)
    if not reader then return {} end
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

local function us() return getPerformance():pzoptMicros() end
local function log(s) print("[pzopt-ctx] " .. s) end

local active = 0 -- handlers that add something now
local T = {}     -- timed parts of the opening
local rig = nil  -- nil = flags not read, false = off

local VERBS = { "Inspect", "Take apart", "Repair with tools", "Clean", "Paint", "Pack", "Move to the vehicle", "Rename", "Lock", "Salvage the metal parts of" }
local THINGS = { "crate", "wooden shelf", "generator", "military locker", "bed", "sink", "radio", "engine block", "sheet metal wall", "campfire" }
local function nothing() end

-- one "mod": ten options, a submenu of five, two tooltips
local function fill(k, context)
    for j = 1, 10 do
        local o = context:addOption(VERBS[j] .. " " .. THINGS[(k + j) % 10 + 1] .. " (mod " .. k .. ")", k, nothing, j)
        if j == 3 or j == 7 then
            local t = ISWorldObjectContextMenu.addToolTip()
            t:setName("Mod " .. k)
            t.description = "What this option does, in a line or two <LINE> and the materials it needs."
            o.toolTip = t
            o.notAvailable = j == 7
        elseif j == 5 then
            local sub = ISContextMenu:getNew(context)
            context:addSubMenu(o, sub)
            for i = 1, 5 do sub:addOption("Colour " .. i .. " of mod " .. k, k, nothing, i) end
        end
    end
end

local registered = 0
local function register(n)
    while registered < n do
        registered = registered + 1
        local k = registered
        Events.OnFillWorldObjectContextMenu.Add(function(player, context) if k <= active then fill(k, context) end end)
        Events.OnFillInventoryObjectContextMenu.Add(function(player, context) if k <= active then fill(k, context) end end)
    end
end

local function worldObjects()
    local out = {}
    local sq = getPlayer():getCurrentSquare()
    for i = 0, sq:getObjects():size() - 1 do table.insert(out, sq:getObjects():get(i)) end
    return out
end

local OPEN = {
    world = function() return ISWorldObjectContextMenu.createMenu(0, worldObjects(), getCore():getScreenWidth() / 2, getCore():getScreenHeight() / 2) end,
    inventory = function()
        local items = getPlayer():getInventory():getItems()
        return ISInventoryPaneContextMenu.createMenu(0, true, { items:get(0) }, 300, 200)
    end,
}

local function close(menu) if menu and type(menu) == "table" then menu:hideAndChildren() end end

local function setWay(way)
    if not rig.ab then return end
    ISContextMenu.calcWidth = way == "game" and PzoptContextMenu.vanilla or way == "ours" and PzoptContextMenu.fast or rig.installed
end

local function timed(name, fn)
    return function(...)
        local t0 = us()
        local a, b, c = fn(...)
        T[name] = (T[name] or 0) + us() - t0
        T[name .. "_n"] = (T[name .. "_n"] or 0) + 1
        return a, b, c
    end
end

local PARTS = { { "width", "calcWidth" }, { "size", "calcHeight" }, { "size", "setWidth" }, { "submenu", "getNew" }, { "draw", "render" } }
local kept = nil
local function timeParts(on)
    if on and not kept then
        kept = {}
        for _, p in ipairs(PARTS) do
            kept[p[2]] = { rawget(ISContextMenu, p[2]) }
            ISContextMenu[p[2]] = timed(p[1], ISContextMenu[p[2]])
        end
        kept.tip = ISWorldObjectContextMenu.addToolTip
        ISWorldObjectContextMenu.addToolTip = timed("tooltip", kept.tip)
    elseif not on and kept then
        for _, p in ipairs(PARTS) do ISContextMenu[p[2]] = kept[p[2]][1] end
        ISWorldObjectContextMenu.addToolTip = kept.tip
        kept = nil
    end
end

-- the first and the last handler of each event: the time between them is the event's
Events.OnFillWorldObjectContextMenu.Add(function() T.h0 = us() end)
Events.OnFillInventoryObjectContextMenu.Add(function() T.h0 = us() end)
local function lastHandlers()
    if rig.last then return end
    rig.last = true
    Events.OnFillWorldObjectContextMenu.Add(function() T.h1 = us() end)
    Events.OnFillInventoryObjectContextMenu.Add(function() T.h1 = us() end)
end

local function countAll(context)
    local n = #context.options
    for _, m in ipairs(context.instanceMap or {}) do n = n + #m.options end
    return n
end

-- ------------------------------------------------------------------ comparison
local FIELDS = { "x", "y", "width", "height", "numOptions", "scrollAreaHeight", "itemHgt", "fontHgt", "slideGoalX", "slideGoalY", "slideGoalDY", "subOptionNums" }
local function menuText(menu, out, name)
    local line = { name }
    for _, f in ipairs(FIELDS) do table.insert(line, f .. "=" .. tostring(menu[f])) end
    if menu.javaObject then
        local j = menu.javaObject
        table.insert(line, "java=" .. j:getX() .. "," .. j:getY() .. "," .. j:getWidth() .. "," .. j:getHeight() .. "," .. j:getScrollHeight() .. "," .. tostring(j:isVisible()))
    end
    table.insert(out, table.concat(line, " "))
    for i, o in ipairs(menu.options) do
        table.insert(out, name .. "[" .. i .. "] id=" .. tostring(o.id) .. " name=" .. tostring(o.name) .. " sub=" .. tostring(o.subOption)
            .. " off=" .. tostring(o.notAvailable) .. " def=" .. tostring(o.isDefaultOption) .. " tip=" .. tostring(o.toolTip and o.toolTip.name) .. "/" .. tostring(o.toolTip and o.toolTip.description))
    end
end

local trace = nil -- every width the case's own code saw while it filled the menu
local function see(menu) table.insert(trace, menu.width .. "/" .. menu.x) end

local function plain(context, n, word)
    for i = 1, n do context:addOption((word or "Option") .. " " .. i, nil, nothing) end
end

-- each case: what a mod does to the menu (in its handler; "late" = in a later frame, the menu open)
local PARITY = {
    { "plain", fill = function(c) plain(c, 40) end },
    { "handlers", handlers = 12 },
    { "duplicates", fill = function(c) for i = 1, 30 do c:addOption("Same name", nil, nothing); see(c) end end },
    { "no name, number", fill = function(c) c:addOption(nil, nil, nothing); see(c); c:addOption(12345678901, nil, nothing); see(c); plain(c, 5); c:addOption("", nil, nothing); see(c) end },
    { "renamed longer", fill = function(c) plain(c, 10); local o = c.options[4]; plain(c, 3); o.name = "A very much longer name than all of the other options of this menu have"; see(c); plain(c, 2); see(c) end },
    { "renamed shorter", fill = function(c) local o = c:addOption("A very much longer name than all of the other options of this menu have", nil, nothing); see(c); o.name = "Ab"; c:addOption("Cd", nil, nothing); see(c) end },
    { "removed", fill = function(c) plain(c, 12); c:addOption("The widest option of this menu by quite some distance", nil, nothing); see(c)
        c:removeOptionByName("The widest option of this menu by quite some distance"); see(c); c:addOption("x", nil, nothing); see(c); c:removeLastOption(); see(c); c:removeOptionByName("Option 3"); see(c); plain(c, 2, "After"); see(c) end },
    { "top, before, after", fill = function(c) plain(c, 8); c:addOptionOnTop("First of all the options in here", nil, nothing); see(c); c:insertOptionBefore("Option 5", "Before the fifth of the options", nil, nothing); see(c)
        c:insertOptionAfter("Option 5", "After the fifth", nil, nothing); see(c); c:insertOptionAfter("not there", "At the end", nil, nothing); see(c) end },
    { "reordered by hand", fill = function(c) plain(c, 9); local a = c.options[2]; c.options[2] = c.options[7]; c.options[7] = a; c:addOption("Next", nil, nothing); see(c)
        c.options[3] = { id = 3, name = "A table of the mod's own, put in the place of an option", onSelect = nothing }; c:addOption("Next", nil, nothing); see(c) end },
    { "font", fill = function(c) plain(c, 6); c:setFont(UIFont.Large); see(c); plain(c, 3, "Large"); see(c); c:setFont(UIFont.Small); c:addOption("Small", nil, nothing); see(c) end },
    { "right and bottom edge", x = 1, y = 1, fill = function(c) plain(c, 14); c:addOption("A very much longer name than all of the other options of this menu have", nil, nothing); see(c); c.options[c.numOptions - 1].name = "short"; plain(c, 2); see(c) end },
    { "taller than the screen", fill = function(c) plain(c, 300, "Many options") end },
    { "nested submenus", fill = function(c) local m = c
        for d = 1, 5 do local o = m:addOption("Level " .. d .. string.rep(" deeper", d), nil, nil); local s = ISContextMenu:getNew(m); m:addSubMenu(o, s); plain(s, 6, "Of level " .. d); plain(m, 3, "Beside level " .. d); m = s end end },
    { "in turns", fill = function(c) local subs = {}
        for i = 1, 24 do local o = c:addOption("Group " .. i, nil, nil); subs[i] = ISContextMenu:getNew(c); c:addSubMenu(o, subs[i]) end
        for k = 1, 4 do for i = 1, 24 do subs[i]:addOption("Entry " .. k .. " of group " .. (i * k), nil, nothing); see(subs[i]); if i % 5 == 0 then c:addOption("Between " .. i .. "." .. k, nil, nothing); see(c) end end end end },
    { "added late", fill = function(c) plain(c, 5) end, late = function(c) c:addOption("Added in a later frame by a mod that was waiting for something", nil, nothing); see(c); c.options[2].name = "Renamed in a later frame, while the menu is open on the screen already"; see(c) end },
    { "wrapped addOption", fill = function(c) local was = ISContextMenu.addOption
        ISContextMenu.addOption = function(self, name, ...) local o = was(self, "[w] " .. tostring(name), ...); if o then o.name = o.name .. " *" end; return o end
        plain(c, 10); see(c); ISContextMenu.addOption = was; plain(c, 1); see(c) end },
    { "wrapped calcWidth", wrap = true, fill = function(c) plain(c, 10); see(c) end },
    { "subclass", fill = function(c) local Sub = ISContextMenu:derive("PzoptCtxSub"); local was = getmetatable(c)
        setmetatable(c, Sub); Sub.__index = Sub; plain(c, 7); see(c); setmetatable(c, was); plain(c, 1); see(c) end },
    { "icons and check marks", fill = function(c) plain(c, 4); local o = c:addColorBoxOption("Colour", nil, nothing); o.color = { r = 0.2, g = 0.5, b = 1 }; c:setOptionChecked(c.options[2], true); see(c) end },
    { "one menu at a time", single = true, handlers = 3, fill = function(c) plain(c, 6) end },
    { "inventory", menu = "inventory", handlers = 6, fill = function(c) c.options[1].name = "The game's first option under another, longer name"; plain(c, 2); see(c) end },
}

local caseFill = nil
Events.OnFillWorldObjectContextMenu.Add(function(player, context) if caseFill then caseFill(context) end end)
Events.OnFillInventoryObjectContextMenu.Add(function(player, context) if caseFill then caseFill(context) end end)

local function snapshot(context)
    local out = {}
    menuText(context, out, "root")
    for i, m in ipairs(context.instanceMap or {}) do menuText(m, out, "sub" .. i) end
    for _, s in ipairs(trace) do table.insert(out, s) end
    return out
end

-- one side of one case; frames: 0 = open, 1.. = wait, then the late part, then the snapshot
local function parityOpen(case, way)
    setWay(way)
    if case.wrap then
        local was = ISContextMenu.calcWidth
        ISContextMenu.calcWidth = function(self) return was(self) + 11 end
    end
    trace = {}
    local pool = getPlayerContextMenu(0).subMenuPool -- an empty submenu shows the width of the use before: start from none
    if pool then table.wipe(pool) end
    local now = getPlayerContextMenu(0).instanceMap
    if now then for _, m in pairs(now) do m:removeFromUIManager() end; table.wipe(now) end
    active = case.handlers or 0
    caseFill = case.fill
    local x = case.x and getCore():getScreenWidth() - case.x or 700
    local y = case.y and getCore():getScreenHeight() - case.y or 300
    local menu
    if case.menu == "inventory" then
        menu = ISInventoryPaneContextMenu.createMenu(0, true, { getPlayer():getInventory():getItems():get(0) }, x, y)
    else
        menu = ISWorldObjectContextMenu.createMenu(0, worldObjects(), x, y)
    end
    caseFill = nil
    active = 0
    return menu, snapshot(menu)
end

local function compare(name, a, b)
    local n = math.max(#a, #b)
    for i = 1, n do
        if a[i] ~= b[i] then
            log("parity " .. name .. " DIFFERENT line " .. i .. ": game {" .. tostring(a[i]) .. "} ours {" .. tostring(b[i]) .. "}")
            return false
        end
    end
    log("parity " .. name .. " same (" .. n .. " lines; " .. tostring(a[1]) .. ")")
    return true
end

local function parityTick()
    local p = rig.parity
    local case = PARITY[p.i]
    if not case then
        getCore():setOptionSingleContextMenu(0, p.single)
        setWay("fast")
        log("parity done: " .. p.same .. " same, " .. p.different .. " different")
        rig.parity = nil
        return
    end
    if p.frame == 0 then
        getCore():setOptionSingleContextMenu(0, case.single or false)
        p.menu, p.built = parityOpen(case, p.way)
        p.frame = 1
        p.till = getTimestampMs() + 250 -- the slide of the "one menu at a time" setting takes 100 ms
    elseif p.frame < 12 or getTimestampMs() < p.till then
        if p.frame == 4 and case.late then case.late(p.menu) end
        p.frame = p.frame + 1
    else
        local shown = snapshot(p.menu)
        close(p.menu)
        if p.way == "game" then
            p.gameBuilt, p.gameShown, p.way = p.built, shown, "fast"
        else
            local ok = compare(case[1] .. " (built)", p.gameBuilt, p.built)
            ok = compare(case[1] .. " (shown)", p.gameShown, shown) and ok
            p.way = "game"
            p.try = (p.try or 0) + 1
            if ok or p.try == 3 then -- the game's own options can change between the two (the player's state): a difference must stay
                if ok then p.same = p.same + 1 else p.different = p.different + 1 end
                p.i = p.i + 1
                p.try = 0
            end
        end
        p.frame = 0
    end
end

-- ------------------------------------------------------------------ times
local function plan(flags)
    local jobs = {}
    local ways = rig.ab and { "game", "fast" } or { "asis" }
    if rig.ab and rig.installed ~= PzoptContextMenu.fast then table.insert(ways, "ours") end
    for n in string.gmatch(flags.ctxmenu, "[%d]+") do
        for _, menu in ipairs({ "world", "inventory" }) do
            for _, way in ipairs(ways) do
                for rep = 0, rig.reps do table.insert(jobs, { menu = menu, way = way, n = tonumber(n), rep = rep }) end
                table.insert(jobs, { menu = menu, way = way, n = tonumber(n), parts = true })
            end
        end
    end
    return jobs
end

local function timeTick()
    if rig.wait > 0 then rig.wait = rig.wait - 1; return end
    if rig.open then
        local j = rig.open
        if j.parts then
            log(string.format("parts menu=%s way=%s n=%d total=%.0f handlers=%.0f game=%.0f width=%.0f width_calls=%d size=%.0f submenu=%.0f tooltip=%.0f draw=%.0f draws=%d",
                j.menu, j.way, j.n, j.us, j.handlers, j.us - j.handlers, T.width or 0, T.width_n or 0, T.size or 0, T.submenu or 0, T.tooltip or 0,
                (T.draw or 0) / math.max(1, T.draw_n or 0), T.draw_n or 0))
            timeParts(false)
        end
        close(j.context)
        rig.open = nil
        rig.wait = 2
        return
    end
    rig.job = rig.job + 1
    local j = rig.jobs[rig.job]
    if not j then
        setWay("fast")
        active = 0
        rig.jobs = nil
        log("times done")
        return
    end
    local slow = j.way .. j.menu
    if rig.stop[slow] then return end
    setWay(j.way)
    active = math.floor(j.n / 10)
    register(active)
    T = {}
    if j.parts then timeParts(true) end
    local t0 = us()
    j.context = OPEN[j.menu]()
    j.us = us() - t0
    if type(j.context) ~= "table" then log("no menu: " .. j.menu .. " " .. tostring(j.context)); timeParts(false); return end
    if not j.parts then
        log(string.format("open menu=%s way=%s n=%d options=%d all=%d rep=%d us=%.0f", j.menu, j.way, j.n, #j.context.options, countAll(j.context), j.rep, j.us))
    else
        j.handlers = (T.h1 or 0) - (T.h0 or 0)
        if j.us > rig.maxMs * 1000 then rig.stop[slow] = true end
    end
    rig.open = j
    rig.wait = j.parts and 12 or 3
end

local function tick()
    if rig == false then return end
    local player = getPlayer()
    if not player then return end
    if rig == nil then
        local flags = readFlags()
        if not flags.ctxmenu then rig = false; return end
        rig = { ab = flags.ctxmenu_ab == "true" and PzoptContextMenu ~= nil, reps = tonumber(flags.ctxmenu_reps) or 5,
            maxMs = tonumber(flags.ctxmenu_max_ms) or 12000, start = getTimestampMs() + (tonumber(flags.ctxmenu_delay) or 4) * 1000,
            wait = 0, job = 0, stop = {} }
        rig.installed = ISContextMenu.calcWidth
        rig.jobs = plan(flags)
        for n in string.gmatch(flags.ctxmenu, "[%d]+") do register(math.floor(tonumber(n) / 10)) end
        register(12)
        lastHandlers()
        if flags.ctxmenu_check == "true" and rig.ab then
            rig.parity = { i = 1, frame = 0, way = "game", same = 0, different = 0, single = getCore():getOptionSingleContextMenu(0) }
        end
        log("rig on: levels " .. flags.ctxmenu .. ", ab " .. tostring(rig.ab) .. ", calcWidth from " .. tostring(getPerformance():getPzoptLuaOrigin(ISContextMenu.calcWidth)))
    end
    if getTimestampMs() < rig.start then return end
    if rig.parity then return parityTick() end
    if rig.jobs then return timeTick() end
end

Events.OnTickEvenPaused.Add(function()
    local ok, err = pcall(tick)
    if not ok then log("rig error " .. tostring(err)); rig = false end
end)
