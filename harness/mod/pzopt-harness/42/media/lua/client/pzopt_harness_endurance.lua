-- pzopt harness, flag endurance_rig=1: does the player's endurance go down? For the Discord report of 2026-12-21
-- ("Faster containers: character stats gives you infinite endurance", key dsStats).
-- t=3 s: the stock IsoGameCharacter.exert(0.2); t=6..25 s running, 25..45 s sprinting (forceRun / forceSprint) while
-- the harness walk (explore=walk) holds the movement keys, the stock drain in IsoPlayer.updateEndurance; t=45 s: Stats.set(ENDURANCE, 0.3) straight. Once a second
-- the raw stat, the endurance moodle and the movement state go to console.txt ("[endurancerig]").
local function wanted()
    local reader = getFileReader("pzopt-harness.txt", false)
    if not reader then return false end
    local on = false
    while true do
        local line = reader:readLine()
        if line == nil then break end
        if string.match(line, "^%s*endurance_rig%s*=%s*1") then on = true end
    end
    reader:close()
    return on
end

if wanted() then
    local t0, last, exerted, setDone = nil, -1, false, false
    Events.OnPlayerUpdate.Add(function(p)
        if not p or p:getPlayerNum() ~= 0 then return end
        local now = getTimestampMs()
        t0 = t0 or now
        local s = math.floor((now - t0) / 1000)
        local st = p:getStats()
        if s >= 3 and not exerted then
            exerted = true
            local before = st:get(CharacterStat.ENDURANCE)
            p:exert(0.2)
            print(string.format("[endurancerig] exert 0.2: %.4f -> %.4f", before, st:get(CharacterStat.ENDURANCE)))
        end
        if s >= 6 and s < 45 then
            -- the movement keys come from the harness walk (explore=walk); the game's input turns these into running
            p:setForceRun(s < 25)
            p:setForceSprint(s >= 25)
        end
        if s >= 45 and not setDone then
            setDone = true
            p:setForceRun(false)
            p:setForceSprint(false)
            st:set(CharacterStat.ENDURANCE, 0.3)
            print(string.format("[endurancerig] set 0.3 -> %.4f", st:get(CharacterStat.ENDURANCE)))
            -- what was stored against what get() answers (a mod may replace Stats.get: Viewpoint, 2026-12-22)
            st:set(CharacterStat.HUNGER, 0.42)
            print(string.format("[endurancerig] set hunger 0.42 -> get %.4f, stored: %s", st:get(CharacterStat.HUNGER),
                (string.gsub(tostring(st), "%s+", " "))))
        end
        if s ~= last then
            last = s
            print(string.format("[endurancerig] t=%d endurance=%.4f last=%.4f fatigue=%.4f | moodle=%d | running=%s sprinting=%s moving=%s x=%.1f y=%.1f | unlimited=%s god=%s mult=%.4f",
                s, st:get(CharacterStat.ENDURANCE), st:getLastEndurance(), st:get(CharacterStat.FATIGUE),
                p:getMoodles():getMoodleLevel(MoodleType.ENDURANCE),
                tostring(p:isRunning()), tostring(p:isSprinting()), tostring(p:isPlayerMoving()), p:getX(), p:getY(),
                tostring(p:isUnlimitedEndurance()), tostring(p:isGodMod()), getGameTime():getMultiplier()))
        end
    end)
end
