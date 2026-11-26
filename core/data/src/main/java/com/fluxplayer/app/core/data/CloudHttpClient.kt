package com.fluxplayer.app.core.data

import com.fluxplayer.app.core.common.SharedHttpClient
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

object CloudHttpClient {
    val DEFAULT: OkHttpClient = SharedHttpClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .cookieJar(GlobalCookieJar)
        .build()

    val NO_REDIRECT: OkHttpClient = DEFAULT.newBuilder()
        .followRedirects(false)
        .build()
}
