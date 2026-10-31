# 123 云盘（pan123）接口文档

> 对齐 wenxi `lib/data/providers/pan123.dart` 后的现状（2026-10-31）：只剩一条 Web 通道。
> 代码基线：`core/data/.../pan123/`、`core/data/.../cloud/`、`feature/videopicker/.../pan123/`

## 0. 一句话概览

全部业务接口都打 `https://yun.123pan.cn/b/api`，带 `auth-key`/`auth-value` 签名与 `loginuuid`；
登录走 `user.123pan.cn`，下载信息走同域 `/api/file/download_info`，转存走分享节点上的
`mshare.123pan.cn` 任务接口。**不再有 `apigate.123795.com` 的 Android 配置通道**，也没有第二套设备头。

## 1. 模块地图

| 文件 | 职责 |
|---|---|
| `core/data/.../pan123/Pan123ApiClient.kt` | 全部 HTTP 接口、签名、会话续期、限流 |
| `core/data/.../pan123/Pan123WebSignature.kt` | `auth-key`/`auth-value` 生成（CRC32 + 分钟表） |
| `core/data/.../pan123/Pan123DownloadResolver.kt` | 下载包装地址解包 + 重定向跟随 |
| `core/data/.../pan123/Pan123AuthProvider.kt` | 播放时的 Referer/UA 注入（按账号隔离） |
| `core/data/.../pan123/Pan123ListResult.kt` | 分页结果与 `PAGE_SIZE(100)`、游标可用性判定 |
| `core/data/.../cloud/CloudShareGateway.kt` | 分享会话（打开/列目录/转存），123 走 `Pan123ShareGateway` |
| `core/data/.../cloud/CloudProviderFeatures.kt` | 上传、创建分享、搜索、批量管理、账号容量 |
| `core/data/.../cloud/CloudListGate.kt` | 列表读的统一限流队列（429 退避重放） |
| `feature/videopicker/.../pan123/Pan123BrowserViewModel.kt` | 浏览页状态：目录、排序、下载、账号 |
| `feature/videopicker/.../pan123/Pan123BrowserTabContent.kt` | Compose UI + 通用面板接线 |

## 2. 基础设施

### 2.1 Base URL 一览

| 用途 | URL |
|---|---|
| 业务（列表/分享/用户/文件操作） | `https://yun.123pan.cn/b/api` |
| 下载信息 | `https://yun.123pan.cn/api/file/download_info` |
| 登录 | `https://user.123pan.cn/api/user/sign_in` |
| 转存任务 | `https://{node}.mshare.123pan.cn/b/api/restful/goapi/v1/file/copy/save` |

### 2.2 请求头（唯一一套）

```
authorization: Bearer <token>
content-type: application/json; charset=UTF-8
User-Agent: Mozilla/5.0 (Windows NT 10.0; Win64; x64) ... Chrome/127.0.0.0 Safari/537.36
Accept: application/json, text/plain, */*
platform: web
app-version: 3
Referer: https://yun.123pan.cn/
auth-key / auth-value / loginuuid
```

`loginuuid` 首次启动写入 `pan123` 偏好（`login_uuid`），后续固定复用。

### 2.3 签名（`Pan123WebSignature`）

- 分钟串 = UTC 时间 + 57600 秒（+16h），格式 `yyyyMMddHHmm`；
- 逐位映射表 `adefghlmyijnopkqrstubcvwsz` 后取 CRC32（十六进制小写）作为 `auth-key`；
- `auth-value = "{epochSeconds}-{nonce}-{crc32(ts|nonce|path|web|3|key)}"`，`path` 是接口路径不含域名。

### 2.4 限流

- 列表读（目录 + 分享）共用 `CloudListGate(600ms)`；
- 429 或业务码 `100011` → `CloudRateLimitException`，gate 按 2s / 5s 退避**重放同一页，最多两次**；
  服务端 `Retry-After`（秒数或 HTTP 日期）更长时以它为准，同时把基础间隔抬到 ≥1s；
- 写操作（删除/移动/转存/创建分享）**不重放**，直接报错给 UI。

## 3. 认证

### 3.1 凭据存储

`SharedPreferences("pan123")`，敏感字段经 `getSecret`/`putSecret` 加密：`passport`、`password`、
`token`、`previous_token`、`user_id`、`login_uuid`、`refresh_token_expire_time`、`auto_login_blocked`。

### 3.2 登录入口

| 方式 | 说明 |
|---|---|
| 账号密码 | `POST /api/user/sign_in`，body `{passport, password, remember:false}`，**不跟随重定向** |
| 导入 Token | UI 要求 `Bearer ` 前缀，导入后用 `getUserInfo` 独立校验，不借用旧密码 |
| 自动续登 | JWT `exp` 剩余 60s 内触发，用已存账号密码重新登录；失败置 `auto_login_blocked` |

会话安全：`CloudSessionFence` 版本号防止「登出后迟到的 token 写回」；`loginVerified` 会核对返回
`uid` 与本地 `user_id` 是否一致。

## 4. 接口清单

| 接口 | 方法 | 路径 | 备注 |
|---|---|---|---|
| `listFiles` | GET | `/b/api/file/list/new` | 目录分页，见 §4.1 |
| `getFileDownloadInfo` | POST | `/api/file/download_info` | 播放/下载唯一取链入口 |
| `getUserInfo` | GET | `/b/api/user/info` | 含配额与 VIP |
| `createFolder` | POST | `/b/api/file/upload_request` | `type=1, size=0` |
| `renameFile` | POST | `/b/api/file/rename` | |
| `moveFile(s)` | POST | `/b/api/file/mod_pid` | 批量用 `fileIdList` |
| `trashFile` | POST | `/b/api/file/trash` | 提交列表**原始完整对象** |
| `listShareFiles` | GET | `/b/api/share/get` | `Page` 分页，见 §5 |
| `copySaveFiles` | POST | `{node}.mshare.../copy/save` | 任务轮询，见 §5 |

`featureRequest(path, body)` 是所有写操作的统一入口（自动拼 `WEB_API_BASE` 并校验 `code ∈ {0,200}`）。

### 4.1 `listFiles`

```
GET /b/api/file/list/new?driveId=0&limit=100&page={page}&orderBy=&orderDirection=
    &parentFileId=&trashed=false&SearchData=&OnlyLookAbnormalFile=0&event=homeListFile
    &operateType=1&inDirectSpace=false&fileCategory=0&isSearchOrder=false[&next={cursor}]
```

- **`page` 必须小写**，大写 `Page` 属于分享接口，会被静默忽略（`bd5b07a` 真机踩坑：
  page=2 仍返回第 1 页，表现为「加载更多」反复插同样内容）。
- **不要在没有游标时发 `next=0`**：服务端会按游标从头开始，`page` 被架空。
- 有真实游标时固定 `page=1` 只推进 `next`；没有游标时按 `page` 递增，靠 `items.size >= 100` 判断是否还有。
- 页面大小 100（`Pan123ListResult.PAGE_SIZE`）。

### 4.2 `trashFile`

`fileTrashInfoList` 必须是列表接口返回的**完整原始对象**（`Pan123FileItem.raw`），只拼部分字段会
「返回成功但实际没删」。`FileId`/`Size` 保持数值类型。

### 4.3 缩略图

`DownloadUrl` 的 `_24_24` 变体升级为 `_70_70` 并补 `trade_key=123pan-thumbnail&w=70&h=70`；
已是 `trade_key=123pan-thumbnail` 的直接用；都没有时退回列表的 `Thumbnail` 字段。

## 5. 分享链路

### 5.1 链接解析（`parseShareUrl`）

- 主机：`123pan.com|cn`、`123xxx.com|cn`（允许子域），路径 `/s/<key>`、`/123pan/<key>` 或 `sk=<key>`；
- `*.mshare.123pan.cn/123pan/<key>`；
- 提取码支持 `pwd=`/`password=`/`提取码：`/`访问码：`。

### 5.2 列目录

```
GET /b/api/share/get?limit=100&next=0&orderBy=file_name&orderDirection=asc
    &shareKey=&ParentFileId=&Page={page}[&SharePwd=]
```

`Page` 从 1 递增；响应 `data.Expired=true` 表示分享失效；`total` 缺失时按「本页未满 100」判定结束。

### 5.3 转存

节点来自 `S3KeyFlag` 前缀（`{node}-xxxx`），走：

```
POST https://{node}.mshare.123pan.cn/b/api/restful/goapi/v1/file/copy/save
GET  https://{node}.mshare.123pan.cn/b/api/restful/goapi/v1/file/copy/save/get?taskID=
```

创建返回 `taskID` 后轮询（30 次 × 1s），`finished` / `status ∈ {2,3}` / `state=success` / 出现
`newFileId` 视为完成。缺少 `S3KeyFlag` 直接报错；旧的 `/b/api/copySaveFiles` 兜底通道已删除。

### 5.4 UI 入口

分享浏览、转存、转存后播放/下载统一走通用 `CloudFeaturesDialog` 的 Import 模式
（`CloudProviderFeatures.openShare → Pan123ShareGateway`）。123 Tab 只负责把剪贴板里的分享链接
交给面板（`importRequest`），不再维护第二套分享弹窗。

## 6. 播放链路

```
CloudUriResolver.resolvePan123(fileId)
  → 取 CloudPlaylistCache 元数据（etag + size，缺一即失败）
  → Pan123ApiClient.getResolvedDownloadInfo(item)
      → POST /api/file/download_info  (driveId/etag/fileId/s3keyFlag/fileName/size/type)
      → Pan123DownloadResolver.resolve(url)
           · 解 base64 `params` 得到真实地址
           · 跟随 301/302/303/307/308 与 JSON `data.redirect_url`，最多 5 跳
           · 探测失败不否决播放，最终可读性交给播放器
  → 注册 Referer / UA 到 CloudPlayHeaders
  → 返回 `<url>#pan123Play=true#`
```

- **只有「原画」一路直链**：`getVideoPlayInfo`（转码清晰度）已随配置通道一起删除，
  `VideoQualityCache` 里 123 永远只有一条 `原画` 选项。
- 播放请求头：`Referer: https://yun.123pan.cn/` + Chrome UA（`Pan123AuthProvider`）。

## 7. 数据模型

| 模型 | 关键字段 |
|---|---|
| `Pan123FileItem` | `fileId`、`fileName`、`type`(1=目录)、`size`、`category`、`etag`、`s3keyFlag`、`downloadUrl`、`createAt`、`thumbnailUrl`、`raw`(原始 JSON) |
| `Pan123ListResult` | `items`、`nextCursor`（无可信游标时为 `null`）、`hasMore` |
| `Pan123ShareFileItem` | `fileId`、`fileName`、`type`、`size`、`etag`、`s3keyFlag`、`storageNode` |
| `Pan123ShareListing` | `files`、`total` |
| `DownloadInfo` | `url`、`fileName`、`size`、`headers` |
| `Pan123UserInfo` | `nickname`、`uid`、`spaceUsed`、`spacePermanent`、`isVip`、`vipDesc`、`vipTimeDesc` |

## 8. 浏览页行为

- **分页**：增量加载（滚到底触发 `loadMore`），每页 100；`hasMore` 由游标或「本页是否满 100」双判定。
- **排序**：交给服务端（`orderBy` + `orderDirection` 随列表请求下发），切换排序**重新拉第 1 页**，
  与夸克一致；增量分页下只有服务端排序能保证跨页顺序，切排序后列表回到顶部（`scrollToTopSignal`）。
- **缓存**：目录落 `CloudDirectoryCache`（磁盘，带 version 信封），封面走 Coil 磁盘缓存，
  播放地址与元数据走 `CloudPlaylistCache`。
- **批量管理**：`CloudBatchSelection`（全选需目录已读完）+ 移动/删除；写操作经 `CloudProviderFeatures`。
- **上传**：`CloudProviderUpload.pan123`（`upload_request` → S3 直传或 16MB 分片 → `upload_complete`）。

## 9. 已知问题 / 后续可做

| 项 | 说明 |
|---|---|
| 上传/下载队列 | 上传是前台弹窗、下载是单任务进度条；wenxi 有可离开页面的任务队列 |
| 网格视图 | 123 Tab 只有列表视图，图片/视频封面浏览体验弱于 wenxi |
| 排序与分页 | 服务端排序依赖 123 真的认 `orderBy=size/update_time`（未逐一实测）；若被忽略，排序菜单会静默无效 |
| 分享下载 | 通用 Import 会把文件转存到用户选定目录，没有 wenxi 的「临时转存目录 + 下完清理」流程 |
| 429 覆盖范围 | 只有列表读会退避重放，上传/转存遇限流仍需手动重试 |

## 10. 调试

- 日志 tag：`Pan123Api`（协议）、`Pan123BrowserVM`（浏览页）。
- 抓日志：`adb logcat -s Pan123Api Pan123BrowserVM`。
- 签名自测：`Pan123WebSignatureTest`（已知时间点的 `auth-key`/`auth-value` 固定值）。
- 回归：`Pan123LoginTest`、`Pan123PaginationTest`（androidTest）、`ProviderParityRegressionTest.pan123*`。
