<img src="docs/echo/icon.png" width="72" height="72" alt="Echo" />

# Echo

Echo is an Android voice journal. It can transcribe speech on-device and search the resulting timeline. Configure a model provider to extract tasks, summarize conversations or ask questions about earlier recordings. The Android application ID is `app.echo.memory`.

## Screenshots

<p>
  <img src="docs/echo/today.png" width="31%" alt="Today · recording overview" />
  <img src="docs/echo/memory-dark.png" width="31%" alt="Memory · event timeline" />
  <img src="docs/echo/providers-dark.png" width="31%" alt="Model providers · fallback order" />
</p>

From left to right: Today, Memory, and model providers. All three screens use demo data.

Use **Settings → 整理模型 → 添加服务商** to add a provider. Both the setup wizard and settings support editable templates, custom endpoints, model discovery, request headers and connection tests. Cloud transcription sends audio to the selected ASR service. Summarization and question answering send the relevant text to the selected model. Automatic provider failover is off by default.

[Setup and build instructions](README.md) · [License](LICENSE.md) · [Attribution](NOTICE.md)
