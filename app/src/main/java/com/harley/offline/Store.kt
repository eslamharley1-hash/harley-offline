package com.harley.offline

import android.content.Context
import org.json.JSONObject
import java.io.File

data class Msg(
    val id: String,
    val senderId: String,
    val sender: String,
    val text: String,
    val ts: Long,
    val via: String,
    val hops: Int
) {
    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("i", id)
        o.put("s", senderId)
        o.put("n", sender)
        o.put("t", text)
        o.put("ts", ts)
        o.put("v", via)
        o.put("h", hops)
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): Msg = Msg(
            o.optString("i"),
            o.optString("s"),
            o.optString("n"),
            o.optString("t"),
            o.optLong("ts"),
            o.optString("v"),
            o.optInt("h")
        )
    }
}

class Store(ctx: Context) {
    private val file = File(ctx.filesDir, "chat.jsonl")

    fun load(): List<Msg> {
        val all = ArrayList<Msg>()
        if (!file.exists()) return all
        try {
            file.forEachLine { line ->
                if (line.isNotBlank()) {
                    try {
                        all.add(Msg.fromJson(JSONObject(line)))
                    } catch (e: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
        }
        if (all.size > 300) {
            return ArrayList(all.subList(all.size - 300, all.size))
        }
        return all
    }

    fun append(m: Msg) {
        try {
            file.appendText(m.toJson().toString() + "\n")
        } catch (e: Exception) {
        }
    }

    fun clear() {
        try {
            file.delete()
        } catch (e: Exception) {
        }
    }
}
