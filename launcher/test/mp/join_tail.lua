
-- launcher/test/mp: what the client loaded, a picture once it stands in the world, then out; out at once when it is refused
local ticks, stay = nil, nil
local function out(why) print("[lt] quit: " .. why); getCore():quitToDesktop() end
Events.OnGameStart.Add(function()
    local mods = getActivatedMods()
    local t = {}
    for i = 0, mods:size() - 1 do t[#t + 1] = tostring(mods:get(i)) end
    print("[lt] in the world, client=" .. tostring(isClient()) .. ", mods: " .. table.concat(t, " "))
    ticks = getTimestampMs()
end)
local refused
Events.OnConnectFailed.Add(function(m, d) print("[lt] refused: " .. tostring(m) .. " " .. tostring(d)); refused = getTimestampMs() end)
Events.OnFETick.Add(function() if refused and getTimestampMs() - refused > 4000 then refused = nil; out("refused") end end)
local shot
Events.OnTick.Add(function()
    if not ticks then return end
    local s = (getTimestampMs() - ticks) / 1000
    if not shot and s > 14 then
        shot = true
        local n = getOnlinePlayers() and getOnlinePlayers():size() or 0
        print("[lt] players here: " .. n .. ", item of the server's mod: " .. tostring(getScriptManager():getItem(LT_ITEM or "Base.Axe") ~= nil))
        getCore():TakeFullScreenshot("lt.png")
    end
    if s > (LT_STAY or 22) then ticks = nil; out("done") end
end)

-- LT_HOST: the main menu's Host button instead of a join; the game starts the server itself and connects to it
if LT_HOST then
    local wait, done = 60, false
    Events.OnFETick.Add(function()
        if done or isClient() or not MainScreen.instance or not MainScreen.instance.onlineCoopScreen then return end
        wait = wait - 1
        if wait > 0 then return end
        done = true
        local s = MainScreen.instance.onlineCoopScreen
        MainScreen.instance.bottomPanel:setVisible(false)
        s:aboutToShow(); s:setVisible(true)
        s.accountNameEntry:setText("anna")
        print("[lt] hosting " .. tostring(CoopConnection.servername) .. ", memory " .. tostring(CoopConnection.memory))
        s:onStartButtonDown(s.startButton, 0, 0)
    end)
    Events.OnCoopServerMessage.Add(function(tag, cookie, payload)
        if tag ~= "ping" and tag ~= "pong" then print("[lt] server says " .. tostring(tag) .. " " .. tostring(payload)) end
    end)
end
