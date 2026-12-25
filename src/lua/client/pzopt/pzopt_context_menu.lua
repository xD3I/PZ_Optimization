-- pzopt: contextMenuFast (2026-12-23, a Discord report: freezes of seconds on a right click with hundreds of mods).
--
-- The game's menu works its width out again after every option that is added, inserted or removed (ISContextMenu:addOption
-- and its relatives end in self:setWidth(self:calcWidth())), and calcWidth measures the name of every option the menu has,
-- each through a Lua -> Java call. N options cost N * N / 2 measurements: nothing with 30 options, seconds with thousands.
--
-- Here calcWidth is still called at each of those places and gives the same number each time, but the widest name comes from
-- pzopt.MenuWidth, which measures an option only when something was written into its table since the last call. Nothing is
-- put off to a later moment, so options that are added late, renamed, removed, moved or given another font come out as in
-- the game, and a mod that reads the menu's width while it fills it reads the game's value.
--
-- Set when this file loads, before the mods' files: a mod that wraps calcWidth wraps this one. A mod that replaces the
-- game's file keeps its version (getPzoptLuaOrigin), and one that replaces calcWidth later simply replaces this too.
-- One exception: the mod Tempo puts a calcWidth of its own over this one when the game starts and when its options are applied.
-- It gives the same number, but walks every option in Lua at each call (4,000 options: 1.6 s, against 0.06 s here). It first
-- checks itself against the function it wrapped, so its first call comes here, and this one goes back on top; only while
-- Tempo's sits directly on this one: with a third mod's wrapper under or over Tempo's nothing is touched.

local VANILLA = ISContextMenu and ISContextMenu.calcWidth

local function option(key)
    local ok, v = pcall(function() return getPerformance():getPzoptOption(key) end)
    return ok and v or nil
end

local function gameOwn(fn)
    local ok, origin = pcall(function() return getPerformance():getPzoptLuaOrigin(fn) end)
    return fn ~= nil and ok and origin == "game"
end

local calcWidth

local function backOverTempo()
    local snappy = type(Tempo) == "table" and Tempo.MenuSnappy
    if type(snappy) == "table" and snappy._forwarder ~= nil and ISContextMenu.calcWidth == snappy._forwarder
            and snappy._origCalcWidth == calcWidth then
        ISContextMenu.calcWidth = calcWidth
        PzoptLogInfo("[pzopt] contextMenuFast: back on top of Tempo's calcWidth (the same widths)")
    end
end

-- ISContextMenu:calcWidth of 42.23, with the loop over the options' names in Java.
calcWidth = function(self)
    if Tempo and ISContextMenu.calcWidth ~= calcWidth then backOverTempo() end
    local maxWidth = getPerformance():pzoptMenuWidest(self.font, self.options)
    if maxWidth < 0 then return VANILLA(self) end -- an option that is not a plain table, a name that is not a text
    local iconSize = self.itemHgt - 12
    local iconShiftX = 2
    local textForIconShift = iconSize + iconShiftX*2 + 2
    return math.max(textForIconShift + maxWidth + 24 + getTextManager():MeasureStringX(self.font, ">") + 4, 100)
end

-- the harness switches between the two within a run
PzoptContextMenu = { vanilla = VANILLA, fast = calcWidth }

if option("contextMenuFast") == "true" and option("enabled") ~= "false" then
    if gameOwn(VANILLA) then
        ISContextMenu.calcWidth = calcWidth
        PzoptLogInfo("[pzopt] contextMenuFast: right-click menus measure each option once")
    else
        PzoptLogInfo("[pzopt] contextMenuFast: ISContextMenu comes from a mod, left alone")
    end
end
