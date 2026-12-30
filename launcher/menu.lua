-- The launcher's MOD CONFIGURATION page asks the game's own PZ OPTIMIZATION screen what it shows. This file runs inside MenuHost
-- (the game's Lua engine, no window, no world): it loads the installed screen's Lua files as they are, with stand-ins for the
-- game's classes, and hands their rows, texts and actions over as plain data. It holds NO setting, name, text, default or preset
-- of its own: a thing missing here is missing in the game's screen.
--   host(what, a, b)  the Java side: "known" / "value" / "default" / "saved" / "pinned" key, "set" key value, "game" key value,
--                     "try" true .. false = how many settings were set meanwhile, none of them kept
--                     "file" name [text], "exported" text, "clip" text, "commit", "now", "log" text
local H = host
local meta, stub
local function zero() return 0 end
stub = {}
meta = { __index = function() return stub end, __call = function() return stub end, __concat = function() return "" end,
    __add = zero, __sub = zero, __mul = zero, __div = zero, __mod = zero, __unm = zero }
setmetatable(stub, meta)
stub.derive = function() return setmetatable({}, { __index = function() return stub end }) end

local function with(t) return setmetatable(t, { __index = function() return stub end }) end

-- the settings: saved by the launcher, known and defaulted by the installed pzopt.Config
local perf = with({
    hasPzoptOptions = function() return true end,
    isPzoptEnabled = function() return true end,
    isPzoptOptionKnown = function(_, k) return H("known", k) end,
    getPzoptOption = function(_, k) return H("value", k) end,
    getPzoptOptionDefault = function(_, k) return H("default", k) end,
    getPzoptOptionSaved = function(_, k) return H("saved", k) end,
    getPzoptOptionPinnedBy = function(_, k) return H("pinned", k) end,
    getPzoptModCompatReason = function() return "" end,
    setPzoptOption = function(_, k, v) H("set", k, v) end,
    getPzoptLuaFile = function(_, name) return H("file", name) end,
    setPzoptLuaFile = function(_, name, text) return H("file", name, text) end,
    getPzoptSettingsExportText = function(_, body) return H("exportText", body) end,
    pzoptSettingsExportWrite = function(_, text) return H("exported", text) end,
    getPzoptSettingsExportFile = function() return "" end,
    getPzoptUpscalerDepsState = function() return "idle" end,
    getPzoptUpscalerDepsMessage = function() return "" end,
    pzoptBenchmark = function() return "" end,
    -- the game's own Display options a preset sets: their names in Zomboid/options.ini
    setLightingFPS = function(_, v) H("game", "lightFPS", v) end,
    setGameFramerate = function(_, v) H("game", "frameRate", v) H("game", "uncappedFPS", false) end,
})
local core = with({
    getScreenWidth = function() return 1920 end, getScreenHeight = function() return 1080 end,
    getKey = function(_, bind)
        return tonumber(H("default", string.find(tostring(bind), "Record", 1, true) and "overlayRecordKey" or "overlayKey")) or 0
    end,
    allowOptionTextureCompression = function() return true end,
    setOptionTextureCompression = function(_, v) H("game", "textureCompression", v) end,
    setOptionUIRenderFPS = function(_, v) H("game", "uiRenderFPS", v) end,
    setOptionVSync = function(_, v) H("game", "vsync", v) end,
})
local texts = with({ getFontHeight = function() return 16 end, MeasureStringX = function(_, _, s) return 8 * #tostring(s or "") end,
    WrapText = function(_, _, s) return s end })

setmetatable(_G, { __index = function() return stub end })
getPerformance = function() return perf end
getCore = function() return core end
getTextManager = function() return texts end
getTimestampMs = function() return H("now") end
Clipboard = { setClipboard = function(t) H("clip", t) end, getClipboard = function() return "" end }
PzoptLogInfo = function() end
print = function(...)
    local t = { ... }
    for i = 1, #t do t[i] = tostring(t[i]) end
    H("log", table.concat(t, " "))
end

local L, X = { items = {} }, nil
PzoptLauncher = L

-- appended to the screen's file, where its locals are in reach
L.TAIL = [[

PzoptLauncher.menu = { tree = settingsTree, tabs = TABS, top = TOP, groups = GROUPS, title = titleOf, tabPage = tabPage, moved = movedSettings,
    pages = PAGES, problem = problemPage, dim = treeDim, fold = foldAll, master = masterState, mark = WHY and WHY.MARK }
showMessage = function(_, text) PzoptLauncher.message = tostring(text) end
]]

local self -- what the screen's functions take for the open screen

function L.start()
    X = L.menu
    for _, f in ipairs({ "tree", "title", "tabPage", "moved" }) do
        if type(X[f]) ~= "function" then return "its screen has no " .. f end
    end
    if type(X.tabs) ~= "table" or X.tabs == stub then return "its screen has no tabs" end
    self = setmetatable({ backTo = {}, query = "",
        refreshPage = function() end,
        restartBlocked = function() return true end,
        confirm = function(_, text, fn) L.ask, L.askFn = tostring(text), fn end,
        askText = function(_, title, current, fn) L.entry, L.entryFn = { title = tostring(title), text = tostring(current or "") }, fn end,
        selectNode = function(_, node, _, key) L.go = { node = node, key = key } end,
    }, { __index = function(_, k) return rawget(PzoptMainMenu, k) end }) -- (what the screen has not set is nil, not a stand-in)
    X.tree()
    return ""
end

local function val(v)
    if type(v) ~= "function" then return v end
    local ok, r = pcall(v)
    if ok then return r end
    return nil
end

local function str(v)
    v = val(v)
    if v == nil or v == stub then return nil end
    return tostring(v)
end

local function yes(v) if val(v) == true then return true end return nil end

-- the screen's rich text as plain lines
local function plain(s)
    s = tostring(s or "")
    if type(X.mark) == "string" then
        local a, b = string.find(s, X.mark, 1, true)
        if a then s = string.sub(s, 1, a - 1) .. string.sub(s, b + 1) end
    end
    s = string.gsub(s, "  /  In use now: .-  /  ", "  /  ") -- (no game is running)
    s = string.gsub(s, "%s*<LINE>%s*", "\n")
    s = string.gsub(s, "<[A-Z]+[^>]*>", "")
    s = string.gsub(s, "[ \t]+", " ")
    s = string.gsub(s, "\n ", "\n")
    return (string.match(s, "^%s*(.-)%s*$"))
end

local function run(a)
    if not a then return end
    local q = val(a.confirm)
    if type(q) == "string" then L.ask, L.askFn = q, a.act else a.act() end
end

-- ---------------------------------------------------------------------------------------------------- what is shown

function L.tabs()
    local out, t = {}, X.tree()
    local labels = {}
    for _, e in ipairs(X.top) do labels[e.id] = e.label end
    for _, tb in ipairs(X.tabs) do
        local G, g = t.byId[tb.id], X.groups[tb.id]
        local row = { id = tb.id, label = tb.label or labels[tb.id] or tb.id, short = tb.short, title = X.title(tb.id), note = G and G.note or nil }
        if g and g.master then row.off = (X.master(g.master)) == false or nil end
        table.insert(out, row)
    end
    return out
end

local function rowOf(it, i)
    local r = { i = i, id = str(it.id), kind = it.kind, label = str(it.label), value = str(it.value), count = str(it.count),
        depth = tonumber(it.depth), anchor = it.anchor, key = it.setting or it.master, changed = yes(it.isChanged) or yes(it.changed),
        kids = it.kids and true or nil, folded = it.folded and true or nil, open = it.open and true or nil,
        dim = type(X.dim) == "function" and X.dim(it) or nil, link = it.headLink and str(it.headLink.text) or nil }
    if it.toggle then
        r.switch, r.on, r.pinned = true, yes(it.toggle.get), yes(it.toggle.pinned)
    end
    local c = it.chooser
    if c and val(c.shown) ~= false then
        r.pinned = r.pinned or yes(c.pinned)
        r.options = {}
        for _, o in ipairs(c.options()) do
            table.insert(r.options, { label = str(o.label), note = str(o.note), current = yes(o.current) })
        end
    end
    for _, ctl in ipairs(it.kind == "setting" and it.controls or {}) do
        if ctl.type == "number" then
            r.numbers = r.numbers or {}
            table.insert(r.numbers, { label = str(ctl.label), value = str(ctl.get) })
        elseif ctl.type == "colour" then
            r.colour = str(ctl.get)
        end
    end
    return r
end

-- Keep the installed screen's grouping, selection and actions. Only supply its search with extra matches.
-- Some versions gate queries on %w (ASCII only). Use a nonempty marker for those while the host holds the real query.
local function searchPage(query)
    local api = PzoptSettings
    local ascii = H("query", query)
    self.query = query
    if not ascii or type(api.search) ~= "function" then return X.pages.search(self) end
    local native = api.search
    if ascii == "" and query ~= "" then self.query = "CN" end
    api.search = function(index, q)
        if type(index.rows) ~= "table" then return native(index, q) end
        local hits = ascii ~= "" and native(index, ascii) or nil
        return H("matches", index.rows, hits)
    end
    local ok, page = pcall(X.pages.search, self)
    api.search, self.query = native, query
    if not ok then error(page) end
    if page.count == 0 and page.items[1] and self.query ~= "" then
        page.items[1].label = 'Nothing matches "' .. query .. '".'
    end
    return page
end

-- a tab's page, "problems/<n>", or "search" with the words: { rows, head }
function L.page(id, query)
    local p
    self.selected = id
    if id == "search" then
        p = searchPage(query or "")
    elseif string.sub(id, 1, 9) == "problems/" then
        p = X.problem(self, tonumber(string.sub(id, 10)))
    elseif X.groups[id] then
        p = X.tabPage(self, id)
    elseif X.tree().byId[id] then -- (a tab with other things of the running game: its settings)
        p = X.moved(self, { items = {} }, id)
    else
        p = X.pages[id](self)
    end
    L.shown, L.items = p, {}
    local rows = {}
    for _, it in ipairs(p.items) do
        -- (the overlay's and the recorder's own rows act on the running game)
        if string.sub(tostring(it.id), 1, 8) ~= "overlay:" then
            table.insert(L.items, it)
            table.insert(rows, rowOf(it, #L.items))
        end
    end
    local head = str(p.head)
    return { rows = rows, head = head and plain(head) or nil }
end

-- a row's card: its text, what it does to the hardware and why, when it applies, its key, release and classes
function L.detail(i)
    local it = L.items[i]
    if not it then return nil end
    local d = { title = str(it.detailTitle) or str(it.label), text = plain(str(it.desc)) }
    local key = it.setting or it.master
    if key then
        d.summary = PzoptSettings.summary(key)
        local fx, why = PzoptSettings.effects(key), PzoptSettings.why(key)
        for _, axis in ipairs(PzoptSettings.AXES) do
            local v = math.max(-3, math.min(3, fx[axis.id] or 0))
            if v ~= 0 and why[axis.id] then
                d.why = d.why or {}
                table.insert(d.why, { axis = axis.label, level = v, word = PzoptSettings.LEVELS[v], text = why[axis.id] })
            end
        end
    end
    local m = val(it.meta)
    if type(m) == "table" and m ~= stub then
        d.key, d.restart, d.released, d.java = m.key, m.restart and true or false, m.released, m.java
    end
    d.reset = it.reset and yes(it.isChanged) or nil
    return d
end

-- ---------------------------------------------------------------------------------------------------- what it does

function L.act(i, what, arg)
    local it = L.items[i]
    if not it then return end
    if what == "toggle" then it.toggle.set()
    elseif what == "pick" then
        local o = it.chooser.options()[tonumber(arg)]
        if o and o.pick and not o.current then o.pick() end
    elseif what == "reset" then it.reset()
    elseif what == "fold" then if it.kind == "group" then it.activate() else it.fold() end
    elseif what == "link" then run(it.headLink.action)
    elseif what == "open" then it.activate()
    elseif what == "colour" then PzoptSettings.set(it.setting, arg)
    elseif what == "less" or what == "more" then
        local n = 0
        for _, ctl in ipairs(it.controls) do
            if ctl.type == "number" then
                n = n + 1
                if n == tonumber(arg) then ctl.set(what == "more" and 1 or -1) end
            end
        end
    end
end

function L.foldAll(fold) X.fold(L.shown, fold == "true") end

-- the preset box: its text and its list, as the screen builds them
function L.presets()
    self:updatePreset()
    L.entries = self:presetEntries()
    local out = {}
    for i, e in ipairs(L.entries) do
        if not e.rule then
            table.insert(out, { i = i, head = str(e.head), label = str(e.label) or str(e.dim), note = str(e.note), current = yes(e.current),
                pick = e.pick and true or nil, danger = e.danger and true or nil })
        end
    end
    return { name = self.presetName or L.like(), saved = self.presetSaved and true or nil, entries = out }
end

-- the screen forgets at its end which built-in preset was applied: the first one that would change nothing now
function L.like()
    local list = PzoptSettings.presets()
    for i, p in ipairs(list) do
        H("try", true)
        local ok = pcall(p.apply)
        if H("try", false) == 0 and ok then
            local n = 0
            for _, e in ipairs(L.entries) do
                if e.pick then n = n + 1 end
                if n == i then return str(e.label) end
            end
        end
    end
    return nil
end

function L.pick(i)
    local e = L.entries[i]
    if e and e.pick then e.pick() end
end

function L.save() self:savePreset() end
function L.export() L.message = PzoptSettings.exportSettings() end
function L.import(text) L.message = (PzoptSettings.importSettings(text)) end

-- the answer to a question the screen asked (L.ask), or to a text box it opened (L.entry)
function L.answer(ok)
    local fn = L.askFn
    L.askFn = nil
    if fn and ok == "yes" then fn() end
end

function L.typed(text)
    local fn = L.entryFn
    L.entryFn = nil
    if fn then fn(text) end
end
