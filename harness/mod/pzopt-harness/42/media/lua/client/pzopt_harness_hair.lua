-- pzopt harness: the hair rig's portrait (2026-12-22, realHair).
--
-- hair_avatar=<px>   with hair_rig: the player in a <px> square panel at the top left, as the character creation screen's face
--                    preview shows it (ISUI3DModel, zoom 14, offset -0.85), turned as the player is: the UI's own draw path.
-- hair_creation=<looks>  on the main menu: the character creation screen with its face preview, one look (m:Messy,m:Bald:Full,f:Long2)
--                    after the other, a screenshot of each (Screenshots/pzopt-hair-<n>-<real>.png), then the game quits. hair_creation_s: seconds a look (2)
local function readFlags()
    local reader = getFileReader("pzopt-harness.txt", false)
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

local flags, panel, dir, tick = nil, nil, nil, 0
local FACE = { SE = "S", E = "SW", NE = "W", N = "NW", NW = "N", W = "NE", SW = "E", S = "SE" } -- (the panel's camera looks from the south, the world's from the south-east)
Events.OnTick.Add(function()
    if flags == nil then flags = readFlags() end
    local size = tonumber(flags.hair_avatar or "")
    local player = getPlayer()
    if not size or not player then return end
    if not panel then
        panel = ISUI3DModel:new(tonumber(flags.hair_avatar_left or "1460"), tonumber(flags.hair_avatar_top or "500"), size, size)
        panel.backgroundColor = { r = 0.32, g = 0.33, b = 0.35, a = 1 }
        panel:initialise()
        panel:instantiate()
        panel:setState("idle")
        panel:setIsometric(false)
        panel:setZoom(tonumber(flags.hair_avatar_zoom or "14"))
        panel:setYOffset(tonumber(flags.hair_avatar_y or "-0.85"))
        panel:addToUIManager()
        print("[pzopt-hair] portrait " .. size)
    end
    tick = tick + 1
    local d = tostring(player:getDir())
    if d ~= dir and FACE[d] then
        dir = d
        panel:setDirection(IsoDirections[FACE[d]])
    end
    if tick % 10 == 1 then panel:setCharacter(player) end
end)

local create = nil
local COLOURS = { { 0.42, 0.27, 0.15 }, { 0.72, 0.6, 0.38 }, { 0.35, 0.13, 0.07 }, { 0.12, 0.1, 0.09 } }
Events.OnFETick.Add(function()
    if create == false then return end
    if create == nil then
        local f = readFlags()
        if not f.hair_creation or f.hair_creation == "" then create = false; return end
        if not MainScreen.instance or not MainScreen.instance.charCreationMain or not MainScreen.instance.desc then return end
        create = { looks = {}, i = 0, at = getTimestampMs() + 7000, secs = tonumber(f.hair_creation_s or "") or 2, tag = f.hair_creation_tag or "x" }
        for l in string.gmatch(f.hair_creation, "[^,]+") do table.insert(create.looks, l) end
        return
    end
    local now = getTimestampMs()
    if now < create.at then return end
    local main, screen, desc = MainScreen.instance.charCreationMain, MainScreen.instance, MainScreen.instance.desc
    if create.shot then
        getCore():TakeFullScreenshot("pzopt-hair-" .. create.i .. "-" .. create.tag .. ".png")
        create.shot = false
        create.at = now + 600
        return
    end
    if create.i == 0 then
        screen.bottomPanel:setVisible(false)
        main:setVisible(true)
        main.avatarPanel.setFacePreview = function(p) CharacterCreationAvatar.setFacePreview(p, true) end -- (the screen shows the face only while a hair list is open)
    end
    create.i = create.i + 1
    local look = create.looks[create.i]
    if not look then
        create = false
        print("[pzopt-hair] creation done")
        PzoptHarnessQuit()
        return
    end
    local sex, hair, beard = string.match(look, "^(%a):([^:]*):?([^:]*)$")
    local ok, err = pcall(function()
        desc:setFemale(sex == "f")
        local v = desc:getHumanVisual()
        v:setHairModel(hair == "Bald" and "" or hair)
        v:setBeardModel(beard or "")
        local c = COLOURS[(create.i - 1) % #COLOURS + 1]
        local col = ImmutableColor.new(c[1], c[2], c[3], 1)
        v:setHairColor(col); v:setBeardColor(col); v:setNaturalHairColor(col); v:setNaturalBeardColor(col)
        main.avatarPanel:setFacePreview(true)
        main.avatarPanel:setSurvivorDesc(desc)
    end)
    print("[pzopt-hair] creation " .. create.i .. " " .. look .. " ok=" .. tostring(ok) .. (ok and "" or (" " .. tostring(err))))
    create.shot = true
    create.at = now + create.secs * 1000
end)
