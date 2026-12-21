package com.apkup.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.reflect.Type
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Thread-safe in-memory and atomically persisted JSON ETag/release cache shared across
 * forge repositories (GitLab, Codeberg/Forgejo).
 */
internal class PersistentForgeReleaseCache<T>(
    private val cacheFileProvider: () -> File?,
    private val gson: Gson,
    private val valueType: Type,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val isValueValid: (T) -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        internal const val DEFAULT_MAX_ENTRIES = 200
    }

    data class Entry<T>(
        val etag: String? = null,
        val value: T,
        val timestamp: Long = 0L
    )

    private val entries = ConcurrentHashMap<String, Entry<T>>()
    private val ioLock = Any()

    @Volatile
    private var loaded = false

    private val dirty = AtomicBoolean(false)

    private val mapType: Type = TypeToken.getParameterized(
        Map::class.java,
        String::class.java,
        TypeToken.getParameterized(Entry::class.java, valueType).type
    ).type

    suspend fun ensureLoaded() {
        if (loaded) return
        withContext(Dispatchers.IO) {
            if (loaded) return@withContext
            synchronized(ioLock) {
                if (loaded) return@synchronized
                loaded = true
                val file = cacheFileProvider() ?: return@synchronized
                if (!file.isFile) return@synchronized
                runCatching {
                    val loadedMap: Map<String, Entry<T>?>? = file.reader(Charsets.UTF_8).use { reader ->
                        gson.fromJson(reader, mapType)
                    }
                    loadedMap?.forEach { (key, entry) ->
                        @Suppress("SENSELESS_COMPARISON")
                        if (key.isNotBlank() && entry != null && entry.value != null && isValueValid(entry.value)) {
                            entries.putIfAbsent(key, entry)
                        }
                    }
                }
            }
        }
    }

    fun get(key: String): Entry<T>? = entries[key]

    /**
     * Stores [value] and [etag] under [key]. Marks the cache dirty only when the entry is new
     * or when either [etag] or [value] actually changed.
     */
    fun put(key: String, etag: String?, value: T): Boolean {
        if (key.isBlank()) return false
        var changed = false
        entries.compute(key) { _, existing ->
            if (existing != null && existing.etag == etag && existing.value == value) {
                existing
            } else {
                changed = true
                Entry(
                    etag = etag,
                    value = value,
                    timestamp = clock()
                )
            }
        }
        if (changed) {
            dirty.set(true)
        }
        return changed
    }

    fun isDirty(): Boolean = dirty.get()

    suspend fun persistIfDirty() {
        if (!dirty.get()) return
        val file = cacheFileProvider() ?: return
        withContext(Dispatchers.IO) {
            synchronized(ioLock) {
                if (!dirty.compareAndSet(true, false)) return@synchronized
                runCatching {
                    file.parentFile?.mkdirs()
                    val snapshot = entries.entries
                        .sortedByDescending { it.value.timestamp }
                        .take(maxEntries)
                        .associate { it.key to it.value }
                    val tempFile = File(file.parentFile, "${file.name}.tmp")
                    try {
                        tempFile.writer(Charsets.UTF_8).use { writer ->
                            gson.toJson(snapshot, mapType, writer)
                        }
                        try {
                            Files.move(
                                tempFile.toPath(),
                                file.toPath(),
                                StandardCopyOption.REPLACE_EXISTING,
                                StandardCopyOption.ATOMIC_MOVE
                            )
                        } catch (_: AtomicMoveNotSupportedException) {
                            Files.move(
                                tempFile.toPath(),
                                file.toPath(),
                                StandardCopyOption.REPLACE_EXISTING
                            )
                        }
                    } finally {
                        if (tempFile.exists()) {
                            runCatching { tempFile.delete() }
                        }
                    }
                }
            }
        }
    }
}
