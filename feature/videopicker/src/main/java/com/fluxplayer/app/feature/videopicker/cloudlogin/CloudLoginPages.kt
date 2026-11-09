package com.fluxplayer.app.feature.videopicker.cloudlogin

import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.persondrive.DriveLoginPolicy
import com.fluxplayer.app.core.data.persondrive.Pan115Protocol
import com.fluxplayer.app.core.data.persondrive.XunleiDriveProtocol
import java.net.URI

internal object CloudLoginPages {
    val providers = setOf("alipan", "guangya", "pan115", "xunlei", "quark", "uc", "yun139")
    const val PREPARE = "https://pan.xunlei.com/fluxplayer-login-prepare"
    fun name(provider: String) = when (provider) {
        "alipan" -> "阿里云盘"
        "guangya" -> "光鸭云盘"
        "pan115" -> "115 网盘"
        "xunlei" -> "迅雷网盘"
        "quark" -> "夸克网盘"
        "uc" -> "UC网盘"
        "yun139" -> "移动云盘"
        else -> error("不支持的网盘")
    }
    fun login(provider: String, restore: Boolean): String = when (provider) {
        "alipan" -> if (restore) "https://www.alipan.com/drive" else "https://www.alipan.com/sign/in"
        "guangya" -> "https://www.guangyapan.com/#/oauth/login"
        "pan115" -> Pan115Protocol.LOGIN
        "xunlei" -> XunleiDriveProtocol.LOGIN
        "quark" -> "https://pan.quark.cn/"
        "uc" -> "https://drive.uc.cn/"
        "yun139" -> "https://yun.139.com/m/#/login"
        else -> error("不支持的网盘")
    }
    fun trusted(provider: String, url: String): Boolean = when (provider) {
        "alipan" -> runCatching {
            val uri = URI(url)
            uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
                listOf("alipan.com", "aliyundrive.com", "aliyun.com").any { uri.host == it || uri.host?.endsWith(".$it") == true }
        }.getOrDefault(false)
        "guangya" -> GuangyaProtocol.trustedLoginUrl(url)
        "quark", "uc", "yun139" -> runCatching {
            val uri = URI(url)
            uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
                uri.host in CloudLoginCookies.domains(provider)
        }.getOrDefault(false)
        else -> DriveLoginPolicy.trusted(provider, url)
    }
    fun allowsNavigation(provider: String, url: String): Boolean = when (provider) {
        "alipan", "quark", "uc" -> runCatching { URI(url).scheme == "https" }.getOrDefault(false)
        "yun139" -> runCatching { URI(url).scheme in setOf("http", "https") }.getOrDefault(false)
        else -> trusted(provider, url)
    }
    fun isBootstrap(url: String): Boolean = runCatching { URI(url).path.orEmpty().startsWith("/fluxplayer-login-") }.getOrDefault(false)
    fun capture(provider: String): String = when (provider) {
        "alipan" -> "(() => { if (location.hostname !== 'www.alipan.com' && location.hostname !== 'www.aliyundrive.com') return ''; try { return localStorage.getItem('token') || ''; } catch (_) { return ''; } })()"
        "guangya" -> GUANGYA_READ
        else -> XUNLEI_READ
    }
    fun bootstrap(client: String, next: String): String = """
        <html><head><meta charset="utf-8"></head><body><script>
        (() => {
          const prefix = 'credentials_$client';
          for (const storage of [localStorage, sessionStorage]) {
            for (const key of Object.keys(storage)) {
              if (key === prefix || key.startsWith(prefix + '@') || key === 'current_sub' || key === 'captcha_$client' || key === 'oauth_sign_in_$client') storage.removeItem(key);
            }
          }
          location.replace('$next');
        })();
        </script></body></html>
    """.trimIndent()
    private val XUNLEI_READ = """

(() => {
    try {
      const prefix = 'credentials_Xqp0kJBXWhwaTpB6';
      const sub = localStorage.getItem('current_sub');
      const raw = sub ? localStorage.getItem(prefix + '@' + sub) : localStorage.getItem(prefix);
      if (!raw) return '';
      const data = JSON.parse(raw);
      if (!data || typeof data !== 'object' || Array.isArray(data)) return '';
      if (sub && data.sub && String(data.sub) !== sub) return '';
      try {
        const captcha = JSON.parse(localStorage.getItem('captcha_Xqp0kJBXWhwaTpB6') || '{}');
        if (captcha && captcha.token && Date.parse(captcha.expires_at) > Date.now()) data.captcha_token = captcha.token;
      } catch (_) {}
      try {
        const cookie = document.cookie.split(';').map(s => s.trim()).find(s => s.startsWith('deviceid='));
        if (cookie) {
          const device = decodeURIComponent(cookie.slice(9));
          data.device_id = device.includes('.') && device.length > 32 ? device.split('.')[1].slice(0, 32) : device;
        }
      } catch (_) {}
      return JSON.stringify(data);
    } catch (_) { return ''; }
  })()

    """.trimIndent()
    private val GUANGYA_READ = """

    (() => {
      if (location.origin !== 'https://www.guangyapan.com') return '';
      const prefix = 'credentials_aMe-8VSlkrbQXpUR';
      const sub = localStorage.getItem('current_sub');
      const raw = (sub && localStorage.getItem(prefix + '@' + sub)) || localStorage.getItem(prefix);
      if (!raw) return '';
      try {
        let data = JSON.parse(raw);
        if (typeof data === 'string') data = JSON.parse(data);
        if (!data || typeof data !== 'object') return '';
        data.device_id = localStorage.getItem('swangpan_web_device_id') || data.device_id;
        const sign = localStorage.getItem('deviceid');
        if (sign) data.device_sign = sign.replace(/['"]/g, '');
        return JSON.stringify({origin: location.origin, credentials: JSON.stringify(data)});
      } catch (_) { return ''; }
    })()

    """.trimIndent()
}
