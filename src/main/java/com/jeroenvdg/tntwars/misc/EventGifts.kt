package com.jeroenvdg.tntwars.misc

import com.jeroenvdg.tntwars.game.Team
import com.sk89q.worldedit.math.BlockVector3
import org.bukkit.Location
import se.tomte.gift.gift.GiftGroup

/** Only pumpkins placed by the event can score, and each position can score once. */
class EventGifts {
    private val gifts = HashMap<GiftGroup, Team>()

    fun add(position: GiftGroup, team: Team) {
        gifts[position] = team
    }

    fun remove(position: GiftGroup) {
        gifts.remove(position)
    }

    fun destroy(position: GiftGroup, attackingTeam: Team?): Boolean {
        val defendingTeam = gifts.remove(position) ?: return false
        return attackingTeam?.isGameTeam == true && defendingTeam.isGameTeam && attackingTeam != defendingTeam
    }

    fun clear() = gifts.clear()
}
