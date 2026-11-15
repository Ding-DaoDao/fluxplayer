package com.github.eprendre.tingshu.sources

/** 指定哪些设置改变后需要重读配置表单，同时提供当前登录按钮文字。 */
interface DynamicConfigSource {
    fun getConfigReloadKeys(): List<String>
    fun getLoginButtonLabel(): String
}
