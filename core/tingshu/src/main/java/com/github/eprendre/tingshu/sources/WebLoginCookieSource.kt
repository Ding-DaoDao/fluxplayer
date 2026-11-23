package com.github.eprendre.tingshu.sources

/**
 * Cookie 类网页登录（天翼/夸克/移动等网盘源）的完成回调。
 *
 * 宿主登录窗口以 RESULT_OK 返回且不带令牌时，在后台线程调用 [onWebLoginFinished]，
 * 书源应立即从 CookieManager 读取 Cookie 并转成自己的凭证（写回配置 / 落快照 / 换 token），
 * 让用户点「完成登录」回来就能看到凭证，而不是等到「测试登录」或首次进源才抓取。
 *
 * 未实现本接口的旧版 JAR 由宿主按类型检查跳过，行为不变；
 * 实现了本接口的新版 JAR 需要配套包含本接口的宿主版本。
 */
interface WebLoginCookieSource : ILogin {
    fun onWebLoginFinished()
}
