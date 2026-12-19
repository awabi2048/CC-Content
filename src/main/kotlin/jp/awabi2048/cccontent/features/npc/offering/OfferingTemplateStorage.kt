package jp.awabi2048.cccontent.features.npc.offering

import org.bukkit.configuration.file.YamlConfiguration
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.AtomicMoveNotSupportedException
import java.util.Base64

/** A damaged registration must never silently fall back to the built-in offering. */
class OfferingTemplateStorage(private val file: File) {
    fun load(): ByteArray? {
        if (!file.exists()) return null
        val yaml = YamlConfiguration().also { it.load(file) }
        check(yaml.getInt("schema_version") == 1) { "${file.path}: 未対応の奉納品登録データです" }
        val encoded = requireNotNull(yaml.getString("item_base64")) { "${file.path}: item_base64 がありません" }
        return Base64.getDecoder().decode(encoded).also { require(it.isNotEmpty()) { "${file.path}: 登録アイテムが空です" } }
    }
    fun save(bytes: ByteArray) {
        require(bytes.isNotEmpty()) { "登録アイテムが空です" }
        val yaml = YamlConfiguration().also {
            it.set("schema_version", 1)
            it.set("item_base64", Base64.getEncoder().encodeToString(bytes))
        }
        val parent = file.absoluteFile.parentFile.toPath()
        Files.createDirectories(parent)
        val temp = Files.createTempFile(parent, "offering-", ".tmp")
        try {
            Files.writeString(temp, yaml.saveToString(), Charsets.UTF_8)
            try { Files.move(temp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: AtomicMoveNotSupportedException) { Files.move(temp, file.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        } finally { Files.deleteIfExists(temp) }
    }
}
