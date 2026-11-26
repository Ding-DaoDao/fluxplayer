package com.fluxplayer.app.core.common

import java.util.concurrent.TimeUnit
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient

/**
 * 全应用共享的底层 OkHttpClient。
 * 各模块通过 [newBuilder] 派生定制超时/拦截器/CookieJar 的客户端，
 * 从而共享同一套 ConnectionPool 与 Dispatcher 线程池，减少重复建池与空闲线程开销。
 */
object SharedHttpClient {
    val base: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(12, 10, TimeUnit.MINUTES))
            .build()
    }

    fun newBuilder(): OkHttpClient.Builder = base.newBuilder()
}
