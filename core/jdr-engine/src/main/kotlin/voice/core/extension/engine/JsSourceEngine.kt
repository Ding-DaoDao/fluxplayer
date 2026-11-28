package voice.core.extension.engine

import com.dokar.quickjs.ExperimentalQuickJsApi
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import java.io.Closeable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.serializer
import voice.core.extension.engine.crypto.CryptoOps

/**
 * One QuickJS sandbox running one source script. All cross-boundary values
 * are strings (JSON/base64/hex) so nothing depends on QuickJS type mapping.
 *
 * The instance is confined to a single dedicated thread; stage calls are
 * serialized and bounded by [invoke]'s timeout.
 */
@OptIn(ExperimentalQuickJsApi::class)
public class JsSourceEngine private constructor(
    public val sourceId: String,
    private val quickJs: QuickJs,
    private val executor: ExecutorService,
    private val workerThread: AtomicReference<Thread>,
    private val dispatcher: ExecutorCoroutineDispatcher,
) : Closeable {

    /**
     * Calls one stage (`search` / `chapters` / `audio`) of the registered
     * source with [paramsJson] and returns the JSON-stringified result.
     */
    public suspend fun invoke(
        stage: String,
        paramsJson: String,
        timeoutMillis: Long,
    ): String = withContext(dispatcher) {
        withTimeout(timeoutMillis) {
            quickJs.evaluate<String>("await __invoke(${jsString(stage)}, ${jsString(paramsJson)})")
        }
    }

    public suspend fun features(): Set<String> = withContext(dispatcher) {
        Json.parseToJsonElement(quickJs.evaluate<String>("__sourceInfo()")).jsonObject
            .filter { (key, value) -> key != "id" && value.toString() == "true" }.keys
    }

    override fun close() {
        closeResources(quickJs, executor, workerThread, dispatcher)
    }

    public companion object {

        public const val DEFAULT_MEMORY_LIMIT_BYTES: Long = 64L * 1024 * 1024

        private val json = Json
        private const val PRELUDE_RESOURCE = "/voice/core/extension/engine/prelude.js"
        private val SETTING_KEY_REGEX = Regex("[a-zA-Z][a-zA-Z0-9_.-]{0,63}")
        private val prelude: String by lazy {
            val stream = JsSourceEngine::class.java.getResourceAsStream(PRELUDE_RESOURCE)
                ?: throw IllegalStateException("缺少内嵌 prelude 资源 $PRELUDE_RESOURCE")
            stream.use { it.readBytes().toString(Charsets.UTF_8) }
        }

        /**
         * Loads [script] into a fresh sandbox, verifying it registered a source
         * with the expected [sourceId]. Throws [SourceContractException] when the
         * script never registers or registers a different id.
         */
        public suspend fun create(
            sourceId: String,
            script: String,
            scriptName: String,
            http: SandboxHttp,
            log: (String) -> Unit = {},
            memoryLimitBytes: Long = DEFAULT_MEMORY_LIMIT_BYTES,
            host: SourceHostBridge = MemorySourceHost(),
        ): JsSourceEngine {
            val workerThread = AtomicReference<Thread>()
            val executor = Executors.newSingleThreadExecutor { r ->
                Thread(r, "js-source-$sourceId").also { workerThread.set(it) }
            }
            val dispatcher = executor.asCoroutineDispatcher()
            val quickJs = QuickJs.create(jobDispatcher = dispatcher)
            try {
                withContext(dispatcher) {
                    quickJs.memoryLimit = memoryLimitBytes
                    defineBindings(quickJs, http, log, host)
                    quickJs.evaluate<Unit>(prelude, "prelude.js")
                    quickJs.evaluate<Unit>(script, scriptName)
                    val info = quickJs.evaluate<String?>("__sourceInfo()")
                        ?: throw SourceContractException("源脚本未调用 registerSource")
                    val obj: JsonObject = json.parseToJsonElement(info).jsonObject
                    val registeredId = obj["id"]?.jsonPrimitive?.contentOrNull ?: ""
                    if (registeredId != sourceId) {
                        throw SourceContractException("脚本注册的 id($registeredId) 与配置的($sourceId) 不一致")
                    }
                }
            } catch (e: CancellationException) {
                closeResources(quickJs, executor, workerThread, dispatcher)
                throw e
            } catch (e: SourceContractException) {
                closeResources(quickJs, executor, workerThread, dispatcher)
                throw e
            } catch (e: Exception) {
                closeResources(quickJs, executor, workerThread, dispatcher)
                throw SourceContractException("加载源脚本失败: ${rootMessage(e)}", e)
            }
            return JsSourceEngine(sourceId, quickJs, executor, workerThread, dispatcher)
        }

        private fun closeResources(
            quickJs: QuickJs,
            executor: ExecutorService,
            workerThread: AtomicReference<Thread>,
            dispatcher: ExecutorCoroutineDispatcher,
        ) {
            runQuietly {
                if (Thread.currentThread() === workerThread.get()) {
                    quickJs.close()
                } else if (!executor.isShutdown) {
                    executor.submit { runQuietly { quickJs.close() } }.get(5, TimeUnit.SECONDS)
                }
            }
            runQuietly { executor.shutdown() }
            runQuietly { dispatcher.close() }
        }

        private inline fun runQuietly(block: () -> Unit) {
            try {
                block()
            } catch (_: Exception) {
            }
        }

        private fun defineBindings(
            quickJs: QuickJs,
            http: SandboxHttp,
            log: (String) -> Unit,
            host: SourceHostBridge,
        ) {
            quickJs.function("__settingSet") { args ->
                val key = args[0] as String
                require(key.matches(SETTING_KEY_REGEX)) { "无效配置键" }
                val value = args.getOrNull(1) as? String
                require(value == null || value.length <= 16_384) { "配置内容过长" }
                host.putSetting(key, value)
                null
            }
            quickJs.function("__sourceSettings") { _ -> host.settings() }
            quickJs.function("__storageGet") { args -> host.get(storageKey(args.string(0))) }
            quickJs.function("__storageSet") { args ->
                val value = args.string(1)
                require(value.toByteArray().size <= 256 * 1024) { "书源存储单项不能超过 256 KB" }
                Json.parseToJsonElement(value)
                host.set(storageKey(args.string(0)), value)
                null
            }
            quickJs.function("__storageRemove") { args ->
                host.remove(storageKey(args.string(0)))
                null
            }
            quickJs.function("__storageClear") { _ ->
                host.clear()
                null
            }
            quickJs.function("__md5Hex") { args -> CryptoOps.md5Hex(args.string(0)) }
            quickJs.function("__sha256Hex") { args -> CryptoOps.sha256Hex(args.string(0)) }
            quickJs.function("__hmacSha256Hex") { args -> CryptoOps.hmacSha256Hex(args.string(0), args.string(1)) }
            quickJs.function("__aesEcbEncryptB64") { args ->
                b64(CryptoOps.aesEcbEncrypt(unb64(args.string(0)), unb64(args.string(1))))
            }
            quickJs.function("__aesEcbDecryptB64") { args ->
                b64(CryptoOps.aesEcbDecrypt(unb64(args.string(0)), unb64(args.string(1))))
            }
            quickJs.function("__aesGcmEncryptB64") { args ->
                b64(CryptoOps.aesGcmEncrypt(unb64(args.string(0)), unb64(args.string(1)), unb64(args.string(2)), null))
            }
            quickJs.function("__aesGcmDecryptB64") { args ->
                b64(CryptoOps.aesGcmDecrypt(unb64(args.string(0)), unb64(args.string(1)), unb64(args.string(2)), null))
            }
            quickJs.function("__chacha20Poly1305EncryptB64") { args ->
                b64(CryptoOps.chacha20Encrypt(unb64(args.string(0)), unb64(args.string(1)), unb64(args.string(2)), null))
            }
            quickJs.function("__chacha20Poly1305DecryptB64") { args ->
                b64(CryptoOps.chacha20Decrypt(unb64(args.string(0)), unb64(args.string(1)), unb64(args.string(2)), null))
            }
            quickJs.function("__sm4EcbEncryptB64") { args ->
                b64(CryptoOps.sm4EcbEncrypt(unb64(args.string(0)), unb64(args.string(1))))
            }
            quickJs.function("__sm4EcbDecryptB64") { args ->
                b64(CryptoOps.sm4EcbDecrypt(unb64(args.string(0)), unb64(args.string(1))))
            }
            quickJs.function("__randomBytesB64") { args -> b64(CryptoOps.randomBytes(args.int(0))) }
            quickJs.function("__timestamp") { _ -> System.currentTimeMillis() / 1000 }
            quickJs.function("__timestampMs") { _ -> System.currentTimeMillis() }
            quickJs.function("__urlEncode") { args -> CryptoOps.urlEncode(args.string(0)) }
            quickJs.function("__urlDecode") { args -> CryptoOps.urlDecode(args.string(0)) }
            quickJs.function("__log") { args -> log(args.string(0)) }
            quickJs.asyncFunction("__httpRequest") { args ->
                http.request(args.string(0), args.string(1), args.string(2))
            }
            quickJs.asyncFunction("__sleep") { args ->
                val milliseconds = args.int(0)
                require(milliseconds in 0..60_000) { "等待时长必须在 0 到 60000 毫秒之间" }
                delay(milliseconds.toLong())
                null
            }
        }

        private fun storageKey(key: String): String {
            require(key.isNotBlank() && key.length <= 128) { "无效的书源存储键" }
            return key
        }

        private fun jsString(value: String): String = json.encodeToString(serializer<String>(), value)

        private fun b64(bytes: ByteArray): String = Base64.Default.encode(bytes)

        private fun unb64(value: String): ByteArray = Base64.Default.decode(value)

        private fun rootMessage(e: Throwable): String = generateSequence(e as Throwable?) { it.cause }
            .filterNotNull()
            .lastOrNull { it.message.isNullOrBlank().not() }
            ?.message
            ?: e.toString()

        private fun Array<Any?>.string(index: Int): String = (getOrNull(index) as? String)
            ?: throw IllegalArgumentException("第${index + 1}个参数必须是字符串")

        private fun Array<Any?>.int(index: Int): Int = (getOrNull(index) as? Number)?.toInt()
            ?: throw IllegalArgumentException("第${index + 1}个参数必须是数字")
    }
}
