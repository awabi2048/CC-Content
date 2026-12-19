package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.request.DeadChestRecoveryRules
import me.crylonz.deadchest.ChestData
import me.crylonz.deadchest.DeadChestLoader
import me.crylonz.deadchest.DeadChestManager
import me.crylonz.deadchest.utils.ConfigKey
import me.crylonz.deadchest.utils.DeadChestConfig
import org.bukkit.Location
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.Date
import java.util.UUID

/** Exercises the official 4.31.1 timer implementation with the user's 1800s configuration. */
class DeadChest431CompatibilityTest {
    private val owner = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val origin = 1800000000000L
    private var oldConfig: DeadChestConfig? = null
    private var privateSeconds = 1800
    private var publicSeconds = 300
    private var loot = false
    @BeforeEach fun setup() {
        oldConfig = DeadChestLoader.config
        val plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { _, method, _ -> error("Unexpected plugin call: ${method.name}") } as Plugin
        DeadChestLoader.config = object : DeadChestConfig(plugin) {
            override fun getInt(key: ConfigKey): Int = when (key) {
                ConfigKey.DEADCHEST_DURATION -> privateSeconds
                ConfigKey.LOOT_PUBLIC_DURATION -> publicSeconds
                else -> error("Unexpected int config: $key")
            }
            override fun getBoolean(key: ConfigKey): Boolean = when (key) {
                ConfigKey.LOOT_ENABLED -> loot
                else -> error("Unexpected boolean config: $key")
            }
        }
    }
    @AfterEach fun cleanup() { DeadChestLoader.config = oldConfig }
    private fun chest(infinite: Boolean = false, xp: Int = 0) = ChestData(
        emptyList(), Location(null, 0.0, 64.0, 0.0), "test", owner, Date(origin), infinite, false,
        null, null, null, null, null, "world", xp
    )
    @Test fun standardChestExpiresAfterThirtyMinutes() {
        val c = chest()
        assertTrue(DeadChestRecoveryRules.canRecover(owner, c, Date(origin + 1799999)))
        assertFalse(DeadChestRecoveryRules.canRecover(owner, c, Date(origin + 1800001)))
    }
    @Test fun infiniteFlagOverridesConfiguredDuration() {
        val c = chest(infinite = true)
        val time = Date(origin + 86400000)
        assertTrue(DeadChestRecoveryRules.canRecover(owner, c, time))
        assertEquals(-1L, DeadChestManager.getCurrentPhaseRemainingMillis(c, time))
    }
    @Test fun currentConfigWithoutLootHasNoExtraPublicLifetime() {
        assertFalse(DeadChestRecoveryRules.canRecover(owner, chest(), Date(origin + 1801000)))
    }
    @Test fun optionalPublicPhaseIsRecognizedByDeadChestRules() {
        loot = true
        val c = chest()
        assertTrue(DeadChestRecoveryRules.canRecover(owner, c, Date(origin + 1900000)))
        assertTrue(DeadChestManager.isPublicLootPhase(c, Date(origin + 1900000)))
        assertFalse(DeadChestRecoveryRules.canRecover(owner, c, Date(origin + 2100001)))
    }
    @Test fun zeroDurationIsInfiniteEvenWithoutPermissionFlag() {
        privateSeconds = 0
        assertTrue(DeadChestRecoveryRules.canRecover(owner, chest(), Date(origin + 86400000)))
    }
    @Test fun onlyTheChestOwnerCanRecoverViaShrine() {
        assertFalse(DeadChestRecoveryRules.canRecover(UUID.randomUUID(), chest(), Date(origin)))
    }
    @Test fun storedXpIsExposedByVersion4311() {
        assertEquals(123, chest(xp = 123).xpStored)
    }
}
