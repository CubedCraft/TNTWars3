package com.jeroenvdg.tntwars.managers

import com.jeroenvdg.minigame_utilities.Textial
import com.jeroenvdg.minigame_utilities.Textial.Companion.deserialize
import com.jeroenvdg.tntwars.EventBus
import com.jeroenvdg.tntwars.TNTWars
import com.jeroenvdg.tntwars.game.Team
import com.jeroenvdg.tntwars.managers.mapManager.ActiveMap
import com.jeroenvdg.tntwars.misc.GiftsSpawner
import com.jeroenvdg.tntwars.player.PlayerManager
import com.jeroenvdg.tntwars.services.pumpkins.HikariPumpkinStatsService
import com.sk89q.worldedit.math.BlockVector3
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.boss.BarColor
import org.bukkit.boss.BarStyle
import org.bukkit.boss.BossBar
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.scheduler.BukkitTask
import se.tomte.gift.GiftPlugin
import se.tomte.gift.gift.GiftGroup
import java.util.*

class GiftsManager(private val plugin: TNTWars) : Listener {
    val stats = plugin.services.getServiceOptional(HikariPumpkinStatsService::class.java)
    private val groups get()= GiftPlugin.instance.gifts.animator.groups
    private val roundTotals = HashMap<UUID, Int>()
    private val notifications = HashMap<UUID, Notification>()

    @Volatile
    private var disposed = false
    val isEnabled get() = stats != null && plugin.config.gameConfig.season.equals("halloween", ignoreCase = true)

    init {
        if (stats == null && plugin.config.gameConfig.season.equals("halloween", ignoreCase = true)) {
            plugin.logger.warning("Pumpkin event disabled: mySQL.enabled must be true to persist pumpkin totals.")
        }
        EventBus.onMapChanged += ::handleMapChanged
        plugin.addEventListener(this)
        GiftPlugin.instance.gifts.condition = {player, gift -> print("test");PlayerManager.instance.get(player)!!.team.isGameTeam }
        GiftPlugin.instance.gifts.onGiftOpen = {player, gift -> onBlockBreak(player, gift) }
    }

    private fun handleMapChanged(map: ActiveMap) {
        groups.clear()
        roundTotals.clear()
        clearNotifications()
        if (isEnabled) GiftsSpawner().spawn(map, plugin.config.gameConfig.giftsPerTeam)
    }

    private fun showNotification(player: Player, amount: Int, total: Long) {
        val previous = notifications.remove(player.uniqueId)
        previous?.hideTask?.cancel()
        val bar = previous?.bar ?: Bukkit.createBossBar("", BarColor.YELLOW, BarStyle.SOLID)
        bar.setTitle(Textial.bossbar.str("&a+$amount &6Pumpkin${if (amount == 1) "" else "s"} &8• &7Total: &e$total"))
        bar.progress = 1.0
        bar.addPlayer(player)
        bar.isVisible = true
        val hideTask = Bukkit.getScheduler().runTaskLater(plugin, Runnable { removeNotification(player.uniqueId) }, 60L)
        notifications[player.uniqueId] = Notification(bar, hideTask)
    }

    fun getRoundTotal(playerId: UUID): Int = roundTotals[playerId] ?: 0

    private fun removeNotification(playerId: UUID) {
        val notification = notifications.remove(playerId) ?: return
        notification.hideTask.cancel()
        notification.bar.removeAll()
    }

    private fun clearNotifications() {
        notifications.keys.toList().forEach(::removeNotification)
    }

    private fun onBlockBreak(player: Player, group: GiftGroup) = player.sendMessage(deserialize("&7Test"))

    @EventHandler
    private fun onPlayerQuit(event: PlayerQuitEvent) = removeNotification(event.player.uniqueId)

    fun dispose() {
        disposed = true
        EventBus.onMapChanged -= ::handleMapChanged
        HandlerList.unregisterAll(this)
        groups.clear()
        roundTotals.clear()
        clearNotifications()
    }

    private data class Notification(val bar: BossBar, val hideTask: BukkitTask)

    private val Block.position get() = BlockVector3.at(x, y, z)

    companion object {
        private val pumpkinMaterials = setOf(Material.PUMPKIN, Material.CARVED_PUMPKIN, Material.JACK_O_LANTERN)
    }
}
