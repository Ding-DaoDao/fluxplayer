# 123 云盘播放问题排查指南

> 2026-10-31 更新：`getVideoPlayInfo` 与 Android 配置通道已删除，播放只剩「下载信息 → 直链」一条路。
> 旧的按 `getVideoPlayInfo` 日志排查的做法已经失效。

## 1. 日志 tag 与关键行

| tag | 关键日志 | 含义 |
|---|---|---|
| `CloudUriResolver` | `resolvePan123 START/FAILED` | 进入/退出 123 解析（失败多为元数据缺失） |
| `Pan123Api` | 无逐行日志，异常文案带 HTTP 码 | 网络层失败看异常消息 |
| `Pan123BrowserVM` | 目录加载/下载失败提示 | 浏览页操作 |
| `AuthAwareDataSourceFactory` | 注入的 header 列表 | 播放器实际请求头 |

过滤命令：

```bash
adb logcat -s CloudUriResolver Pan123Api Pan123BrowserVM AuthAwareDataSourceFactory
```

## 2. 排查顺序（播放失败）

1. **元数据是否存在**：`resolvePan123` 需要 `CloudPlaylistCache` 里有该 `fileId` 的 `etag` + `size`，
   这两个值在 `loadDirectory`/`loadMore` 遍历视频文件时写入。缺失时直接返回 `null`，
   日志表现为 `fileMetadata is NULL` —— **先刷新目录再播**。
2. **取链是否成功**：`POST /api/file/download_info` 失败会抛「123 未返回下载地址」或业务 message。
   常见原因是 token 过期（会自动续登一次，失败提示「123 自动登录失败，请重新登录」）。
3. **直链是否可读**：`Pan123DownloadResolver` 会解 `params`（base64）并跟随重定向，最多 5 跳。
   探测失败不会中断（播放器自己会再试），但「下载包装地址无法解码」说明链接形态变了。
4. **请求头是否注入**：直链必须是 `Referer: https://yun.123pan.cn/` + Chrome UA。
   播放前 `CloudPlayHeaders.registerFor("pan123", host, headers)` 注册，
   `AuthAwareDataSourceFactory` 日志里应能看到这两项。

## 3. 常见现象 → 原因

| 现象 | 可能原因 |
|---|---|
| 一进目录就「加载失败: 网盘请求过于频繁」 | 触发 429；已自动退避重放 2 次，仍失败说明冷却更长，等 10s 再刷新 |
| 播放立刻 source error | 直链过期（`CloudPlaylistCache` 15 分钟）或请求头缺失，重开视频重新取链 |
| 同一目录有的能播有的不能 | 该条目的 `etag`/`size` 未进缓存（目录没加载完就点了播放） |
| 分享里点播放没反应 | 分享文件要先转存；用通用「打开分享链接」里的「转存并播放」 |
| 上传到一半失败 | `upload_complete` 未确认或分片签名过期，重试即可（无断点续传） |

## 4. 自测与回归

```bash
# 协议层（MockWebServer，无需真机）
./gradlew :core:data:testDebugUnitTest --tests "*Pan123*"

# 分页/播放的真机链路
./gradlew :core:data:connectedDebugAndroidTest
```

- `Pan123LoginTest`：登录、token 导入，并确认**不再请求旧配置服务**
- `Pan123WebSignatureTest`：签名固定值
- `Pan123PaginationTest`：分开验证 page 模式与 next 游标模式
