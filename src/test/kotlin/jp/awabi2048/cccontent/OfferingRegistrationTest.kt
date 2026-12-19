package jp.awabi2048.cccontent

import jp.awabi2048.cccontent.features.npc.offering.*
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.configuration.file.YamlConfiguration
import com.destroystokyo.paper.profile.PlayerProfile
import com.destroystokyo.paper.profile.ProfileProperty
import net.kyori.adventure.text.Component
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.util.Base64

class OfferingRegistrationTest {
    @TempDir lateinit var directory: Path
    private fun texture(hash: String = "abc123", scheme: String = "https", timestamp: Long = 1): String = Base64.getEncoder().encodeToString(
        """{"timestamp":$timestamp,"profileId":"unrelated-$timestamp","textures":{"SKIN":{"url":"$scheme://textures.minecraft.net/texture/$hash"}}}""".toByteArray())
    private inline fun <reified T> stub(crossinline call: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ -> call(method.name) } as T
    private fun head(encoded: String, name: String = "箱入り大吟醸", lines: List<String> = listOf("説明")): SkullMeta {
        val profile = stub<PlayerProfile> { method ->
            when (method) { "getProperties" -> setOf(ProfileProperty("textures", encoded)); else -> error("Profile UUID/signature must not be read: $method") }
        }
        return stub { method ->
            when (method) {
                "getPlayerProfile" -> profile
                "displayName" -> Component.text(name)
                "lore" -> lines.map { Component.text(it) }
                else -> error("Unrelated head metadata must not be read: $method")
            }
        }
    }
    @Test fun sameTextureIgnoresTimestampProfileIdAndHttpScheme() {
        assertEquals(OfferingHeadIdentity.textureIdentity(texture(timestamp = 1)), OfferingHeadIdentity.textureIdentity(texture(scheme = "http", timestamp = 999)))
    }
    @Test fun invalidTexturesDoNotMatchAnything() {
        for (data in listOf("not-base64", Base64.getEncoder().encodeToString("{}".toByteArray()), Base64.getEncoder().encodeToString("""{"textures":{"SKIN":{"url":"https://example.com/texture/abc"}}}""".toByteArray()))) {
            assertNull(OfferingHeadIdentity.textureIdentity(data))
        }
    }
    @Test fun nameLoreAndTextureMustAllMatchButRecipePdcIsNotConsulted() {
        val template = OfferingHeadIdentity.fromHeadMeta(head(texture()))!!
        assertEquals(template, OfferingHeadIdentity.fromHeadMeta(head(texture(scheme = "http", timestamp = 999))))
        assertNotEquals(template, OfferingHeadIdentity.fromHeadMeta(head(texture(), name = "別の名前")))
        assertNotEquals(template, OfferingHeadIdentity.fromHeadMeta(head(texture(), lines = listOf("別の説明"))))
        assertNotEquals(template, OfferingHeadIdentity.fromHeadMeta(head(texture(hash = "abcdef"))))
        assertNotEquals(template, OfferingHeadIdentity.fromHeadMeta(head(texture(), lines = listOf("説明", "追加行"))))
    }
    @Test fun malformedRegisteredTextureIsRejected() {
        assertNull(OfferingHeadIdentity.fromHeadMeta(head("broken")))
    }
    @Test fun savedBytesSurviveReloadAndReplacement() {
        val file = directory.resolve("offerings/boxed_daiginjo.yml").toFile()
        val store = OfferingTemplateStorage(file)
        assertNull(store.load())
        val original = byteArrayOf(1, 2, 3, -1)
        store.save(original)
        assertArrayEquals(original, OfferingTemplateStorage(file).load())
        val replacement = byteArrayOf(5, 6, 7)
        store.save(replacement)
        assertArrayEquals(replacement, OfferingTemplateStorage(file).load())
    }
    @Test fun corruptRegistrationIsNotSilentlyTreatedAsUnregistered() {
        val file = directory.resolve("boxed_daiginjo.yml").toFile()
        file.writeText("schema_version: 1\nitem_base64: ???\n")
        assertThrows(Exception::class.java) { OfferingTemplateStorage(file).load() }
        file.writeText("schema_version: 99\nitem_base64: AQ==\n")
        assertThrows(Exception::class.java) { OfferingTemplateStorage(file).load() }
    }
    @Test fun failedWriteKeepsPreviouslySavedBytes() {
        val file = directory.resolve("boxed_daiginjo.yml").toFile()
        val store = OfferingTemplateStorage(file)
        store.save(byteArrayOf(1, 2))
        val before = file.readText()
        assertThrows(Exception::class.java) { store.save(byteArrayOf()) }
        assertEquals(before, file.readText())
    }
}
