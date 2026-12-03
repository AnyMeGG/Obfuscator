package com.rootscope.toolkit.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * JSON facade over org.json (bundled with Android). Kept as one place so
 * module code never references org.json directly and unit tests can run a
 * JVM stub with the same surface (see app/src/test).
 */
object Json {
    fun parseObject(s: String): JSONObject? = try {
        JSONObject(s)
    } catch (e: Exception) {
        null
    }

    fun parseArray(s: String): JSONArray? = try {
        JSONArray(s)
    } catch (e: Exception) {
        null
    }

    fun obj(vararg pairs: Pair<String, Any?>): JSONObject {
        val o = JSONObject()
        for ((k, v) in pairs) o.put(k, v ?: JSONObject.NULL)
        return o
    }

    fun arr(items: List<Any?>): JSONArray {
        val a = JSONArray()
        for (i in items) a.put(i)
        return a
    }
}
