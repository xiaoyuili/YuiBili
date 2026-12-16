package com.yuilittle.bili

import android.content.Context
import android.util.Log
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

internal class LaunchMemory {
    private val recent = LinkedHashMap<String, Any>()

    @Synchronized fun put(value: Any): String {
        val key = UUID.randomUUID().toString()
        recent[key] = value
        if (recent.size > 3) recent.remove(recent.keys.first())
        return key
    }

    @Synchronized fun get(key: String): Any? = recent[key]
}

internal object LaunchPayloads {
    private val memory = LaunchMemory()
    private val writer = Executors.newSingleThreadExecutor()

    fun <T : Any> put(context: Context, value: T, encode: (T) -> String): String {
        val key = memory.put(value)
        val app = context.applicationContext
        writer.execute {
            try {
                persist(File(app.noBackupFilesDir, "launch_queues"), key, encode(value))
            } catch (e: Exception) {
                Log.w("LaunchPayloads", "Unable to save queue", e)
            }
        }
        return key
    }

    internal fun persist(dir: File, key: String, text: String) {
        dir.mkdirs()
        val temp = File(dir, "$key.tmp")
        temp.writeText(text)
        check(temp.renameTo(File(dir, key)))
        // 写入串行执行，其他临时文件只可能来自上次中断的写入。
        val files = dir.listFiles().orEmpty().filter { it.name != key }
        files.filter { it.extension == "tmp" }.forEach { it.delete() }
        files.filter { it.extension != "tmp" }.sortedByDescending { it.lastModified() }.drop(11).forEach { it.delete() }
    }

    inline fun <reified T : Any> read(context: Context, key: String, decode: (String) -> T?): T? {
        (memory.get(key) as? T)?.let { return it }
        return restore(File(context.noBackupFilesDir, "launch_queues"), key, decode)
    }

    inline fun <T> restore(dir: File, key: String, decode: (String) -> T?): T? {
        if (key.length != 36 || runCatching { UUID.fromString(key).toString() }.getOrNull() != key) return null
        return try { decode(File(dir, key).readText()) } catch (_: Exception) { null }
    }
}
