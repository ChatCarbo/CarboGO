package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.decompressZstd
import java.io.File
import java.io.IOException

/**
 * Installe les paquets de données embarqués dans l'APK (fichiers .zst du dossier assets/data)
 * dans le stockage interne, décompressés, puis ouvre le cœur Rust.
 * Les fichiers ne sont réécrits que si le manifeste a changé.
 */
object CarboData {
    private val FILES = listOf("network.sqlite", "timetable.bin")

    fun open(context: Context): CarboGo? {
        val dir = File(context.filesDir, "data").apply { mkdirs() }
        val bundled = try {
            context.assets.open("data/manifest.json").bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            null
        }
        val installed = File(dir, "manifest.json")
        val upToDate = installed.exists() && installed.readText() == bundled &&
            FILES.all { File(dir, it).exists() }
        if (bundled != null && !upToDate) {
            for (name in FILES) {
                val tmp = File(context.cacheDir, "$name.zst")
                context.assets.open("data/$name.zst").use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                decompressZstd(tmp.path, File(dir, name).path)
                tmp.delete()
            }
            installed.writeText(bundled)
        }
        if (FILES.any { !File(dir, it).exists() }) return null
        return CarboGo.open(File(dir, "network.sqlite").path, File(dir, "timetable.bin").path)
    }
}
