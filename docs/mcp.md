# Flux Player MCP 使用说明

入口：**设置 → MCP 智能体连接**。当前版本无需访问密钥或 Authorization 请求头，连接默认关闭。

## 连接

1. 打开 MCP 设置页。电脑通过局域网连接时，先打开“允许局域网连接”，再开启连接。
2. 复制手机显示的局域网地址，例如 `http://192.168.1.20:17890/mcp`。
3. 在支持 Streamable HTTP 的智能体客户端中配置地址。可以直接复制页面中的配置示例。

```json
{
  "mcpServers": {
    "fluxplayer": {
      "type": "http",
      "url": "http://192.168.1.20:17890/mcp"
    }
  }
}
```

具体字段以客户端文档为准。仅支持 stdio 或旧版 HTTP+SSE 的客户端不能直接连接。云端智能体通常不能直接访问手机的局域网地址。

局域网模式为无认证 HTTP 接口：任何能访问此地址的客户端都能调用工具，包括修改设置、写入和删除文件。关闭连接可以停止接受请求。

“允许局域网连接”和 MCP 服务启停独立：可在运行时切换局域网权限，不重启服务，也不影响本机或 USB 连接；关闭服务后仍保留局域网选项，重启 App 也会记住该选项，但不会自动开启服务。

服务运行时监听网络接口，根据真实连接来源决定是否允许访问。局域网关闭时，外部来源收到 HTTP 403，本机 `127.0.0.1` 和 USB 转发仍可连接。电脑可通过已授权的 USB 调试连接转发：

```powershell
adb forward tcp:17890 tcp:17890
```

随后电脑使用 `http://127.0.0.1:17890/mcp`。结束后可移除转发：

```powershell
adb forward --remove tcp:17890
```

## App 全部界面操作

在 MCP 页点击“打开系统辅助功能设置”，手动启用 **Flux Player 智能体界面控制**。该系统授权不能由 MCP 自动授予。

启用后，智能体可读取 App 当前界面节点，执行点击、长按、输入、滚动、坐标点击、滑动和返回。网盘文件管理、书源搜索与配置、登录、下载、转存及其他已有页面可通过这组工具操作。这里提供的是完整界面操作入口，并未给每个业务功能分别增加独立 API。

操作流程：调用 `open_app` → `get_app_ui` 获取 `snapshot_id` 和 `node_id` → 点击或输入 → 重新读取界面确认结果。旧节点变化时会拒绝执行，要求重新读取。`accepted` 表示系统接受了动作，仍需检查业务结果。后台拉起 App 可能被系统限制，必要时手动打开 App。

辅助功能仅访问前台 Flux Player 界面，不读取其他应用，不保存辅助功能事件。系统授权和系统文件选择器等页面仍由用户操作；这不是系统级远程控制或 root 权限。

## 工具清单（28 个）

| 类别 | 工具 | 作用 |
|---|---|---|
| 播放 | `get_playback_state`、`pause`、`resume`、`seek`、`set_speed` | 状态、暂停、继续、跳转、倍速 |
| 界面 | `open_app`、`get_app_ui`、`click_app_ui`、`long_click_app_ui`、`set_app_ui_text`、`scroll_app_ui`、`app_back`、`tap_app_ui`、`swipe_app_ui` | App 全部页面的读取和操作 |
| 媒体 | `list_media`、`open_media` | 搜索本地媒体库，打开文件或网络媒体地址 |
| 历史 | `get_history`、`delete_history` | 查询、删除或清空本地媒体/网盘播放历史；书源听书记录通过界面访问 |
| 设置 | `get_preferences`、`update_preferences`、`reset_preferences` | 查询、按字段修改或重置全部序列化的应用/播放器设置 |
| 文件 | `list_files`、`read_file`、`write_file`、`delete_file`、`move_file`、`create_directory` | 列目录、分段读取、写入、删除、移动和建目录 |
| 状态 | `get_app_access` | 查询应用目录和辅助功能状态 |

直接媒体、历史、设置、文件和播放工具不依赖辅助功能。具体参数由 `tools/list` 的 JSON Schema 提供。

播放目标 `video` 表示视频或本地听书，`tingshu` 表示书源听书。存在多个播放器时，控制工具必须明确目标。`resume` 继续已加载内容，打开新内容使用 `open_media` 或界面工具。

设置修改前先读取现有字段及类型；`values` 按顶层字段替换，嵌套对象需提供完整新值，其他顶层字段保留。

文件操作使用绝对路径；读写还支持已授权的 `content://` URI。普通路径删除文件或空目录，不递归删除；文档 URI 的删除行为由文档提供方决定。移动不覆盖已有目标。单次读写最大 32768 字节，使用 Base64；读取可用 offset 分段，写入可用 append 追加。

文件工具使用 App 当前已经获得的 Android 权限，包括内部目录和已授权共享文件。不会绕过 Android 权限、读取其他 App 私有目录或自动授予存储权限。

## 生命周期与协议

- 服务只在本次 App 进程存活时可用，不新增保活前台服务，不随重启自动开启。
- 无认证、无会话 ID，POST 返回 JSON，通知返回 HTTP 202；GET / DELETE 返回 405，不提供 SSE 推送。
- 支持协议 `2025-03-26`、`2025-06-18`、`2025-11-25`，通过 initialize 协商。
- 请求需包含 `Content-Type: application/json` 与 `Accept: application/json, text/event-stream`。
- 请求体最大 64 KiB，需有 Content-Length，不支持分块编码；最多同时处理 4 个连接。
- 携带 Origin 的浏览器请求仍被拒绝，使用原生 MCP 客户端连接。

## 开发验证

```powershell
.\gradlew.bat :core:mcp:testDebugUnitTest
.\gradlew.bat :app:testDebugUnitTest --tests "com.fluxplayer.app.mcp.*"
.\gradlew.bat ktlintCheck :app:assembleDebug
```

协议、无认证请求、播放路由和扩展工具参数校验可在本机测试。辅助功能实际操作、存储权限、网盘操作和后台连接仍需真机验证。
