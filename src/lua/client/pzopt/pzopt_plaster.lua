-- pzopt: liquidPlaster (2026-12-28): a wall that was plastered loses its blood, as a painted one does. ISPaintAction:perform asks for
-- it (cleanWallBlood), the game's ISPlasterAction does not. IsoObject.pzoptPlastered does nothing with the option or liquidBlood off.

local wrapped

local function wrap()
    if not ISPlasterAction or not ISPlasterAction.perform or ISPlasterAction.perform == wrapped then return end
    local perform = ISPlasterAction.perform
    wrapped = function(self)
        local wall = self.thumpable
        if wall and wall.pzoptPlastered then wall:pzoptPlastered() end
        return perform(self)
    end
    ISPlasterAction.perform = wrapped
end

Events.OnGameStart.Add(wrap) -- after every mod's files: whoever replaced the action keeps theirs
