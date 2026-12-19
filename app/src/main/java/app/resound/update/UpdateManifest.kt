package app.resound.update

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** 所有发布地址只在此处维护；正式和预览文件独立回退。 */
internal object UpdateSources {
    private const val RELEASES = "https://github.com/201SAndvic/Echo/releases"
    val official = listOf(UpdateSource("Echo GitHub", "https://api.github.com/repos/201SAndvic/Echo/releases/latest", github = true) { version, file ->
        "$RELEASES/download/v$version/$file"
    })
    val preview = emptyList<UpdateSource>()

}

internal data class UpdateSource(val name: String, val manifestUrl: String, val github: Boolean, val artifactUrl: (String, String) -> String) {
    constructor(name: String, manifestUrl: String, artifactUrl: (String, String) -> String) : this(name, manifestUrl, false, artifactUrl)
}
internal data class UpdateAsset(val file: String, val sha256: String, val size: Long) {
    fun json() = JSONObject().put("file", file).put("sha256", sha256).put("size", size)
}
internal data class UpdatePatch(val fromSha256: String, val asset: UpdateAsset)
internal data class UpdateManifest(
    val versionCode: Int, val versionName: String, val notes: String,
    val apk: UpdateAsset, val patches: List<UpdatePatch>,
    val previewSource: Boolean = false,
    val github: Boolean = false,
) {
    val preview: Boolean get() = "-preview." in versionName
    fun newerThan(installed: Long, installedName: String = "") =
        if (github) versionCode > (releaseOrder(installedName.substringBefore("-preview.")) ?: Int.MAX_VALUE)
        else versionCode > installed
    fun patchFor(sha256: String?) = patches.firstOrNull { it.fromSha256.equals(sha256, ignoreCase = true) }
    fun info(patch: UpdatePatch?) = UpdateInfo(versionCode, versionName, notes, patch?.asset?.size ?: apk.size, patch != null, preview)
    fun json(): String = JSONObject().put("versionCode", versionCode).put("versionName", versionName)
        .put("notes", notes).put("github", github).put("apk", apk.json()).put("patches", JSONArray().apply {
            patches.forEach { put(it.asset.json().put("fromSha256", it.fromSha256)) }
        }).toString()

    companion object {
        private val releaseName = Regex("""(\d{4}\.\d{2}\.\d{2})(?:-r([2-9]|[1-9][0-9]{1,2}))?""")
        private fun releaseOrder(name: String): Int? {
            val match = releaseName.matchEntire(name) ?: return null
            val day = runCatching { java.time.LocalDate.parse(match.groupValues[1].replace('.', '-')) }.getOrNull()
                ?: return null
            return (day.toEpochDay() * 1000L + (match.groupValues[2].toIntOrNull() ?: 1))
                .takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
        }

        fun githubRelease(text: String): UpdateManifest {
            val release = JSONObject(text)
            require(!release.getBoolean("draft") && !release.getBoolean("prerelease"))
            val tag = string(release, "tag_name")
            val version = tag.removePrefix("v")
            require(tag == "v$version")
            val order = requireNotNull(releaseOrder(version))
            val assets = release.getJSONArray("assets")
            val apk = (0 until assets.length()).map(assets::getJSONObject).single {
                it.optString("name") == "Echo-$version.apk" && it.optString("state") == "uploaded"
            }
            val digest = string(apk, "digest")
            require(digest.startsWith("sha256:"))
            return UpdateManifest(order, version, release.optString("body"), asset(JSONObject()
                .put("file", string(apk, "name")).put("size", integer(apk, "size")).put("sha256", digest.removePrefix("sha256:"))),
                emptyList(), github = true)
        }

        fun parse(text: String): UpdateManifest {
            val root = JSONObject(text)
            val code = integer(root, "versionCode").also { require(it in 1..Int.MAX_VALUE) }.toInt()
            val github = root.optBoolean("github")
            val version = string(root, "versionName").also {
                if (github) require(releaseOrder(it) == code)
                else require(it.matches(Regex("[0-9]+(?:\\.[0-9]+)+(?:-preview\\.[0-9]+)?")))
            }
            val notes = string(root, "notes")
            val apk = asset(root.getJSONObject("apk"))
            val items = root.getJSONArray("patches").also { require(it.length() <= 5) }
            val patches = (0 until items.length()).map { index ->
                val item = items.getJSONObject(index)
                UpdatePatch(hash(item, "fromSha256"), asset(item))
            }
            require(patches.map { it.fromSha256 }.distinct().size == patches.size)
            return UpdateManifest(code, version, notes, apk, patches, github = github)
        }
        private fun string(json: JSONObject, key: String) = (json.get(key) as? String) ?: error("invalid_$key")
        private fun integer(json: JSONObject, key: String): Long = when (val value = json.get(key)) {
            is Int -> value.toLong()
            is Long -> value
            else -> error("invalid_$key")
        }
        private fun hash(json: JSONObject, key: String) = string(json, key).also {
            require(it.length == 64 && it.all { c -> c in '0'..'9' || c.lowercaseChar() in 'a'..'f' })
        }.lowercase()
        private fun asset(json: JSONObject): UpdateAsset {
            val file = string(json, "file").also {
                require(it.length <= 180 && it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]*")) && ".." !in it)
            }
            // 为差异包 + 整包及 20% 余量的加法留出空间，防止恶意数值溢出。
            val size = integer(json, "size").also { require(it in 1..Long.MAX_VALUE / 4) }
            return UpdateAsset(file, hash(json, "sha256"), size)
        }
    }
}

internal fun File.updateSha256(): String = inputStream().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().hex()
}
internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal class UpdateFailure(val human: String, val reason: String) : java.io.IOException(reason)
internal const val UPDATE_NETWORK_ERROR = "连不上更新服务器，稍后再试"
internal const val UPDATE_INTEGRITY_ERROR = "下载的安装包不完整，稍后再试"
