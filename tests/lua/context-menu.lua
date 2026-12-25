-- The menu of ContextMenuTest (tests/pzopt): the game's own ISContextMenu.lua over stubs, filled by random "mods" once with
-- the game's calcWidth and once with pzopt_context_menu.lua's. STUBS runs before the game's files, DRIVER after them.
-- Returns STUBS when STAGE == 1, the driver's functions when STAGE == 2.
if STAGE == 1 then
    function require() end
    SCREEN_W, SCREEN_H, SINGLE, TUTORIAL, HIDEDEBUG, NOW, FONTOPTION = 1600, 900, false, false, false, 1000, "Medium"
    local core = {}
    function core:getScreenWidth() return SCREEN_W end
    function core:getScreenHeight() return SCREEN_H end
    function core:isTutorial() return TUTORIAL end
    function core:getOptionSingleContextMenu() return SINGLE end
    function core:getOptionContextMenuFont() return FONTOPTION end
    function core:isDisplayCursor() return true end
    function core:setDisplayCursor() end
    local good = { getR = function() return 0 end, getG = function() return 1 end, getB = function() return 0 end }
    function core:getGoodHighlitedColor() return good end
    function core:getBadHighlitedColor() return good end
    function getCore() return core end
    local debugOptions = {}
    function debugOptions:getBoolean() return HIDEDEBUG end
    function getDebugOptions() return debugOptions end
    local tm = {}
    function tm:MeasureStringX(font, text) return JMeasure(font, text) end
    function tm:getFontHeight(font) return font == UIFont.Large and 28 or font == UIFont.Small and 14 or 20 end
    function tm:getFontFromEnum(font) return { getLineHeight = function() return 20 end } end
    function getTextManager() return tm end
    function getTimestampMs() return NOW end
    function getMouseX() return 10 end
    function getMouseY() return 10 end
    function getTexture(name) return name end
    Texture = { getWhite = function() return "white" end }
    JoypadState = { players = {} }
    Joypad = { AButton = 1, BButton = 2 }
    function setJoypadFocus(player, menu) FOCUS = menu end
    UIManager = { AddUI = function() end, RemoveElement = function() end, getMillisSinceLastRender = function() return 8 end }
    UIElement = { new = function(lua)
        local j = { v = { visible = true, yscroll = 0, scrollh = 0, x = 0, y = 0, w = 0, h = 0 } }
        local v = j.v
        function j:setX(a) v.x = a end
        function j:setY(a) v.y = a end
        function j:setWidth(a) v.w = a end
        function j:setHeight(a) v.h = a end
        function j:getX() return v.x end
        function j:getY() return v.y end
        function j:getWidth() return v.w end
        function j:getHeight() return v.h end
        function j:setVisible(a) v.visible = a end
        function j:isVisible() return v.visible end
        function j:getScrollHeight() return v.scrollh end
        function j:setScrollHeight(a) v.scrollh = a end
        function j:getYScroll() return v.yscroll end
        function j:setYScroll(a) v.yscroll = a end
        function j:getXScroll() return 0 end
        function j:getAbsoluteX() return v.x end
        function j:getAbsoluteY() return v.y end
        return setmetatable(j, { __index = function() return function() end end })
    end }
    local perf = {}
    function perf:getPzoptOption(key) return "true" end
    function perf:getPzoptLuaOrigin(fn) return ORIGIN or "game" end
    function perf:pzoptMenuWidest(font, options) return JWidest(font, options) end
    function getPerformance() return perf end
    function PzoptLogInfo() end
    ISMouseDrag = {}
    function getISUIStackTrace() return "" end
    UIHorizontalAlignment = { Left = 1 }
    ISUITextureGetter = { checkGetTexture = function(t) return t end }
    function getTextureName() end
    return
end

local seed
local function rnd(n) -- 1..n
    seed = (seed * 16807) % 2147483647
    return seed % n + 1
end
local function nothing() end

local WORDS = { "Grab", "Equip", "Open the", "wooden", "crate", "of", "Take", "apart", "sheet metal", "generator", "a", "Info", "Paint", "repair with", "x" }
local function name()
    local k = rnd(40)
    if k == 1 then return nil end
    if k == 2 then return rnd(100000) * 1.5 end
    if k == 3 then return "" end
    local t = {}
    for i = 1, rnd(6) do t[i] = WORDS[rnd(#WORDS)] end
    return table.concat(t, " ")
end

local function newRoot()
    local c = ISContextMenu:new(0, 0, 1, 1)
    c:initialise()
    c:instantiate()
    c.player = 0
    return c
end

local FIELDS = { "x", "y", "width", "height", "numOptions", "scrollAreaHeight", "itemHgt", "slideGoalX", "slideGoalY", "slideGoalDY", "subOptionNums", "mouseOver", "addedDefaultOptions" }
local function text(menu, out)
    for _, f in ipairs(FIELDS) do out[#out + 1] = tostring(menu[f]) end
    local v = menu.javaObject.v
    out[#out + 1] = v.x .. "," .. v.y .. "," .. v.w .. "," .. v.h .. "," .. v.scrollh .. "," .. v.yscroll .. "," .. tostring(v.visible)
    for i, o in ipairs(menu.options) do
        out[#out + 1] = i .. ":" .. tostring(o.id) .. ":" .. tostring(o.name) .. ":" .. tostring(o.subOption) .. ":" .. tostring(o.notAvailable) .. ":" .. tostring(o.isDefaultOption)
    end
end

local function anyOption(m) return m.numOptions > 1 and m.options[rnd(m.numOptions - 1)] or nil end

-- one random thing a mod does to menu m (menus = the tree so far)
local OPS = {
    function(m) m:addOption(name(), nil, nothing) end,
    function(m) m:addOption(name(), nil, nothing) end,
    function(m) for i = 1, rnd(12) do m:addOption(name(), nil, nothing) end end,
    function(m) m:addOptionOnTop(name(), nil, nothing) end,
    function(m) local o = anyOption(m); m:insertOptionAfter(o and o.name, name(), nil, nothing) end,
    function(m) local o = anyOption(m); m:insertOptionBefore(o and o.name, name(), nil, nothing) end,
    function(m) local o = anyOption(m); if o then m:removeOptionByName(o.name) end end,
    function(m) if m.numOptions > 1 then m:removeLastOption() end end,
    function(m) local o = anyOption(m); if o then o.name = name() end end,
    function(m) local o = anyOption(m); if o then o.name = tostring(o.name) .. " " .. WORDS[rnd(#WORDS)] end end,
    function(m) local o = anyOption(m); if o then o.notAvailable = not o.notAvailable; o.toolTip = setmetatable({}, { __index = function() return nothing end }) end end,
    function(m) local n = m.numOptions - 1; if n > 1 then local a, b = rnd(n), rnd(n); m.options[a], m.options[b] = m.options[b], m.options[a] end end,
    function(m) local n = m.numOptions - 1; if n > 0 then local i = rnd(n); m.options[i] = { id = i, name = name(), onSelect = nothing } end end,
    function(m) local n = m.numOptions - 1; if n > 0 then local i = rnd(n); m.options[i] = setmetatable({ id = i }, { __index = { name = "from its class" } }) end end,
    function(m) local o = anyOption(m); if o then o.name = nil; setmetatable(o, { __index = { name = "given by a class later" } }) end end,
    function(m) m:setFont(({ UIFont.Small, UIFont.Medium, UIFont.Large })[rnd(3)]) end,
    function(m) m:addDebugOption(name(), nil, nothing) end,
    function(m) m:addColorBoxOption(name(), nil, nothing) end,
    function(m) m.options = { unpack(m.options) } end,
    function(m) m:setX(SCREEN_W - rnd(300)); m:setY(SCREEN_H - rnd(200)) end,
    function(m) if rnd(6) == 1 then m:clear() end end,
    function(m) m:setWidth(m:calcWidth()) end,
    function(m) m:prerender(); m:render() end,
    function(m) m:setVisible(true); m:onJoypadDirDown(); m:onJoypadDirRight() end,
    function(m) m.mouseOver = rnd(5); m:onJoypadDirUp(); m:onJoypadDirLeft() end,
    function(m) NOW = NOW + rnd(200); m:prerender() end,
    function(m, menus) -- a mod's wrapper round addOption for a while
        local was = ISContextMenu.addOption
        ISContextMenu.addOption = function(self, n, ...) local o = was(self, "[" .. tostring(n) .. "]", ...); if o then o.name = o.name .. "*" end; return o end
        for i = 1, 3 do m:addOption(name(), nil, nothing) end
        ISContextMenu.addOption = was
    end,
    function(m) -- two entries at once, past the last one, and a gap
        local n = m.numOptions
        m.options[n + 1] = { id = n + 1, name = "past a gap" }
        if rnd(2) == 1 then m.options[n] = { id = n, name = "the gap filled" }; m.numOptions = n + 2 else m:addOption(name(), nil, nothing); m.numOptions = m.numOptions + 1 end
    end,
}

-- The menus' text after every step of a random fill
function Fuzz(start, steps, fast)
    ISContextMenu.calcWidth = fast and PzoptContextMenu.fast or PzoptContextMenu.vanilla
    seed = start
    NOW = 1000
    SINGLE = rnd(3) == 1
    HIDEDEBUG = rnd(2) == 1
    JoypadState.players = rnd(4) == 1 and { { } } or {}
    FONTOPTION = ({ "Small", "Medium", "Large" })[rnd(3)]
    local root = newRoot()
    function getPlayerContextMenu() return root end
    local out = {}
    for round = 1, 2 do -- the second one takes its options and submenus from the pools
        ISContextMenu.get(0, rnd(SCREEN_W), rnd(SCREEN_H))
        local menus = { root }
        for s = 1, steps do
            local m = menus[rnd(#menus)]
            if #menus < 24 and rnd(8) == 1 then
                local o = m:addOption(name(), nil, nil)
                local sub = ISContextMenu:getNew(m)
                m:addSubMenu(o, sub)
                menus[#menus + 1] = sub
                m = sub
            else
                local op = rnd(#OPS)
                local ok, err = pcall(OPS[op], m, menus)
                if not ok then out[#out + 1] = "error in " .. op .. ": " .. string.gsub(tostring(err), "0x%x+", "") end
            end
            out[#out + 1] = m.width .. "/" .. m.height .. "/" .. m.x .. "/" .. m.y
        end
        for _, m in ipairs(menus) do text(m, out) end
        root:hideAndChildren()
    end
    return table.concat(out, "\n")
end

-- n options, a submenu of five and ten options a "mod"; the caller counts the measurements
-- A mod that lays its own calcWidth over the one in place and calls that for its first `checks` calls (as Tempo does): ours
-- goes back on top, unless a third mod's wrapper is under or over it. Returns what is wrong, or nil.
function OverUs(where)
    local ours, snappy = PzoptContextMenu.fast, { checks = 0 }
    ISContextMenu.calcWidth = ours
    if where == "under" then ISContextMenu.calcWidth = function(self) return ours(self) + 7 end end
    snappy._origCalcWidth = ISContextMenu.calcWidth
    snappy._forwarder = function(self)
        snappy.checks = snappy.checks + 1
        return snappy._origCalcWidth(self)
    end
    ISContextMenu.calcWidth = snappy._forwarder
    if where == "over" then ISContextMenu.calcWidth = function(self) return snappy._forwarder(self) + 7 end end
    local top = ISContextMenu.calcWidth
    Tempo = { MenuSnappy = snappy }
    local menu = ISContextMenu.get(0, 10, 10)
    for i = 1, 20 do menu:addOption("option " .. i, nil, nil) end
    local width, after = menu.width, ISContextMenu.calcWidth
    Tempo = nil
    ISContextMenu.calcWidth = PzoptContextMenu.vanilla
    local want = menu:calcWidth() + (where and 7 or 0)
    if width ~= want then return "width " .. tostring(width) .. ", the game's " .. tostring(want) end
    if where then return after ~= top and "a third mod's wrapper was taken out" or nil end
    if after ~= ours then return "ours is not back on top" end
    return snappy.checks ~= 1 and "the other one was called " .. snappy.checks .. " times" or nil
end

function Fill(n, fast)
    ISContextMenu.calcWidth = fast and PzoptContextMenu.fast or PzoptContextMenu.vanilla
    SINGLE, JoypadState.players, FONTOPTION = false, {}, "Medium"
    local root = newRoot()
    function getPlayerContextMenu() return root end
    ISContextMenu.get(0, 700, 300)
    for i = 1, n do
        local o = root:addOption("Option " .. i .. " of a mod", nil, nothing)
        if i % 10 == 0 then
            local sub = ISContextMenu:getNew(root)
            root:addSubMenu(o, sub)
            for k = 1, 5 do sub:addOption("Colour " .. k .. " of " .. i, nil, nothing) end
        end
    end
    return root.width
end
