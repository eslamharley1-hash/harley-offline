package com.harley.offline

import android.content.Context
import org.json.JSONObject

object Prefs {
    private const val FILE = "harley"

    fun s(ctx: Context, k: String, d: String): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(k, d) ?: d

    fun put(ctx: Context, k: String, v: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(k, v).apply()
    }

    fun i(ctx: Context, k: String, d: Int): Int =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(k, d)

    fun putInt(ctx: Context, k: String, v: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(k, v).apply()
    }

    fun b(ctx: Context, k: String, d: Boolean): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(k, d)

    fun putBool(ctx: Context, k: String, v: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(k, v).apply()
    }

    fun ranks(ctx: Context): MutableMap<String, String> {
        val out = HashMap<String, String>()
        try {
            val o = JSONObject(s(ctx, "ranks", "{}"))
            for (key in o.keys()) out[key] = o.optString(key)
        } catch (e: Exception) {
        }
        return out
    }

    fun putRanks(ctx: Context, map: Map<String, String>) {
        val o = JSONObject()
        for ((k, v) in map) o.put(k, v)
        put(ctx, "ranks", o.toString())
    }
}
