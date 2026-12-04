# Echo

Echo is an Android voice journal. It can transcribe speech on-device and search the resulting timeline. Configure a model provider to extract tasks, summarize conversations or ask questions about earlier recordings. The Android application ID is `app.echo.memory`.

Use **Settings → 整理模型 → 添加服务商** to add a provider. Both the setup wizard and settings support editable templates, custom endpoints, model discovery, request headers and connection tests. Cloud transcription sends audio to the selected ASR service. Summarization and question answering send the relevant text to the selected model. Automatic provider failover is off by default.

[Setup and build instructions](README.md) · [License](LICENSE.md) · [Attribution](NOTICE.md)
