-- pzopt: these Lua files are in the game folder but the Java side did not load. An in-game update on Windows from a build before
--  2026-12-25 ends like this (issue #162: the old updater could not replace the agent's jar and took it out of the launcher file), and so does
--  a game update the installed build is not for. Say so once in the main menu, with the way out; the game itself runs as without the mod.

local shown = false

local function check()
    if shown or getPerformance().getPzoptUpdateState ~= nil then return end
    shown = true
    local text = "PZ Optimization is installed but did not start: the game runs without it.\n\n"
        .. "This happens after an in-game update that could not finish, or after a game update.\n"
        .. "To fix it, close the game and run the installer or the launcher again. Your settings are kept."
    local w, h = 620, 200
    local d = ISModalDialog:new((getCore():getScreenWidth() - w) / 2, (getCore():getScreenHeight() - h) / 2, w, h, text, true, nil, function(_, button)
        if button.internal == "YES" then openUrl("https://github.com/xD3I/PZ_Optimization/blob/master/docs/guide/install.md") end
    end)
    d:initialise()
    d.yes:setTitle("HOW TO")
    d.no:setTitle("CLOSE")
    d:addToUIManager()
    d:setAlwaysOnTop(true)
end

Events.OnMainMenuEnter.Add(check)
