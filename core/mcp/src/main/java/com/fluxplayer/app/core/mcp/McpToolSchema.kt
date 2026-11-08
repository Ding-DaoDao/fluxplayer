package com.fluxplayer.app.core.mcp

import org.json.JSONObject

/** 扩展工具统一校验参数类型，避免把字符串误当布尔值或数字。 */
object McpToolSchema {
    fun validate(schema: JSONObject, arguments: JSONObject) {
        val properties = schema.getJSONObject("properties")
        require(arguments.keys().asSequence().all { properties.has(it) }) { "包含不支持的参数" }
        val required = schema.optJSONArray("required")
        if (required != null) {
            for (index in 0 until required.length()) {
                require(arguments.has(required.getString(index))) { "缺少参数：${required.getString(index)}" }
            }
        }
        arguments.keys().forEach { key ->
            val value = arguments.get(key)
            val definition = properties.getJSONObject(key)
            val valid = when (definition.getString("type")) {
                "string" -> value is String
                "boolean" -> value is Boolean
                "object" -> value is JSONObject
                "integer" -> value is Number && value.toDouble().isFinite() && value.toDouble() == value.toLong().toDouble()
                "number" -> value is Number && value.toDouble().isFinite()
                else -> false
            }
            require(valid) { "参数 $key 类型错误" }
            if (value is Number) {
                require(!definition.has("minimum") || value.toDouble() >= definition.getDouble("minimum")) { "参数 $key 太小" }
                require(!definition.has("maximum") || value.toDouble() <= definition.getDouble("maximum")) { "参数 $key 太大" }
            }
            val choices = definition.optJSONArray("enum")
            require(choices == null || (0 until choices.length()).any { choices.get(it) == value }) { "参数 $key 不在允许范围" }
        }
    }
}
