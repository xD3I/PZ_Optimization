-- The launcher's copy of the built-in presets, as data: `luajit launcher/presets.lua` from the repository root prints them.
-- It runs the game screen's own PzoptSettings.presets() (src/lua/client/pzopt/pzopt_optimizations_options.lua) against a stand-in
-- PerformanceSettings that writes down what each preset sets, so the launcher and the in-game screen cannot disagree.
--   * <key>                 a setting of the three groups (a saved preset puts the ones it does not name back to the default)
--   [<name>]                a preset, then its lines
--   tip <text>
--   set <key>=<value>       Zomboid/pzopt/options.ini; no value = the build's default: the key goes
--   game <key>=<value>      Zomboid/options.ini, the game's own Display options
local stub
stub = setmetatable({}, { __index = function() return stub end, __call = function() return stub end,
    __concat = function() return "" end })
setmetatable(_G, { __index = function() return stub end })

-- the defaults, from their declarations; one that is worked out at start ("?") is never an "off" to turn on
local default = {}
for line in io.lines("src/pzopt/pzopt/Config.java") do
    for kind, key, value in string.gmatch(line, '%f[%w](%l+)%(%s*"(%w+)"%s*,%s*([^,)]+)') do
        if kind == "bool" or kind == "integer" or kind == "string" or kind == "strength" then
            local v = string.match(value, '^"(.*)"$') or string.match(value, "^%s*(true)%s*$") or string.match(value, "^%s*(false)%s*$")
                or string.match(value, "^%s*(%-?%d+)%s*$")
            if default[key] == nil or default[key] == "?" then default[key] = v or "?" end
        end
    end
end

local out
local perf = setmetatable({
    isPzoptOptionKnown = function(_, k) return default[k] ~= nil end,
    getPzoptOptionPinnedBy = function() return "" end,
    getPzoptModCompatReason = function() return "" end,
    getPzoptOptionDefault = function(_, k) return default[k] or "" end,
    getPzoptOptionSaved = function() return "\1" end,   -- never what a preset wants: every setting it decides is written down
    setPzoptOption = function(_, k, v) table.insert(out, "set " .. k .. "=" .. v) end,
    setLightingFPS = function(_, v) table.insert(out, "game lightFPS=" .. v) end,
    setGameFramerate = function(_, v) table.insert(out, "game frameRate=" .. v) table.insert(out, "game uncappedFPS=false") end,
}, { __index = function() return stub end })
local core = setmetatable({
    allowOptionTextureCompression = function() return true end,
    setOptionTextureCompression = function(_, v) table.insert(out, "game textureCompression=" .. tostring(v)) end,
    setOptionUIRenderFPS = function(_, v) table.insert(out, "game uiRenderFPS=" .. v) end,
    setOptionVSync = function(_, v) table.insert(out, "game vsync=" .. tostring(v)) end,
}, { __index = function() return stub end })
getPerformance = function() return perf end
getCore = function() return core end

assert(loadfile("src/lua/client/pzopt/pzopt_optimizations_layout.lua"))()
assert(loadfile("src/lua/client/pzopt/pzopt_optimizations_options.lua"))()
local api = rawget(_G, "PzoptSettings")

local seen = {}
for page = 1, 3 do
    local keys = { api.MASTERS[page].key }
    for _, k in ipairs(api.catMasters(page)) do table.insert(keys, k) end
    for _, k in ipairs(api.pageKeys(page)) do table.insert(keys, k) end
    for _, k in ipairs(keys) do
        if default[k] and not seen[k] then seen[k] = true print("* " .. k) end
    end
end
for _, p in ipairs(api.presets()) do
    out = {}
    p.apply()
    assert(#out > 0, p.title)
    table.sort(out)
    print("[" .. p.title .. "]")
    print("tip " .. (string.gsub(p.tip, "%s+", " ")))
    for _, l in ipairs(out) do print(l) end
end
