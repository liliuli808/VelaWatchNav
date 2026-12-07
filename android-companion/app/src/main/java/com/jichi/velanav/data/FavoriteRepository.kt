package com.jichi.velanav.data

import android.content.Context
import com.jichi.velanav.model.FavoritePlace
import com.jichi.velanav.model.NavMode
import org.json.JSONArray

/**
 * 本地收藏夹持久化（最多 8 条，变更后通过 FAV_SYNC 同步至手表 @system.storage）
 */
class FavoriteRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadAll(): List<FavoritePlace> {
        val raw = prefs.getString(KEY_LIST, null) ?: return defaultSeed()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until minOf(arr.length(), MAX_FAVORITES)) {
                    add(FavoritePlace.fromJson(arr.getJSONObject(i)))
                }
            }
        } catch (_: Exception) {
            defaultSeed()
        }
    }

    fun saveAll(items: List<FavoritePlace>): List<FavoritePlace> {
        val capped = items.take(MAX_FAVORITES)
        val arr = JSONArray()
        capped.forEach { arr.put(it.toWireJson()) }
        prefs.edit().putString(KEY_LIST, arr.toString()).apply()
        return capped
    }

    fun upsert(place: FavoritePlace): List<FavoritePlace> {
        val current = loadAll().toMutableList()
        val idx = current.indexOfFirst { it.id == place.id }
        if (idx >= 0) {
            current[idx] = place
        } else {
            if (current.size >= MAX_FAVORITES) {
                current.removeAt(current.lastIndex)
            }
            current.add(place)
        }
        return saveAll(current)
    }

    fun delete(id: String): List<FavoritePlace> {
        val next = loadAll().filterNot { it.id == id }
        return saveAll(next)
    }

    fun findById(id: String): FavoritePlace? = loadAll().firstOrNull { it.id == id }

    private fun defaultSeed(): List<FavoritePlace> = listOf(
        FavoritePlace("home", "回家", 39.984154, 116.307490, NavMode.RIDE),
        FavoritePlace("work", "去公司", 39.992806, 116.310905, NavMode.RIDE)
    )

    companion object {
        private const val PREFS_NAME = "velanav_favorites_prefs"
        private const val KEY_LIST = "favorites_json"
        const val MAX_FAVORITES = 8
    }
}
