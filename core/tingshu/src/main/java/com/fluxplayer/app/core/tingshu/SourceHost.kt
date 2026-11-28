package com.fluxplayer.app.core.tingshu

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.widget.Toast
import com.github.eprendre.tingshu.sources.ILogin
import com.github.eprendre.tingshu.sources.OAuthLoginSource
import com.github.eprendre.tingshu.sources.TingShu
import com.github.eprendre.tingshu.sources.WebLoginTokenSource
import com.github.eprendre.tingshu.utils.Book
import java.io.File
import org.json.JSONObject

/** 听书兼容接口的宿主，配置与原有网盘账号分别存储。 */
object SourceHost {
    lateinit var context: Context
        private set

    val currentBook = ThreadLocal<Book?>()
    val extractedUrl = ThreadLocal<String?>()
    private val capturedMessages = ThreadLocal<MutableList<String>?>()
    private val preferenceOverrides = ThreadLocal<Map<String, String>?>()

    /** JAR 书源配置：值以 [SourcePrefsCipher] 加密落盘，明文只在本进程缓存里出现。 */
    private val sourceConfig by lazy {
        context.getSharedPreferences("tingshu_source_config", Context.MODE_PRIVATE)
    }
    private val plainCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val writeLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var migrationStarted = false

    /** 仅在本次书源调用内覆盖排序配置，不改写用户保存的配置。 */
    internal fun <T> withPreferences(values: Map<String, String>, block: () -> T): T {
        val previous = preferenceOverrides.get()
        preferenceOverrides.set(values)
        try {
            return block()
        } finally {
            if (previous == null) preferenceOverrides.remove() else preferenceOverrides.set(previous)
        }
    }

    internal fun <T> captureMessages(block: (MutableList<String>) -> T): T {
        val previous = capturedMessages.get()
        val messages = mutableListOf<String>()
        capturedMessages.set(messages)
        try {
            return block(messages)
        } finally {
            if (previous == null) capturedMessages.remove() else capturedMessages.set(previous)
        }
    }

    /**
     * 手机版 UA。用设备真实型号而非固定值——网盘 H5 登录页（尤其移动云盘的
     * cmpassport 认证 SDK）会按 UA 走不同分支，写死 Android 13/Chrome 120
     * 会让页面脚本找不到预期 DOM 而崩溃。取值与原生网盘浏览器 Yun139BrowserTabContent 保持一致。
     */
    val MOBILE_UA: String by lazy {
        val release = android.os.Build.VERSION.RELEASE?.takeIf { it.isNotBlank() } ?: "14"
        val model = android.os.Build.MODEL?.takeIf { it.isNotBlank() } ?: "Pixel 8"
        "Mozilla/5.0 (Linux; Android $release; $model) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.6649.40 Mobile Safari/537.36"
    }

    const val DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36"

    fun initialize(context: Context) {
        this.context = context.applicationContext
        migratePlaintext()
    }

    fun getString(key: String, default: String?): String? {
        preferenceOverrides.get()?.get(key)?.let { return it }
        val stored = sourceConfig.getString(key, null) ?: return default
        if (!SourcePrefsCipher.isEncrypted(stored)) return stored // 旧版明文，迁移完成前照常可读
        plainCache[key]?.let { return it }
        return SourcePrefsCipher.decrypt(key, stored)?.also { plainCache[key] = it } ?: default
    }

    fun putString(key: String, value: String?) {
        if (value == null) {
            synchronized(writeLock) { sourceConfig.edit().remove(key).commit() }
            plainCache.remove(key)
            return
        }
        val stored = encryptOrPlain(key, value)
        synchronized(writeLock) { sourceConfig.edit().putString(key, stored).commit() }
        plainCache[key] = value
    }

    /**
     * 配置面板整份保存：与 [putString] 走同一条加密路径，避免绕过加密写回明文。
     * 返回是否提交成功（调用方用于提示保存失败）。
     */
    internal fun saveAll(values: Map<String, String>): Boolean {
        val editor = sourceConfig.edit()
        values.forEach { (key, value) -> editor.putString(key, encryptOrPlain(key, value)) }
        val saved = synchronized(writeLock) { editor.commit() }
        if (saved) plainCache.putAll(values)
        return saved
    }

    /**
     * 导出全部书源配置的明文，供备份使用。
     * 落盘值是本机 Keystore 加密的，其他设备解不开，因此必须先解密再写入备份。
     */
    fun exportConfig(): Map<String, String> = sourceConfig.all.entries.mapNotNull { (key, value) ->
        if (value !is String) return@mapNotNull null
        getString(key, null)?.let { key to it }
    }.toMap()

    /** 恢复书源配置，由 [saveAll] 按本机加密方式重新落盘；只覆盖备份里存在的键。 */
    fun importConfig(values: Map<String, String>): Boolean = saveAll(values)

    /** 加密失败（Keystore 异常）时暂以明文保存：宁可少一层保护，也不能让保存/登录直接失败。 */
    private fun encryptOrPlain(key: String, value: String): String = runCatching {
        SourcePrefsCipher.encrypt(key, value)
    }.getOrElse {
        Log.w(LOG_TAG, "书源配置加密失败，暂以明文保存: ${it.javaClass.simpleName}")
        value
    }

    /**
     * 旧版明文配置迁移：后台线程逐项加密回写，避免拖慢冷启动。
     * 回写前重新比对当前值，防止覆盖迁移期间书源刚写入的新配置。
     */
    private fun migratePlaintext() {
        if (migrationStarted) return
        migrationStarted = true
        Thread({
            val prefs = sourceConfig
            prefs.all.forEach { (key, value) ->
                val plain = value as? String ?: return@forEach
                if (plain.isEmpty() || SourcePrefsCipher.isEncrypted(plain)) return@forEach
                val encrypted = runCatching { SourcePrefsCipher.encrypt(key, plain) }.getOrNull() ?: return@forEach
                synchronized(writeLock) {
                    if (prefs.getString(key, null) == plain) {
                        prefs.edit().putString(key, encrypted).apply()
                    }
                }
            }
            plainCache.clear()
        }, "tingshu-prefs-migrate").start()
    }

    fun cookie(url: String): String? = CookieManager.getInstance().getCookie(url).also { value ->
        // 书源常把失败静默吞掉（如根目录未命中时直接返回空列表），登录态排查只能靠这里。
        // 只打印域名、长度与键名，绝不打印凭证值。
        if (value == null) {
            Log.d(LOG_TAG, "cookie($url) -> null")
        } else {
            val keys = value.split(';')
                .mapNotNull { part -> part.substringBefore('=').trim().takeIf { it.isNotEmpty() } }
            Log.d(LOG_TAG, "cookie($url) -> len=${value.length} keys=${keys.joinToString(",")}")
        }
    }

    private const val LOG_TAG = "SourceHost"

    /**
     * 写回 Cookie。部分源（如 Quark）会在解析过程中主动把新拿到的 Cookie 写回系统，
     * 让后续 WebView 请求与 API 请求共享同一份登录态。
     */
    fun setCookie(url: String, cookieValue: String) {
        CookieManager.getInstance().setCookie(url, cookieValue)
    }

    /**
     * WebView 登录入口信息。仅当书源实现了 [ILogin] 且给出可用地址时返回 null 表示不支持。
     *
     * 书源侧（天翼/夸克/移动）都已实现该接口并给出登录页地址，缺的只是 app 侧的
     * WebView 承载，因此这里只做类型判定与参数提取。
     */
    fun loginInfo(source: TingShu): LoginInfo? {
        val login = source as? ILogin ?: return null
        val url = runCatching { login.getLoginUrl() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val desktop = runCatching { login.isLoginDesktop() }.getOrDefault(false)
        // 只看能不能打开登录页；是否真的登录成功交给书源自己判断，
        // 宿主不再用 cookie 名去猜（Cookie 存在 ≠ 凭证可用）。
        if (!supportsJarLogin(source is WebLoginTokenSource, source is OAuthLoginSource, url)) return null
        return LoginInfo(url, if (desktop) DESKTOP_UA else MOBILE_UA)
    }

    data class LoginInfo(
        val url: String,
        val userAgent: String,
    )

    fun toast(message: String) {
        capturedMessages.get()?.let {
            it.add(message)
            return
        }
        mainHandler.post {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    }

    fun cacheDir(sourceId: String, subDir: String): File {
        val parent = File(context.cacheDir, "tingshu/${digest(sourceId)}").apply { mkdirs() }
        val child = File(parent, subDir).canonicalFile
        require(child == parent.canonicalFile || child.path.startsWith(parent.canonicalPath + File.separator)) {
            "无效的书源缓存目录"
        }
        return child.apply { mkdirs() }
    }

    fun saveLyrics(lyrics: HashMap<String, String>, sourceId: String, bookUrl: String) {
        File(cacheDir(sourceId, "lyrics"), "${digest(bookUrl)}.json").writeText(JSONObject(lyrics as Map<*, *>).toString())
    }

    fun publish(url: String) {
        require(url.isNotBlank()) { "书源没有返回播放地址" }
        extractedUrl.set(url)
    }
}

internal fun digest(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
