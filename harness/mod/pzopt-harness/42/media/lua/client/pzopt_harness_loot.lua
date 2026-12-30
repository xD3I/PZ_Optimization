-- pzopt harness: pzopt.LimbRig's round "loot" (2026-12-30). The rig stands the player at a corpse and sets PzoptLootBody; this opens the loot window on it, presses the
-- game's own Loot all, waits for the timed actions, says where every item went and sets PzoptLootBody back to nil.
local job = nil

local function names(list)
    local t = {}
    for _, item in ipairs(list) do table.insert(t, item:getType()) end
    return table.concat(t, " ")
end

local function done(text)
    if job then -- as it was: the game saves the window's state in the player's own layout.ini
        local page = getPlayerData(0).lootInventory
        if not job.pin then page:collapse() end
        page:setVisible(job.visible)
    end
    print("[pzopt-loot] " .. text)
    job = nil
    PzoptLootBody = nil
end

local function tick()
    local body = PzoptLootBody
    if not body then return end
    local player, now = getPlayer(), getTimestampMs()
    local page = getPlayerData(0).lootInventory
    if not job then
        job = { start = now, items = {}, pin = page.pin == true, visible = page:getIsVisible() }
        if PzoptLootTaken then -- what the last body wore: the game takes only what fits
            for _, item in ipairs(PzoptLootTaken) do player:getInventory():Remove(item) end
        end
        PzoptLootTaken = job.items
        page:setVisible(true); page:setPinned(); page.isCollapsed = false; page:clearMaxDrawHeight()
        page:refreshBackpacks()
        local found = nil
        for _, button in ipairs(page.backpacks) do
            if button.inventory == body:getContainer() then found = button end
        end
        if not found then return done("FAIL the loot window does not list the body") end
        page:selectContainer(found)
        page:refreshBackpacks()
        local items = body:getContainer():getItems()
        for i = 0, items:size() - 1 do table.insert(job.items, items:get(i)) end
        job.worn = body:getWornItems():size()
        print("[pzopt-loot] body has " .. #job.items .. " items, wears " .. job.worn .. ": " .. names(job.items))
        page.inventoryPane:lootAll()
        return
    end
    local queue = ISTimedActionQueue.getTimedActionQueue(player)
    local busy = queue and queue.queue and #queue.queue > 0
    if (busy or now - job.start < 1000) and now - job.start < 60000 then return end
    local got, lost = 0, {}
    for _, item in ipairs(job.items) do
        if item:getContainer() == player:getInventory() then got = got + 1 else table.insert(lost, item) end
    end
    done((got == #job.items and "OK" or "FAIL") .. " took " .. got .. " of " .. #job.items .. " in " .. (now - job.start) .. " ms, carrying " .. string.format("%.1f of %d", player:getInventory():getCapacityWeight(), player:getInventory():getCapacity()) .. ", not taken: " .. names(lost))
end

Events.OnTick.Add(function()
    local ok, err = pcall(tick)
    if not ok then done("FAIL " .. tostring(err)) end
end)
