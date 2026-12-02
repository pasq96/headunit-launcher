package com.pasq96.headunit.media

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

enum class SourceKind { HD, SD, USB }

/** A mounted storage volume: [dir] is its root, [label] the name shown to the user. */
class Volume(val kind: SourceKind, val label: String, val dir: File) {
    fun contains(path: String) = path == dir.path || path.startsWith(dir.path + "/")
}

fun List<Volume>.owning(path: String): Volume? = firstOrNull { it.contains(path) }

object Volumes {
    /** Mounted volumes, internal storage first; falls back to a plain /storage walk when StorageManager says nothing. */
    fun list(ctx: Context): List<Volume> {
        val sm = ctx.getSystemService(StorageManager::class.java)
        val out = ArrayList<Volume>()
        runCatching {
            for (v in sm.storageVolumes) {
                if (v.state != Environment.MEDIA_MOUNTED && v.state != Environment.MEDIA_MOUNTED_READ_ONLY) continue
                val root = root(v) ?: continue
                val label = runCatching { v.getDescription(ctx) }.getOrNull().orEmpty()
                val kind = when {
                    v.isPrimary -> SourceKind.HD
                    label.contains("sd", true) && !label.contains("usb", true) -> SourceKind.SD
                    else -> SourceKind.USB
                }
                out += Volume(kind, label.ifBlank { root.name }, root)
            }
        }
        if (out.none { it.kind == SourceKind.HD }) out.add(0, Volume(SourceKind.HD, "", internalRoot()))
        if (out.size == 1) {
            File("/storage").listFiles()
                ?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canRead() && out.none { v -> v.dir.path == it.path } }
                ?.forEach { out += Volume(SourceKind.USB, it.name, it) }
        }
        return out.sortedBy { it.kind.ordinal }
    }

    private fun root(v: StorageVolume): File? =
        if (Build.VERSION.SDK_INT >= 30) v.directory
        else runCatching { File(StorageVolume::class.java.getMethod("getPath").invoke(v) as String) }.getOrNull()

    @Suppress("DEPRECATION")
    private fun internalRoot(): File = Environment.getExternalStorageDirectory()
}
