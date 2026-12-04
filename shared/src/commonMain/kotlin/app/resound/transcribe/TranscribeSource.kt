package app.resound.transcribe

enum class TranscribeSource(val title: String) {
    Doubao("豆包"), Local("本地"), Custom("自定义"), OfficialCloud("官方转写服务");

    val canRunOffline: Boolean get() = this == Local || this == OfficialCloud

    fun queuedSource() = if (this == Doubao) Local else this

    fun availableSource() = if (this == Doubao || this == OfficialCloud) Local else this

    companion object {
        val displayOrder: List<TranscribeSource> get() = listOf(Local, Custom)
    }
}
