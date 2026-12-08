package com.example.data.local

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

class AtomicJsonStorage(private val context: Context) {

    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun <T> read(fileName: String, serializer: KSerializer<T>): T? {
        val target = File(context.filesDir, fileName)
        if (!target.exists() || target.length() == 0L) return null
        return runCatching {
            val raw = target.readText(Charsets.UTF_8)
            json.decodeFromString(serializer, raw)
        }.getOrNull()
    }

    /**
     * Atomically writes JSON by writing to a sibling .tmp file, syncing the file descriptor,
     * and renaming over the destination file so existing data is never partially written or corrupted.
     */
    fun <T> writeAtomic(fileName: String, value: T, serializer: KSerializer<T>) {
        val dir = context.filesDir
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val target = File(dir, fileName)
        val temp = File(dir, "$fileName.tmp")
        val encoded = json.encodeToString(serializer, value)

        FileOutputStream(temp).use { fos ->
            fos.write(encoded.toByteArray(Charsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }

        if (!temp.renameTo(target)) {
            if (target.exists()) {
                target.delete()
            }
            check(temp.renameTo(target)) {
                "Failed to atomically move ${temp.name} to ${target.name}"
            }
        }
    }
}
