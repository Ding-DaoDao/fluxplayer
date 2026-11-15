package com.fluxplayer.app.feature.tingshu

/** JAR 每次联网都重新获取鉴权头；JDR 已随资源返回请求头，无需再次调用书源。 */
internal fun listeningRequestHeaders(
    sourceId: String,
    networkRequest: Boolean,
    resourceHeaders: Map<String, String>,
    requestHeaders: Map<String, String>,
    dynamicHeaders: () -> Map<String, String>,
): Map<String, String> {
    val latest = if (networkRequest && !sourceId.startsWith("jdr:")) dynamicHeaders() else emptyMap()
    return resourceHeaders + requestHeaders + latest
}
