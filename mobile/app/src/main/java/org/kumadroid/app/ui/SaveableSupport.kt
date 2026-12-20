package org.kumadroid.app.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import org.json.JSONArray
import org.json.JSONObject
import org.kumadroid.app.data.MonitorTag

internal val JsonObjectSaver = Saver<JSONObject, String>(
    save = { it.toString() },
    restore = { JSONObject(it) },
)

internal val NullableJsonObjectSaver = Saver<JSONObject?, String>(
    save = { it?.toString().orEmpty() },
    restore = { if (it.isEmpty()) null else JSONObject(it) },
)

internal val StringSetSaver = listSaver<Set<String>, String>(
    save = { it.toList() },
    restore = { it.toSet() },
)

internal val IntSetSaver = listSaver<Set<Int>, Int>(
    save = { it.toList() },
    restore = { it.toSet() },
)

internal val LongSetSaver = listSaver<Set<Long>, Long>(
    save = { it.toList() },
    restore = { it.toSet() },
)

internal val LongListSaver = listSaver<List<Long>, Long>(
    save = { it },
    restore = { it },
)

internal val TagValuesSaver = Saver<Map<Long, String>, String>(
    save = { values ->
        JSONObject().apply {
            values.forEach { (id, value) -> put(id.toString(), value) }
        }.toString()
    },
    restore = { raw ->
        val obj = JSONObject(raw)
        val keys = obj.keys()
        buildMap {
            while (keys.hasNext()) {
                val key = keys.next()
                val id = key.toLongOrNull() ?: continue
                put(id, obj.optString(key))
            }
        }
    },
)

internal val MonitorTagListSaver = Saver<List<MonitorTag>, String>(
    save = { tags ->
        JSONArray().apply { tags.forEach { put(it.json) } }.toString()
    },
    restore = { raw ->
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let(::MonitorTag) }
    },
)
