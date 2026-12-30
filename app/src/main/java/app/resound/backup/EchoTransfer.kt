package app.resound.backup

import android.content.Context
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL
import app.resound.data.CaptureDatabase
import app.resound.data.*
import app.resound.location.PrivacyFence
import app.resound.transcribe.AndroidTranscribeSettings
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.modes.GCMBlockCipher
import org.bouncycastle.crypto.modes.GCMModeCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.json.JSONObject
import java.io.*
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.*
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal data class TransferInfo(val version: String, val time: Long, val recordings: Int,
    val bytes: Long, val included: Boolean, val missing: Int, val digest: String)

/** One authenticated stream, including the index. Do not open the ZIP until the tag has verified. */
internal object EchoTransfer {
    private val magic = "ECHO-MOVE-1\n".toByteArray()
    private const val LIMIT = 64L * 1024 * 1024 * 1024
    private const val CONFIG = "echo-asr-extra"
    private const val STATS = "echo-parallel-stats"
    private const val TRIPS = "echo-trip-context"
    private const val ZONES = "echo-private-zones"
    private val serviceId = Regex("extra-[a-f0-9-]{36}")
    private val audioName = Regex("(segments|import-segments)/([0-9]+)\\.(ogg|m4a|wav|mp3|flac|aac|opus|pcm)")
    private val comparison = Regex("comparisons/c-[0-9]+-[0-9]+")
    private fun cipher(pass: String, salt: ByteArray, nonce: ByteArray, encrypt: Boolean): GCMModeCipher {
        require(pass.isNotBlank() && pass.length in 8..256)
        val spec = PBEKeySpec(pass.toCharArray(),salt,210000,256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
            finally { spec.clearPassword() }
        return try {
            GCMBlockCipher.newInstance(AESEngine.newInstance()).apply {
                init(encrypt,AEADParameters(KeyParameter(key),128,nonce,magic))
            }
        } finally { key.fill(0) }
    }

    private fun pack(target: File, pass: String, write: (ZipOutputStream) -> Unit) {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val nonce = ByteArray(12).also(random::nextBytes)
        target.outputStream().buffered(65536).use { out ->
            out.write(magic); out.write(salt); out.write(nonce)
            ZipOutputStream(org.bouncycastle.crypto.io.CipherOutputStream(out,cipher(pass,salt,nonce,true))).use {
                it.setLevel(0)
                write(it)
            }
        }
    }

    private fun decrypt(source: InputStream, target: File, pass: String, active: () -> Unit): String {
        val md = MessageDigest.getInstance("SHA-256")
        try {
            DataInputStream(java.security.DigestInputStream(source.buffered(),md)).use { input ->
                require(ByteArray(magic.size).also { input.readFully(it) }.contentEquals(magic))
                val salt = ByteArray(16).also { input.readFully(it) }
                val nonce = ByteArray(12).also { input.readFully(it) }
                val aes = cipher(pass,salt,nonce,false)
                val buffer = ByteArray(65536)
                val output = ByteArray(buffer.size+32)
                target.outputStream().buffered().use { out ->
                    var total = 0L
                    while (true) {
                        active()
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > LIMIT) throw BackupFailure("迁移文件超过 64 GiB")
                        out.write(output,0,aes.processBytes(buffer,0,n,output,0))
                    }
                    out.write(output,0,aes.doFinal(output,0))
                }
            }
        } catch (e: Exception) {
            target.delete()
            if (e is java.util.concurrent.CancellationException || e is BackupFailure) throw e
            throw BackupFailure("无法验证迁移包，请检查口令、文件是否完整和可用空间")
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun config(context: Context, settings: AndroidTranscribeSettings): JSONObject {
        val data = JSONObject()
        for (name in listOf(CONFIG,STATS,ZONES,TRIPS)) {
            val json = JSONObject()
            context.getSharedPreferences(name,0).all.forEach { (k,v) ->
                when {
                    name==CONFIG && k.matches(serviceId) -> json.put(k,JSONObject(settings.unseal(v as String,k)))
                    v is Set<*> -> json.put(k,org.json.JSONArray(v.toList()))
                    else -> json.put(k,v)
                }
            }
            data.put(name,json)
        }
        return data
    }

    fun export(context: Context, db: CaptureDatabase, work: File, pass: String, audio: Boolean,
               active: () -> Unit, report: (String) -> Unit): Pair<File,TransferInfo> {
        val now = System.currentTimeMillis()
        val version = context.packageManager.getPackageInfo(context.packageName,0).versionName.orEmpty()
        val core = File(work,"core.zip")
        val stage = File(work,"content").apply { check(mkdirs()) }
        report("正在保存记录和设置…")
        BackupArchive.create(context,db,stage,core,now)
        val checked = File(work,"checked")
        BackupArchive.verify(core,checked,db.readSqlBlocking("PRAGMA user_version") { check(it.step()); it.getLong(0).toInt() })
        checked.deleteRecursively()
        val settings = AndroidTranscribeSettings(context)
        val output = File(work,"transfer.echo")
        val roots = listOf("segments","import-segments").associateWith { File(context.filesDir,it).canonicalPath + File.separator }
        var count = 0
        var missing = 0
        fun guard() {
            active()
            if (PrivacyFence.blocked) throw BackupFailure("隐私区域保护中，已停止导出")
        }
        pack(output,pass) { zip ->
            fun entry(name: String, stream: InputStream) {
                stream.use { input ->
                    guard()
                    zip.putNextEntry(ZipEntry(name))
                    val buf = ByteArray(65536)
                    while (true) {
                        guard()
                        val n = input.read(buf)
                        if (n < 0) break
                        zip.write(buf,0,n)
                    }
                    zip.closeEntry()
                }
            }
            entry("core.zip",core.inputStream())
            entry("settings.json",config(context,settings).toString().byteInputStream())
            AndroidSQLiteDriver().open(File(stage,BackupArchive.DATABASE).path).use { sql ->
                if (audio) {
                    val samples = app.resound.voiceprint.SampleAudioStore.directory(context)
                    sql.prepare("SELECT id FROM voiceprint_samples").use { rows ->
                        while (rows.step()) {
                            val file = File(samples,"local-${rows.getLong(0)}.wav")
                            if (file.isFile && file.canonicalFile.parentFile==samples.canonicalFile)
                                entry("voiceprint-samples/${file.name}",file.inputStream())
                        }
                    }
                }
                sql.prepare("SELECT id,startAt,path FROM segments").use { rows ->
                    while(rows.step()) {
                        guard()
                        val id = rows.getLong(0)
                        val start = rows.getLong(1)
                        settings.extra.load(id,start)?.let {
                            entry("comparisons/c-$id-$start",it.toString().byteInputStream())
                        }
                        if (!audio) continue
                        val file = File(rows.getText(2))
                        val folder = roots.entries.firstOrNull { file.canonicalPath.startsWith(it.value) }?.key
                        if (folder==null || !file.isFile || file.length()==0L) { missing++; continue }
                        val path = "$folder/$id.${file.extension.lowercase()}"
                        if (!audioName.matches(path)) throw BackupFailure("有不支持的录音格式，请保留原安装")
                        if (count%50==0) report("正在打包录音，已完成 $count 段…")
                        entry(path,file.inputStream())
                        count++
                    }
                }
            }
            entry("info.json",JSONObject().put("version",version).put("time",now).put("count",count)
                .put("audio",audio).put("missing",missing).toString().byteInputStream())
        }
        stage.deleteRecursively()
        core.delete()
        if(output.length()>LIMIT) throw BackupFailure("迁移文件超过 64 GiB，请分开保存录音")
        report("正在校验迁移包…")
        val digest = output.inputStream().use { decrypt(it,File(work,"verify.zip"),pass,::guard) }
        return output to TransferInfo(version,now,count,output.length(),audio,missing,digest)
    }
    fun read(context: Context, db: CaptureDatabase, work: File, input: InputStream, pass: String,
             expected: TransferInfo?, active: () -> Unit, report: (String) -> Unit,
             install: (File, (File) -> Unit) -> Unit): TransferInfo {
        report("正在验证口令和文件完整性…")
        val raw = File(work,"source.zip")
        val digest = input.use { decrypt(it,raw,pass,active) }
        if (expected!=null && digest!=expected.digest) throw BackupFailure("文件已变化，请重新选择")
        val settings = AndroidTranscribeSettings(context)
        val core = File(work,"core.zip")
        val move = File(work,"move").apply { check(mkdirs()) }
        val files = mutableMapOf<Long,String>()
        var total = 0L
        val info = ZipFile(raw).use { z ->
            val names = HashSet<String>()
            fun copy(item: ZipEntry,to: File) {
                to.parentFile!!.mkdirs()
                z.getInputStream(item).use { src ->
                    to.outputStream().use { out ->
                        val bytes = ByteArray(65536)
                        while(true) {
                            active()
                            val n = src.read(bytes)
                            if (n<0) break
                            total += n
                            require(total<=LIMIT)
                            out.write(bytes,0,n)
                        }
                    }
                }
                require(to.length()==item.size)
            }
            fun obj(name: String,limit: Long): JSONObject {
                val item = requireNotNull(z.getEntry(name))
                require(item.size in 1..limit)
                return JSONObject(z.getInputStream(item).bufferedReader().use { it.readText() })
            }
            val meta = obj("info.json",4096)
            val summary = TransferInfo(meta.getString("version"),meta.getLong("time"),meta.getInt("count"),
                raw.length()+magic.size+44,meta.getBoolean("audio"),meta.getInt("missing"),digest)
            require(summary.version.length<=100 && summary.recordings>=0 && summary.missing>=0)
            val config = obj("settings.json",16L*1024*1024)
            val extra = config.getJSONObject(CONFIG)
            extra.keys().asSequence().toList().filter { it.matches(serviceId) }.forEach { id ->
                val row = extra.getJSONObject(id)
                listOf("name","url","model","token").forEach { row.getString(it) }
                require(row.getInt("timeout") in 10..3600)
                row.getBoolean("enabled")
                if (expected!=null) extra.put(id,settings.seal(row.toString(),id))
            }
            val zones = config.getJSONObject(ZONES)
            zones.optJSONArray("zones")?.let { list ->
                repeat(list.length()) { i ->
                    val parts = list.getString(i).split(",")
                    require(parts.size==3 && parts[0].toDouble() in -90.0..90.0 &&
                        parts[1].toDouble() in -180.0..180.0 && parts[2].toInt() in 100..5000)
                }
            }
            if(expected!=null) File(move,"config.json").writeText(config.toString())
            for(item in z.entries()) {
                active()
                val name = item.name
                require(names.add(name) && !item.isDirectory && names.size<=1000000)
                when {
                    name=="info.json" || name=="settings.json" -> Unit
                    name=="core.zip" -> copy(item,core)
                    name.matches(Regex("voiceprint-samples/local-[0-9]+[.]wav")) -> {
                        require(summary.included && item.size in 1..16777216L)
                        if (expected!=null) copy(item,File(move,name))
                    }
                    comparison.matches(name) -> {
                        require(item.size in 1..16777216L)
                        if(expected!=null) {
                            val row = obj(name,16777216)
                            val file = File(move,name)
                            file.parentFile!!.mkdirs()
                            file.writeText(settings.seal(row.toString(),file.name))
                        }
                    }
                    else -> {
                        val match = requireNotNull(audioName.matchEntire(name))
                        val id = match.groupValues[2].toLong()
                        require(summary.included && item.size>0 && files.put(id,name)==null)
                        if(expected!=null) {
                            if(files.size%50==1) report("正在还原录音 ${files.size} / ${summary.recordings}…")
                            copy(item,File(move,name))
                        }
                    }
                }
            }
            require(files.size==summary.recordings && core.isFile)
            summary
        }
        raw.delete()
        val checked = File(work,"checked")
        BackupArchive.verify(core,checked,db.readSqlBlocking("PRAGMA user_version") { check(it.step()); it.getLong(0).toInt() })
        val manifest = JSONObject(File(checked,"manifest.json").readText())
        require(manifest.getString("appVersion")==info.version && manifest.getLong("createdAt")==info.time)
        checked.deleteRecursively()
        if(expected!=null) {
            require(expected==info)
            active()
            install(core) { verified ->
                AndroidSQLiteDriver().open(File(verified,BackupArchive.DATABASE).path).use { sql ->
                    sql.execSQL("BEGIN IMMEDIATE")
                    try {
                        sql.prepare("UPDATE segments SET localAudio=-1, path=? || id").use { stmt ->
                            stmt.bindText(1,File(context.filesDir,"missing-audio/segment-").absolutePath)
                            stmt.step()
                        }
                        sql.prepare("UPDATE segments SET localAudio=1,path=?,sizeBytes=? WHERE id=?").use { stmt ->
                            files.forEach { (id,path) ->
                                val file = File(move,path)
                                stmt.bindText(1,File(context.filesDir,path).absolutePath)
                                stmt.bindLong(2,file.length())
                                stmt.bindLong(3,id)
                                stmt.step()
                                stmt.reset()
                            }
                        }
                        sql.prepare("SELECT count(*) FROM segments WHERE localAudio=1").use {
                            require(it.step() && it.getLong(0)==files.size.toLong())
                        }
                        sql.execSQL("COMMIT")
                    } catch (e: Exception) { sql.execSQL("ROLLBACK"); throw e }
                    sql.prepare("PRAGMA wal_checkpoint(TRUNCATE)").use { check(it.step() && it.getLong(0)==0L) }
                }
                check(core.delete())
            check(move.renameTo(File(verified,"move")))
            }
        }
        return info
    }

    fun apply(context: Context, move: File) {
        val config = JSONObject(File(move,"config.json").readText())
        for (name in listOf(CONFIG,STATS,ZONES,TRIPS)) {
            val values = config.getJSONObject(name)
            val edit = context.getSharedPreferences(name,0).edit().clear()
            for(k in values.keys()) {
                when {
                    name==CONFIG && serviceId.matches(k) -> edit.putString(k,values.getString(k))
                    name==CONFIG && k in setOf("parallel","local","merge") -> edit.putBoolean(k,values.getBoolean(k))
                    name==STATS && k.startsWith("last-") -> edit.putLong(k,values.getLong(k))
                    name==STATS && serviceId.matches(k) -> edit.putString(k,values.getString(k))
                    name==TRIPS && k=="periods" -> edit.putString(k,values.getString(k))
                    name==ZONES && k=="zones" -> {
                        val list = values.getJSONArray(k)
                        edit.putStringSet(k,(0 until list.length()).map { list.getString(it) }.toSet())
                    }
                    name==ZONES && k in setOf("enter","exit") -> edit.putInt(k,values.getInt(k))
                    name==ZONES && k in setOf("on","stop","inside","locked") -> edit.putBoolean(k,values.getBoolean(k))
                    else -> error("未知迁移设置")
                }
            }
            check(edit.commit())
        }
        val source = JSONObject(File(move.parentFile,"manifest.json").readText()).getString("appVersion")
        val current = context.packageManager.getPackageInfo(context.packageName,0).versionName
        if (source!=current) check(context.getSharedPreferences("home-notices",0).edit().putString("echoOpened",source).commit())
    }
}
