package com.jeroenvdg.tntwars.listeners

import com.jeroenvdg.tntwars.TNTWars
import com.jeroenvdg.tntwars.game.GameManager
import com.jeroenvdg.tntwars.game.Team
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.getOwner
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.getOwnership
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.isGiftTnt
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.setOwnership
import com.jeroenvdg.tntwars.managers.TNTTypes
import com.jeroenvdg.tntwars.managers.mapManager.ActiveMap
import com.jeroenvdg.minigame_utilities.intersects
import com.sk89q.worldedit.bukkit.BukkitAdapter
import com.sk89q.worldedit.math.BlockVector3
import com.sk89q.worldedit.regions.CuboidRegion
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.data.type.TNT
import org.bukkit.entity.EntityType
import org.bukkit.entity.WindCharge
import org.bukkit.entity.TNTPrimed
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.*
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.ExplosionPrimeEvent
import org.bukkit.util.Vector

class BlockListener : Listener {
    private val tntExplosionOwners = HashMap<BlockExplodeEvent, OwnershipData>()

    @EventHandler(priority = EventPriority.LOWEST)
    private fun onBlockPlaced(event: BlockPlaceEvent) {
        if (!GameManager.instance.isGameWorld(event.block.world)) return

        val user = TNTWars.instance.playerManager.get(event.player) ?: return
        if (user.team.isSpectatorTeam) {
            event.isCancelled = true
            return
        }

        val block = event.blockPlaced
        if (isBlockInRegion(block.location, TNTWars.instance.gameManager.activeMap)) {
            event.isCancelled = true
            return
        }

        user.onBlockPlaced.invoke(event)
        if (event.isCancelled) return

        val material = block.type
        if (material != Material.TNT && material != Material.DISPENSER) return
        event.block.setOwnership(OwnershipData(event.player.uniqueId.toString(), user.team))
    }

    @EventHandler
    fun onBlockWindCharged(event: EntityExplodeEvent) {
        if (!GameManager.instance.isGameWorld(event.entity.world)) return

        val entity = event.entity
        if (entity is WindCharge) {
            event.blockList().removeIf { it.blockData is org.bukkit.block.data.type.Dispenser || it.blockData is TNT }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private fun onBlockBreak(event: BlockBreakEvent) {
        if (!isBlockInRegion(event.block.location, TNTWars.instance.gameManager.activeMap)) return
        val player = event.player
        val location = event.block.location.clone()
        location.y += 1
        if (TNTWars.instance.server.onlinePlayers.filter { it.name != player.name && it in location.getNearbyPlayers(1.0) }
                .any {
                    it.location.toBlockLocation() == location.toBlockLocation()
                }) {
            player.sendMessage(Component.text("You cannot break blocks under your teammate").color(NamedTextColor.RED))
        }
        event.isCancelled = true
    }

    @EventHandler
    private fun onLiquidFlowEvent(event: BlockFromToEvent) {
        val block = event.toBlock
        if (!GameManager.instance.isGameWorld(block.world)) return
        if (block.type != Material.AIR) return
        if (block.location.y > TNTWars.instance.gameManager.activeMap.voidHeight) return
        event.isCancelled = true
    }

    @EventHandler
    private fun onBlockPush(event: BlockPistonExtendEvent) {
        if (!GameManager.instance.isGameWorld(event.block.world)) return

        val directionVector = event.direction.direction
        val map = TNTWars.instance.gameManager.activeMap

        for (block in event.blocks.plus(event.block)) {
            if (!isVectorInRegion(
                    block.location.toVector().add(directionVector),
                    map
                ) && !isBlockInRegion(block.location, map)
            ) continue
            event.isCancelled = true
            return
        }
    }

    @EventHandler
    private fun onBlockPull(event: BlockPistonRetractEvent) {
        if (!GameManager.instance.isGameWorld(event.block.world)) return

        val directionVector = event.direction.direction
        val map = TNTWars.instance.gameManager.activeMap

        for (block in event.blocks) {
            if (!isVectorInRegion(
                    block.location.toVector().add(directionVector),
                    map
                ) && !isBlockInRegion(block.location, map)
            ) continue
            event.isCancelled = true
            return
        }
    }

    @EventHandler
    private fun onEntityChaneToBlock(event: EntityChangeBlockEvent) {
        if (!isBlockInRegion(event.block.location, TNTWars.instance.gameManager.activeMap)) return
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private fun onTNTKaboom(event: BlockExplodeEvent) {
        if (!GameManager.instance.isGameWorld(event.block.world)) return

        event.yield = 0f

        val block = event.block
        val ownership = block.getOwnership()
        // Keep the same attribution used by anti-grief until MONITOR, after ownership cleanup.
        if (ownership?.explosionSource == EntityType.TNT) tntExplosionOwners[event] = ownership
        if (ownership?.explosionSource != null) block.setOwnership(ownership.copy(explosionSource = null))
        if (handleExplosion(ownership?.team, ownership?.owner, block.location, event.blockList())) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private fun onExplosionPrime(event: ExplosionPrimeEvent) {
        if (!GameManager.instance.isGameWorld(event.entity.world)) return
        val map = GameManager.instance.activeMap
        if (map.gracePeriodActive) {
            event.isCancelled = true
            return
        }

        val tnt = event.entity as? TNTPrimed ?: return
        if (!tnt.isGiftTnt()) return
        if (TNTTypes.protectsTerrain(tnt.location, tnt.getOwnership())) {
            event.fire = false
        } else if (map.tntStrength >= 0) {
            // Apply map strength here to avoid an unattributed second explosion.
            event.radius = map.tntStrength
        }
    }

    @EventHandler(ignoreCancelled = true)
    private fun onGiftIgnition(event: BlockIgniteEvent) {
        val tnt = event.ignitingEntity as? TNTPrimed ?: return
        if (!tnt.isGiftTnt() || !GameManager.instance.isGameWorld(event.block.world)) return
        if (TNTTypes.protectsTerrain(event.block.location, tnt.getOwnership())) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    private fun onTNTExploded(event: EntityExplodeEvent) {
        val entity = event.entity
        if (!GameManager.instance.isGameWorld(entity.world)) return

        val map = GameManager.instance.activeMap
        val ownership = entity.getOwnership()
        val team = ownership?.team
        val owner = ownership?.owner

        if (entity is TNTPrimed && entity.isGiftTnt()) {
            event.yield = 0f
            // Doomsday waves originate away from the parent. Check each blast and its edges.
            if (TNTTypes.protectsTerrain(event.location, ownership)) {
                event.blockList().clear()
            } else {
                event.blockList().removeIf { TNTTypes.protectsTerrain(it.location, ownership) }
            }
            return
        }

        if (map.tntStrength < 0 || (team != null && map.teamRegions[team]?.intersects(entity.location) == true)) {
            event.yield = 0f
            if (handleExplosion(team, owner, entity.location, event.blockList())) {
                event.isCancelled = true
            }
            return
        }

        val block = entity.location.block
        block.setOwnership(OwnershipData(owner, team, explosionSource = entity.type))

        event.isCancelled = true
        try {
            event.location.world.createExplosion(event.location, map.tntStrength)
        } finally {
            // Also clear the source marker if no BlockExplodeEvent was fired.
            block.getOwnership()?.takeIf { it.explosionSource != null }?.let {
                block.setOwnership(it.copy(explosionSource = null))
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    private fun onEntityExplosionProcessed(event: EntityExplodeEvent) {
        if (!GameManager.instance.isGameWorld(event.entity.world)) return
        val ownership = (event.entity as? TNTPrimed)?.getOwnership()
    }

    @EventHandler(priority = EventPriority.MONITOR)
    private fun onBlockExplosionProcessed(event: BlockExplodeEvent) {
        val ownership = tntExplosionOwners.remove(event)
        if (event.isCancelled || !GameManager.instance.isGameWorld(event.block.world)) return
    }

    private fun isBlockInRegion(location: Location, map: ActiveMap): Boolean {
        val world = location.world ?: return false
        if (!GameManager.instance.isGameWorld(world)) return false

        val point = BukkitAdapter.adapt(location).toBlockPoint()
        return isBlockPointInRegion(point, map)
    }

    private fun isVectorInRegion(vector: Vector, map: ActiveMap): Boolean {
        val point = BlockVector3.at(vector.x, vector.y, vector.z)
        return isBlockPointInRegion(point, map)
    }

    private fun isBlockPointInRegion(point: BlockVector3, map: ActiveMap): Boolean {
        for (mapRegion in map.protectedRegions) {
            val region = mapRegion.region ?: continue
            if (!region.intersects(point)) continue
            return true
        }
        return false
    }

    private fun handleExplosion(team: Team?, owner: String?, center: Location, blocklist: MutableList<Block>): Boolean {
        if (team != null) {
            if (team.isSpectatorTeam) {
                return true
            }

            val bounds = GameManager.instance.activeMap.teamRegions[team]
            if (bounds != null && bounds.intersects(center)) {
                if (owner == null) {
                    blocklist.clear()
                } else {
                    blocklist.removeIf { it.getOwner() != owner }
                }
                return false
            }
        }

        val tntBounds = CuboidRegion.fromCenter(BukkitAdapter.adapt(center).toBlockPoint(), 7)
        val mapRegions = GameManager.instance.activeMap.protectedRegions

        for (mapRegion in mapRegions) {
            val region = mapRegion.region ?: continue
            if (!region.intersects(tntBounds)) continue

            blocklist.removeIf { region.intersects(it.location) }
            if (blocklist.size == 0) {
                break
            }
        }
        return false
    }
}
