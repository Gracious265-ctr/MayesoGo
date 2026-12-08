package com.mayesogo.app.data.local

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/** Encodes selected option ids for storage in [AnswerEntity.selection]. */
object SelectionCodec {
    private val gson = Gson()
    private val listType = object : TypeToken<List<Long>>() {}.type

    fun encode(optionIds: Collection<Long>): String =
        gson.toJson(optionIds.distinct().sorted())

    fun decode(json: String?): List<Long> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            gson.fromJson<List<Long>>(json, listType) ?: emptyList()
        }.getOrDefault(emptyList())
    }
}
