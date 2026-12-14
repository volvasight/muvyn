package com.volvasight.muvyn.desktop.bot

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64

/**
 * The person's own bot token, in its own file next to the settings: never in the settings themselves, which go into
 * backups. Readable by the person only, where the system has file permissions.
 */
class BotTokenStore(private val file: File) {
    fun read(): String? = runCatching { file.readText().trim() }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun write(token: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.delete()
        val posix = file.toPath().fileSystem.supportedFileAttributeViews().contains("posix")
        if (posix) Files.createFile(tmp.toPath(), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
        tmp.writeText(cleanToken(token))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun clear() { file.delete() }
}

/** A pasted token without spaces, line breaks or the "Bot " some guides put before it. */
fun cleanToken(raw: String): String = raw.trim().replace(Regex("(?i)^bot\\s+"), "").replace(Regex("\\s"), "")

/** The bot's id: a token starts with it, in base64. */
fun botIdOf(token: String): String? {
    val head = token.substringBefore('.').takeIf { it.isNotEmpty() } ?: return null
    val id = runCatching { String(Base64.getUrlDecoder().decode(head.padEnd((head.length + 3) / 4 * 4, '='))) }.getOrNull() ?: return null
    return id.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
}

/** Adds the bot to a server with Connect and Speak (3145728) and its slash commands. */
fun inviteLink(token: String): String? = botIdOf(token)?.let {
    "https://discord.com/oauth2/authorize?client_id=$it&permissions=3145728&integration_type=0&scope=bot+applications.commands"
}
