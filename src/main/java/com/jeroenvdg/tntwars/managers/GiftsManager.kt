package com.jeroenvdg.tntwars.managers

import com.destroystokyo.paper.event.server.ServerTickStartEvent
import com.jeroenvdg.minigame_utilities.Textial
import com.jeroenvdg.minigame_utilities.Textial.Companion.deserialize
import com.jeroenvdg.minigame_utilities.intersects
import com.jeroenvdg.tntwars.EventBus
import com.jeroenvdg.tntwars.TNTWars
import com.jeroenvdg.tntwars.game.GameManager
import com.jeroenvdg.tntwars.game.Team
import com.jeroenvdg.tntwars.listeners.OwnershipData
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.getOwner
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.getOwnership
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.setOwner
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.setGiftOwnership
import com.jeroenvdg.tntwars.listeners.WorldOwnershipManager.Companion.isGiftTnt
import com.jeroenvdg.tntwars.managers.mapManager.ActiveMap
import com.jeroenvdg.tntwars.misc.GiftsSpawner
import com.jeroenvdg.tntwars.misc.ItemDeserialization
import com.jeroenvdg.tntwars.player.PlayerManager
import com.jeroenvdg.tntwars.services.pumpkins.HikariPumpkinStatsService
import com.sk89q.worldedit.math.BlockVector3
import net.kyori.adventure.key.Key
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.FireworkEffect
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Fire
import org.bukkit.boss.BarColor
import org.bukkit.boss.BarStyle
import org.bukkit.boss.BossBar
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.entity.TNTPrimed
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.entity.ExplosionPrimeEvent
import org.bukkit.event.HandlerList
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.potion.PotionEffect
import org.bukkit.potion.PotionEffectType
import org.bukkit.scheduler.BukkitTask
import org.bukkit.util.Vector
import se.tomte.gift.GiftPlugin
import se.tomte.gift.gift.GiftGroup
import se.tomte.gift.tnt_framework.TNTEffect
import java.io.File
import java.util.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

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
        //GiftPlugin.instance.gifts.condition = {player, gift -> print("test");PlayerManager.instance.get(player)!!.team.isGameTeam }
        GiftPlugin.instance.gifts.condition = { player, _ ->
            val hasSpace = player.inventory.firstEmpty() != -1
            val isGameTeam =
                PlayerManager.instance.get(player)?.team?.isGameTeam == true

            if (!hasSpace) {
                player.sendMessage("§c§lYour Inventory is full!")
            }

            hasSpace && isGameTeam
        }

        GiftPlugin.instance.gifts.onGiftOpen = { player, gift ->
            onBlockBreak(player, gift)
        }

        GiftPlugin.instance.gifts.onGiftOpen = {player, gift -> onBlockBreak(player, gift) }
        TNTTypes.addAll()
    }

    private fun handleMapChanged(map: ActiveMap) {
        TNTTypes.active.clear()
        GiftPlugin.instance.gifts.animator.removeAll()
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


    /**
     * All logic pertaining to opening the gift
     */
    private fun onBlockBreak(player: Player, group: GiftGroup) {
        val reward = getGiftLoottable()

        player.playSound(
            player,
            Sound.ENTITY_PLAYER_LEVELUP,
            SoundCategory.MASTER,
            100.0f,
            1.0f
        )

        val leftovers = player.inventory.addItem(reward)

        leftovers.values.forEach { item ->
            player.world.dropItemNaturally(player.location, item)
        }

        player.sendMessage(
            Component.text("You earned a ", NamedTextColor.GREEN)
                .append(reward.displayName())
                .append(Component.text("!", NamedTextColor.GREEN))
        )
    }
    /**
     * Roll chances for the gift lootable
     */
    private fun getGiftLoottable(): ItemStack {
        val file = File(plugin.dataFolder, "config.yml")

        val config = YamlConfiguration().apply {
            load(file)
        }

        val loottable = checkNotNull(
            config.getConfigurationSection("loottable")
        ) {
            "Missing loottable section in ${file.absolutePath}"
        }

        val entries = loottable.getKeys(false).map { key ->
            checkNotNull(loottable.getConfigurationSection(key)) {
                "Invalid loottable entry: $key"
            }
        }.filter {
            val chance = it.getDouble("chance")
            chance.isFinite() && chance > 0.0
        }

        check(entries.isNotEmpty()) {
            "The loottable contains no entries with positive chances!"
        }

        val totalWeight = entries.sumOf {
            it.getDouble("chance")
        }

        var roll = Random.nextDouble(totalWeight)

        for (entry in entries) {
            roll -= entry.getDouble("chance")

            if (roll < 0.0) {
                val data = checkNotNull(entry.getConfigurationSection("data")) {
                    "Missing data in ${entry.currentPath}"
                }

                return deserializeGift(data)
            }
        }

        val data = checkNotNull(
            entries.last().getConfigurationSection("data")
        ) {
            "Missing data in the last loottable entry"
        }

        return deserializeGift(data)
    }

    private fun deserializeGift(data: ConfigurationSection): ItemStack {
        val id = data.getString("id")
            ?: error("Gift is missing its item ID")

        val count = data.getInt("count", 1)

        val components = data.getConfigurationSection("components")

        val input = if (components != null) {
            val componentData = components.getKeys(false)
                .joinToString(",") { key ->
                    "$key=${ItemDeserialization.toSnbt(components.get(key))}"
                }

            "$id[$componentData]"
        } else {
            id
        }

        return Bukkit.getItemFactory().createItemStack(input).apply {
            amount = count
        }
    }

    @EventHandler
    private fun onPlayerQuit(event: PlayerQuitEvent) = removeNotification(event.player.uniqueId)

    fun dispose() {
        disposed = true
        TNTTypes.active.clear()
        EventBus.onMapChanged -= ::handleMapChanged
        HandlerList.unregisterAll(this)
        groups.clear()
        roundTotals.clear()
        clearNotifications()
    }

    @EventHandler
    private fun onGiftTick(event: ServerTickStartEvent) {
        TNTTypes.active.entries.removeIf { (tnt, effect) ->
            if (!tnt.isValid || tnt.isDead) return@removeIf true
            effect.perTick(tnt)
            false
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    private fun onGiftPrime(event: ExplosionPrimeEvent) {
        val tnt = event.entity as? TNTPrimed ?: return
        val effect = TNTTypes.active.remove(tnt) ?: return
        val map = GameManager.instance.currentMap ?: return
        val location = tnt.location
        Bukkit.getScheduler().runTask(plugin, Runnable {
            if (disposed || GameManager.instance.currentMap !== map || map.gracePeriodActive) return@Runnable
            effect.onExplosion(location, tnt)
        })
    }

    private data class Notification(val bar: BossBar, val hideTask: BukkitTask)

    private val Block.position get() = BlockVector3.at(x, y, z)
}

internal object TNTTypes {
    val active = HashMap<TNTPrimed, TNTEffect>()

    private abstract class GiftEffect : TNTEffect() {
        final override fun onCreate(tntPrimed: TNTPrimed) {
            if (GameManager.instance.isGameWorld(tntPrimed.world)) {
                // TomteGifts passes only the igniter to its delayed callback. Take over
                // these charges so each effect fires once with the actual TNT, even for dispensers.
                GiftPlugin.instance.tnt.manager.trackedTNT.remove(tntPrimed)
                if (!tntPrimed.isGiftTnt()) tntPrimed.setGiftOwnership(tntPrimed.getOwnership())
                active[tntPrimed] = this
            }
            configure(tntPrimed)
        }

        abstract fun configure(tntPrimed: TNTPrimed)
    }

    private fun ownershipOf(origin: Entity?): OwnershipData? {
        if (origin is Player) {
            return OwnershipData(origin.uniqueId.toString(), PlayerManager.instance.get(origin)?.team)
        }
        return origin?.getOwnership()
    }

    fun protectsTerrain(location: Location, ownership: OwnershipData?): Boolean {
        val map = GameManager.instance.currentMap ?: return true
        if (map.managedWorld.world != location.world || ownership?.team?.isGameTeam != true) return true
        val block = location.toBlockLocation()
        return isOwnIsland(block, ownership) || map.protectedRegions.any { it.region?.intersects(block) == true }
    }

    private fun isOwnIsland(
        location: Location,
        ownership: OwnershipData?
    ): Boolean {
        val team = ownership?.team ?: return false

        return GameManager.instance.activeMap
            .teamRegions[team]
            ?.intersects(location) == true
    }

    private fun inheritOwnership(
        tnt: TNTPrimed,
        origin: Entity?,
        ownership: OwnershipData? = ownershipOf(origin)
    ) {
        tnt.setGiftOwnership(ownership)
        tnt.source = if (origin is TNTPrimed) origin.source else origin
    }

    private fun canDamage(
        target: LivingEntity,
        ownership: OwnershipData?
    ): Boolean {
        if (target !is Player) return true

        val user = PlayerManager.instance.get(target) ?: return false

        if (user.team.isSpectatorTeam) return false

        // The original placer can always damage themselves.
        if (ownership?.owner == target.uniqueId.toString()) {
            return true
        }

        // Prevent friendly fire.
        return ownership?.team == null || user.team != ownership.team
    }

    fun addAll() {
        val manager = GiftPlugin.instance.tnt.manager

        manager.addEffect(FireEffect)
        manager.addEffect(InfernoEffect)
        manager.addEffect(ChemicalEffect)
        manager.addEffect(ClusterEffect)
        manager.addEffect(LightningEffect)
        manager.addEffect(DoomsdayEffect)
        manager.addEffect(DoomsdaySiloEffect)
        manager.addEffect(DoomsdayPulseEffect)
    }

    private val LightningEffect = object : GiftEffect() {
        override val key: String
            get() = "lightning"
        override val tntName: Component
            get() = Component.text("Lightning TNT", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, true)
        override val tntMaterial: Material
            get() = Material.RESIN_BRICKS

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 8f
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            tntPrimed.world.spawnParticle(Particle.ELECTRIC_SPARK, tntPrimed.location, 4, 0.35, 0.4, 0.35, 0.05)
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            world.strikeLightningEffect(location)

        }
    }

    private val ClusterEffect = object : GiftEffect() {
        override val key: String
            get() = "cluster"
        override val tntName: Component
            get() = Component.text("Cluster TNT", NamedTextColor.GOLD)
        override val tntMaterial: Material
            get() = Material.CHISELED_RESIN_BRICKS

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 4.5f
        }

        override fun perTick(tntPrimed: TNTPrimed) {}

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val count = 9

            for (i in 0 until count) {
                val angle = (2.0 * Math.PI * i) / count
                val velocity = Vector(Math.cos(angle) * 0.45, 0.65, Math.sin(angle) * 0.45)

                world.spawn(location, TNTPrimed::class.java) { sub ->
                    sub.fuseTicks = 25 + (i * 2)
                    sub.yield = 3.2f
                    sub.velocity = velocity
                    inheritOwnership(sub, origin)
                }
            }
        }
    }

    private val FireEffect = object : GiftEffect() {
        override val key: String
            get() = "fire"
        override val tntName: Component
            get() = Component.text("Flame TNT").decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, true).color(
                NamedTextColor.RED)
        override val tntMaterial: Material
            get() = Material.COMMAND_BLOCK

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val radius = 4
            val map = GameManager.instance.currentMap ?: return
            val ownership = ownershipOf(origin)
            if (protectsTerrain(location, ownership)) return

            Bukkit.getScheduler().runTaskLater(TNTWars.instance, Runnable {
                if (GameManager.instance.currentMap !== map || map.gracePeriodActive) return@Runnable
                val centerX = location.blockX
                val centerY = location.blockY
                val centerZ = location.blockZ

                for (x in -radius..radius) {
                    for (y in -radius..radius) {
                        for (z in -radius..radius) {
                            val block = world.getBlockAt(centerX + x, centerY + y, centerZ + z)
                            if (block.type != Material.AIR && block.type != Material.CAVE_AIR && block.type != Material.VOID_AIR) {
                                continue
                            }

                            val below = block.getRelative(BlockFace.DOWN)
                            if (below.type.isSolid && below.type.isOccluding &&
                                !protectsTerrain(block.location, ownership) && !protectsTerrain(below.location, ownership)) {
                                block.type = Material.FIRE
                            }
                        }
                    }
                }
            }, 1L)
        }

        override fun perTick(tntPrimed: TNTPrimed) {}

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 5f
        }
    }

    private val InfernoEffect = object : GiftEffect() {


        override val key: String
            get() = "inferno"
        override val tntName: Component
            get() = Component.text("Inferno TNT").decoration(TextDecoration.ITALIC, false).decoration(TextDecoration.BOLD, true).color(
                TextColor.color(255, 150, 100))
        override val tntMaterial: Material
            get() = Material.REPEATING_COMMAND_BLOCK

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 5f
            tntPrimed.isGlowing = true
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            val loc = tntPrimed.location
            val world = loc.world ?: return
            val tick = tntPrimed.ticksLived

            val radius = 1.25
            val angle1 = tick * 0.45
            val angle2 = angle1 + PI
            val yOffset = sin(tick * 0.25) * 0.6 + 0.4

            val p1 = loc.clone().add(cos(angle1) * radius, yOffset, sin(angle1) * radius)
            val p2 = loc.clone().add(cos(angle2) * radius, -yOffset + 0.6, sin(angle2) * radius)

            world.spawnParticle(Particle.FLAME, p1, 4, 0.05, 0.05, 0.05, 0.02)
            world.spawnParticle(Particle.FLAME, p2, 4, 0.05, 0.05, 0.05, 0.02)
            world.spawnParticle(Particle.LAVA, loc, 2, 0.25, 0.25, 0.25, 0.0)
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val center = location.clone().add(0.5, 0.5, 0.5)

            val ownership = ownershipOf(origin)
            val map = GameManager.instance.currentMap ?: return

            // Immediate shockwave ring + rising ember burst
            spawnParticleRing(world, center, radius = 3.5, points = 48, particle = Particle.FLAME, speed = 0.08)
            spawnParticleRing(world, center.clone().add(0.0, 0.4, 0.0), radius = 2.0, points = 32, particle = Particle.LAVA, speed = 0.05)
            world.spawnParticle(Particle.EXPLOSION_EMITTER, center, 2, 0.5, 0.5, 0.5, 0.0)

            // Spinning fountain launching 30 Fire TNT entities
            val totalTnt = 30
            val fountainTicks = 45L // ~2.25 seconds
            val interval = (fountainTicks / totalTnt).coerceAtLeast(1L)

            var spawned = 0
            var taskId = -1
            taskId = Bukkit.getScheduler().runTaskTimer(TNTWars.instance, Runnable {
                if (spawned >= totalTnt || GameManager.instance.currentMap !== map || map.gracePeriodActive) {
                    Bukkit.getScheduler().cancelTask(taskId)
                    return@Runnable
                }

                val progress = spawned.toDouble() / totalTnt
                val spinAngle = spawned * 0.72
                val spread = 0.26 + progress * 0.38

                val velocity = Vector(
                    cos(spinAngle) * spread,
                    0.78 + sin(progress * PI) * 0.28,
                    sin(spinAngle) * spread
                )

                val spawnLoc = center.clone().add(cos(spinAngle) * 0.35, 0.35, sin(spinAngle) * 0.35)
                val subTnt = world.spawn(spawnLoc, TNTPrimed::class.java) { primed ->
                    inheritOwnership(primed, origin, ownership)
                    GiftPlugin.instance.tnt.manager.trackTNT("fire", primed)

                    //if (owner != null) primed.setOwner(owner!!)

                    primed.fuseTicks = 35 + (spawned % 25)
                    primed.yield = 5f
                    primed.velocity = velocity
                }

                spawnFountainBurst(world, spawnLoc, spinAngle, spawned)

                spawned++
            }, 1L, interval).taskId
        }

        private fun spawnFountainBurst(world: org.bukkit.World, origin: Location, angle: Double, index: Int) {
            // 1. Spiral jet stream shooting upward
            for (i in 1..6) {
                val t = i * 0.35
                val spiral = angle + i * 0.55
                val pt = origin.clone().add(cos(spiral) * 0.45, t, sin(spiral) * 0.45)
                world.spawnParticle(Particle.FLAME, pt, 2, 0.02, 0.02, 0.02, 0.01)
            }

            // 2. Rotating star / flower petal ring
            val petals = 6
            val ringRadius = 1.6
            for (p in 0 until petals) {
                val theta = angle + (2.0 * PI * p) / petals
                val x = cos(theta) * ringRadius
                val z = sin(theta) * ringRadius
                val y = sin(theta * 2.0 + index * 0.3) * 0.55
                world.spawnParticle(
                    Particle.DUST,
                    origin.clone().add(x, y, z),
                    1,
                    0.0, 0.0, 0.0, 0.0,
                    Particle.DustOptions(if (p % 2 == 0) Color.ORANGE else Color.RED, 1.8f)
                )
            }

            // 3. Secondary ember/smoke crown
            world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, origin, 4, 0.35, 0.35, 0.35, 0.02)
            world.spawnParticle(Particle.DRIPPING_LAVA, origin, 5, 0.4, 0.2, 0.4, 0.0)
        }

        private fun spawnParticleRing(
            world: org.bukkit.World,
            center: Location,
            radius: Double,
            points: Int,
            particle: Particle,
            speed: Double
        ) {
            for (i in 0 until points) {
                val theta = (2.0 * PI * i) / points
                val pos = center.clone().add(cos(theta) * radius, 0.0, sin(theta) * radius)
                world.spawnParticle(particle, pos, 1, 0.0, 0.0, 0.0, speed)
            }
        }
    }

    private val ChemicalEffect = object : GiftEffect() {
        override val key: String
            get() = "chemical"
        override val tntName: Component
            get() = Component.text("Chemical TNT", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false).decoration(
                TextDecoration.BOLD, true)
        override val tntMaterial: Material
            get() = Material.CHAIN_COMMAND_BLOCK

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 4.5f
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            val loc = tntPrimed.location
            val world = loc.world ?: return
            val tick = tntPrimed.ticksLived

            // Pressurized acid vapor drifting upward + orbiting droplets
            val acidDust = Particle.DustOptions(Color.fromRGB(140, 255, 0), 1.3f)
            world.spawnParticle(Particle.DUST, loc.clone().add(0.0, 0.7, 0.0), 3, 0.25, 0.35, 0.25, 0.0, acidDust)

            val angle = tick * 0.5
            val r = 0.75
            val orbit = loc.clone().add(cos(angle) * r, 0.4 + sin(tick * 0.3) * 0.2, sin(angle) * r)
            world.spawnParticle(Particle.DUST, orbit, 1, 0.02, 0.02, 0.02, 0.0, Particle.DustOptions(Color.fromRGB(250, 204, 21), 1.0f))

            if (tick % 6 == 0) {
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, loc.clone().add(0.0, 0.8, 0.0), 1, 0.1, 0.1, 0.1, 0.02)
            }
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val center = location.clone().add(0.5, 0.5, 0.5)

            val ownership = ownershipOf(origin)
            val cloudRadius = 5.5
            val durationTicks = 80L
            val tickInterval = 4L
            val damagePerPulse = 4.5

            val acidGreen = Particle.DustOptions(Color.fromRGB(158, 255, 0), 2.0f)
            val darkLime = Particle.DustOptions(Color.fromRGB(60, 180, 0), 2.4f)
            val hazardYellow = Particle.DustOptions(Color.fromRGB(250, 204, 21), 1.6f)

            world.playSound(center, Sound.BLOCK_BREWING_STAND_BREW, 1.5f, 0.6f)
            world.playSound(center, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 1.4f, 0.7f)
            spawnRing(world, center, cloudRadius * 0.8, 36, acidGreen)

            var elapsed = 0L
            var taskId = -1
            taskId = Bukkit.getScheduler().runTaskTimer(TNTWars.instance, Runnable {
                if (elapsed >= durationTicks) {
                    Bukkit.getScheduler().cancelTask(taskId)
                    return@Runnable
                }

                // 1. Visual toxic dome (lightweight so 2-3 stacked clouds stay smooth)
                spawnRing(world, center, cloudRadius, 20, if (elapsed % 8L == 0L) acidGreen else darkLime)
                for (i in 0 until 18) {
                    val r = kotlin.random.Random.nextDouble() * cloudRadius
                    val theta = kotlin.random.Random.nextDouble() * 2.0 * PI
                    val y = kotlin.random.Random.nextDouble() * 3.0
                    val pt = center.clone().add(cos(theta) * r, y, sin(theta) * r)
                    world.spawnParticle(
                        Particle.DUST, pt, 1, 0.15, 0.15, 0.15, 0.0,
                        if (i % 4 == 0) hazardYellow else acidGreen
                    )
                }
                world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, center.clone().add(0.0, 0.8, 0.0), 4, 2.0, 0.8, 2.0, 0.01)

                // 2. Insane damage + debuffs to anyone inside the cloud
                world.getNearbyEntities(center, cloudRadius, 3.5, cloudRadius)
                    .filterIsInstance<LivingEntity>()
                    .forEach { target ->
                        if (!canDamage(target, ownership)) return@forEach
                        if (target.location.distanceSquared(center) <= cloudRadius * cloudRadius) {

                            if (origin != null) {
                                target.damage(damagePerPulse, origin)
                            } else {
                                target.damage(damagePerPulse)
                            }

                            target.noDamageTicks = 0

                            target.addPotionEffect(PotionEffect(PotionEffectType.POISON, 35, 1, false, true, true))
                            target.addPotionEffect(PotionEffect(PotionEffectType.NAUSEA, 45, 0, false, false, false))
                        }
                    }

                elapsed += tickInterval
            }, 1L, tickInterval).taskId
        }

        private fun spawnRing(
            world: World,
            center: Location,
            radius: Double,
            points: Int,
            dust: Particle.DustOptions
        ) {
            for (i in 0 until points) {
                val theta = (2.0 * PI * i) / points
                val pos = center.clone().add(cos(theta) * radius, 0.2, sin(theta) * radius)
                world.spawnParticle(Particle.DUST, pos, 1, 0.0, 0.0, 0.0, 0.0, dust)
            }
        }
    }

    private val DoomsdayEffect = object : GiftEffect() {
        override val key: String
            get() = "doomsday"
        override val tntName: Component
            get() = Component.text("DOOMSDAY", NamedTextColor.DARK_RED)
                .decorate(TextDecoration.BOLD, TextDecoration.ITALIC)
        override val tntMaterial: Material
            get() = Material.TEST_BLOCK

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 18f
            tntPrimed.isGlowing = true

            val sound = net.kyori.adventure.sound.Sound.sound(
                Key.key("minecraft", "tntwars.doomsday_siren"), // e.g. "tntwars.doomsday_siren"
                net.kyori.adventure.sound.Sound.Source.MASTER,
                1f,
                1f
            )
            Bukkit.getOnlinePlayers().forEach { player ->
                player.playSound(sound)
            }
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            val loc = tntPrimed.location
            val world = loc.world ?: return
            val tick = tntPrimed.ticksLived

            // Spinning crimson warning ring + dark smoke pillar
            val radius = 1.6
            val angle = tick * 0.4
            val ring = Particle.DustOptions(Color.fromRGB(180, 0, 20), 1.8f)
            for (i in 0 until 8) {
                val a = angle + (2.0 * PI * i) / 8
                world.spawnParticle(
                    Particle.DUST,
                    loc.clone().add(cos(a) * radius, 0.3, sin(a) * radius),
                    1, 0.0, 0.0, 0.0, 0.0, ring
                )
            }
            world.spawnParticle(Particle.SMOKE, loc.clone().add(0.0, 0.8, 0.0), 6, 0.3, 0.4, 0.3, 0.04)
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val center = location.clone().add(0.5, 0.5, 0.5)

            val followUps = listOf("doomsday_silo", "doomsday_pulse", "inferno")
            for (i in 0 until 14) {
                val angle = (2.0 * PI * i) / 14
                val isSilo = i % 3 == 0
                val velocity = Vector(
                    cos(angle) * if (isSilo) 0.35 else 0.95,
                    if (isSilo) 0.35 else 0.95,
                    sin(angle) * if (isSilo) 0.35 else 0.95
                )
                val key = followUps[i % followUps.size]

                world.spawn(center, TNTPrimed::class.java) { primed ->
                    primed.fuseTicks = if (isSilo) 28 + i else 45 + (i * 3)
                    primed.yield = if (isSilo) 9f else 6f
                    primed.velocity = velocity
                    inheritOwnership(primed, origin)
                    GiftPlugin.instance.tnt.manager.trackTNT(key, primed)
                }
            }

            val ashDust = Particle.DustOptions(Color.fromRGB(60, 60, 60), 2.5f)
            val fireDust = Particle.DustOptions(Color.fromRGB(255, 80, 0), 2.2f)
            val ownership = ownershipOf(origin)
            val map = GameManager.instance.currentMap ?: return
            val waveRadii = listOf(8.0, 16.0, 26.0, 36.0, 46.0)

            waveRadii.forEachIndexed { index, r ->
                Bukkit.getScheduler().runTaskLater(TNTWars.instance, Runnable {
                    if (GameManager.instance.currentMap !== map || map.gracePeriodActive) return@Runnable
                    val points = (r * 1.5).toInt().coerceIn(16, 72)
                    for (i in 0 until points) {
                        val theta = (2.0 * PI * i) / points
                        val pLoc = center.clone().add(cos(theta) * r, 0.5, sin(theta) * r)
                        world.spawnParticle(
                            Particle.DUST,
                            pLoc,
                            1, 0.0, 0.0, 0.0, 0.0,
                            if (i % 4 == 0) fireDust else ashDust
                        )
                    }

                    // Trigger spaced real explosions along the wave so terrain is blasted naturally
                    val blastCount = 8 + index * 2
                    for (b in 0 until blastCount) {
                        val theta = (2.0 * PI * b) / blastCount
                        val blastLoc = center.clone().add(cos(theta) * r, 0.0, sin(theta) * r)
                        val canBreak = !protectsTerrain(blastLoc, ownership)
                        val strength = if (canBreak && map.tntStrength >= 0) map.tntStrength else 6.0f
                        world.createExplosion(blastLoc, strength, canBreak, canBreak, origin)
                    }
                }, (index * 4L) + 1L)
            }
        }
    }

    private val DoomsdaySiloEffect = object : GiftEffect() {
        override val key: String
            get() = "doomsday_silo"
        override val tntName: Component
            get() = Component.text("Silo Charge", NamedTextColor.RED)
                .decorate(TextDecoration.BOLD)
        override val tntMaterial: Material
            get() = Material.TEST_INSTANCE_BLOCK

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 1f
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            val loc = tntPrimed.location
            val world = loc.world ?: return
            world.spawnParticle(Particle.FALLING_LAVA, loc.clone().add(0.0, 0.4, 0.0), 3, 0.25, 0.2, 0.25, 0.0)
            world.spawnParticle(Particle.SMOKE, loc.clone().add(0.0, 0.6, 0.0), 2, 0.1, 0.2, 0.1, 0.02)
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val center = location.clone().add(0.5, 0.5, 0.5)
            val ownership = ownershipOf(origin)
            val radius = 14.0
            val radiusSq = radius * radius

            world.playSound(center, Sound.ENTITY_WARDEN_SONIC_BOOM, 2.0f, 0.7f)
            world.spawnParticle(Particle.SONIC_BOOM, center, 2, 0.4, 0.4, 0.4, 0.0)

            world.getNearbyEntities(center, radius, radius, radius)
                .filterIsInstance<LivingEntity>()
                .forEach { target ->
                    if (!canDamage(target, ownership)) return@forEach
                    val distSq = target.location.distanceSquared(center)
                    if (distSq <= radiusSq && distSq > 0.01) {
                        val away = target.location.toVector().subtract(center.toVector()).normalize()
                        val falloff = 1.0 - (sqrt(distSq) / radius)
                        target.velocity = target.velocity.add(away.multiply(1.4 * falloff).setY(0.55))

                        val dmg = 35.0 * falloff
                        if (origin != null) target.damage(dmg, origin) else target.damage(dmg)
                    }
                }

            // Shape 2: 4-point cross + 6-point tilted crown ring (10 cluster TNTs total)
            val directions = buildList {
                // Cardinal cross
                for (i in 0 until 4) {
                    val a = (PI / 2.0) * i
                    add(Vector(cos(a) * 0.95, 0.72, sin(a) * 0.95))
                }
                // Offset hex ring with higher arc
                for (i in 0 until 6) {
                    val a = (PI / 6.0) + (2.0 * PI * i) / 6.0
                    add(Vector(cos(a) * 0.62, 1.05, sin(a) * 0.62))
                }
            }

            directions.forEachIndexed { i, velocity ->
                world.spawn(center, TNTPrimed::class.java) { primed ->
                    primed.fuseTicks = 30 + (i * 2)
                    primed.yield = 3.2f
                    primed.velocity = velocity
                    inheritOwnership(primed, origin)
                    GiftPlugin.instance.tnt.manager.trackTNT("cluster", primed)
                }
            }
        }
    }

    private val DoomsdayPulseEffect = object : GiftEffect() {
        override val key: String
            get() = "doomsday_pulse"
        override val tntName: Component
            get() = Component.text("Pulse Charge", NamedTextColor.GOLD)
                .decorate(TextDecoration.BOLD)
        override val tntMaterial: Material
            get() = Material.TEST_INSTANCE_BLOCK

        override fun configure(tntPrimed: TNTPrimed) {
            tntPrimed.yield = 6.5f
        }

        override fun perTick(tntPrimed: TNTPrimed) {
            val loc = tntPrimed.location
            val world = loc.world ?: return
            val tick = tntPrimed.ticksLived
            val dust = Particle.DustOptions(Color.fromRGB(255, 110, 20), 1.5f)
            val angle = tick * 0.6
            world.spawnParticle(
                Particle.DUST,
                loc.clone().add(cos(angle) * 0.9, 0.3, sin(angle) * 0.9),
                1, 0.0, 0.0, 0.0, 0.0, dust
            )
        }

        override fun onExplosion(location: Location, origin: Entity?) {
            val world = location.world ?: return
            val center = location.clone().add(0.5, 0.5, 0.5)

            // Shape 1: Tight vertical helix (8 cluster TNTs spiraling along Y)
            val helixCount = 8
            for (i in 0 until helixCount) {
                val t = i.toDouble() / helixCount
                val angle = i * 1.15
                val radius = 0.22 + t * 0.25
                val velocity = Vector(cos(angle) * radius, 0.45 + t * 0.65, sin(angle) * radius)

                world.spawn(center, TNTPrimed::class.java) { primed ->
                    primed.fuseTicks = 24 + (i * 3)
                    primed.yield = 3.2f
                    primed.velocity = velocity
                    inheritOwnership(primed, origin)
                    GiftPlugin.instance.tnt.manager.trackTNT("cluster", primed)
                }
            }
        }
    }
}