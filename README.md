<img src="docs/echo/icon.png" width="72" height="72" alt="Echo" />

# Echo

Echo 是一款安卓录音与记忆应用。手机可以持续收音、检测人声、在本机转写，并按时间回听原话。配置模型后，可以把逐字稿整理成事件和待办，按日回顾，或在「问问」中查询。

## 界面预览

<p>
  <img src="docs/echo/today.png" width="31%" alt="今天 · 录音概览" />
  <img src="docs/echo/memory-dark.png" width="31%" alt="记忆 · 事件时间线" />
  <img src="docs/echo/providers-dark.png" width="31%" alt="整理模型 · 服务商排序" />
</p>

从左到右是「今天」「记忆」和「整理模型」。画面使用演示数据。

## 手机上怎么用

1. 首次打开后授予麦克风权限。在转写设置中选择本机识别模型，点「下载」后才会获取模型文件。只需记录和搜索原话时，在「配置整理模型」点「继续」。
2. 想用 AI 整理时，在向导或「设置 → 整理模型 → 添加服务商」选择「自己填写」或供应商模板。输入名称、地址、模型 ID 和凭据。自定义网关可加请求头，自建服务可选择无需 API Key。
3. 点「拉取模型」查看服务端返回的列表，也可手工填写模型 ID。「测试连接」使用当前表单配置发送测试问候。保存后点列表中的一行即可切换。技能可以单独选供应商。

| 服务 | 接口设置 |
|---|---|
| 自建 Ollama 的 OpenAI 兼容接口 | 选「OpenAI 兼容」，地址填手机可访问的主机，如 `http://192.168.1.20:11434/v1`，模型 ID 填服务器已安装的名称。 |
| OpenAI 兼容网关 | 填供应商提供的 API 根地址或完整的 `/chat/completions` 地址。反向代理的路径前缀可以保留。 |
| Anthropic Messages | 选「Anthropic Messages」，填服务根地址或完整的 `/v1/messages` 地址。Echo 使用 Messages 格式发送整理请求和带工具调用的问答。 |
| Gemini | 使用 Gemini 模板，走 Google 的 OpenAI 兼容接口。可按账户实际可用模型覆盖预设。 |

## 数据去向

本机转写完成后，录音、逐字稿及索引保存在设备上。选择云转写会将音频发送到所选转写服务，启用 AI 整理或问答会将所需文字发送到所选模型。自动切换备用供应商默认关闭。启用云备份、内容推送或按技能指定模型时，按各自设置发送数据。

## 更新日志

App 的离线历史日志以 GitHub Releases 的正式发布说明为准。运行 `./scripts/sync-echo-changelog.ps1` 更新副本。发版时，新版本的内置日志条目和 GitHub 发布说明使用同一份文案，再在发布后运行脚本校对。

## 构建

GitHub 直装版默认自动检查更新，可在「设置 → 版本更新」关闭或手动检查。正式发布使用 `vYYYY.MM.DD` 标签和同版本的 `Echo-YYYY.MM.DD.apk`，同日修订加 `-r2` 等后缀。应用直接读取 Echo 的 GitHub Release，下载后验证文件大小、SHA-256、包名、版本和签名。应用商店版继续由商店更新。

环境音识别需在环境音或夜间设置中主动下载约 1.9 MB 的模型，识别在本机进行。带 NPU 按段省电功能的构建步骤见[本机转写构建说明](docs/Echo本机转写构建.md)。

本地分支基于上游 `main` 的 `c4adcb65`。Android 应用 ID 为 `app.echo.memory`，可与上游安装包并存。支持 Android 10 及以上的 ARM64 手机。使用 JDK 21 和 Android SDK 36。

```powershell
.\gradlew.bat :app:assembleRelease
```

本版发行标题为 **Echo 2026.12.08**，APK 位于 `app/build/outputs/apk/release/Echo-2026.12.08.apk`，标签为 `v2026.12.08`。版本使用北京时间交付日期，同日第二次正式交付起加 `-r2`、`-r3`，Android 版本码独立递增。Windows 上如果目录联接指向含中文的路径，给 Gradle 加 `-Pandroid.overridePathCheck=true`。

[Rust 架构评估](docs/Rust架构评估.md) · [许可证](LICENSE.md) · [版权及第三方声明](NOTICE.md)
