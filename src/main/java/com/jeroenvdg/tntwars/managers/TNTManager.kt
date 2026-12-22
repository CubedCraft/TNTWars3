package com.jeroenvdg.tntwars.managers

import com.destroystokyo.paper.ParticleBuilder
import com.jeroenvdg.minigame_utilities.Textial.Companion.deserialize
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.entity.Entity
import org.bukkit.entity.TNTPrimed
import se.tomte.gift.GiftPlugin
import se.tomte.gift.tnt_framework.TNTEffect

class TNTManager {
    private val effectManager = GiftPlugin.instance.tnt.manager

    init {
        effectManager.addEffect(
            object : TNTEffect() {
                override val key = "frozen_tnt"
                override val tntName = deserialize("&b&lFrozen TNT")
                override val tntMaterial = Material.COMMAND_BLOCK

                override fun onExplosion(location: Location, origin: Entity?) {
                    location.getNearbyPlayers(2.0).forEach {
                        it.freezeTicks = 4
                    }
                }

                override fun perTick(tntPrimed: TNTPrimed) {
                    ParticleBuilder(Particle.SOUL_FIRE_FLAME)
                        .location(tntPrimed.location)
                        .receivers(Bukkit.getOnlinePlayers())
                        .offset(1.5, 0.0, 1.5)
                        .count(4)
                        .spawn()
                }

                override fun onCreate(tntPrimed: TNTPrimed) {
                    tntPrimed.yield *= 2
                }
            })
    }
}