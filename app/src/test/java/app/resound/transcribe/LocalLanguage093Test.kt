package app.resound.transcribe

import android.app.Application
import app.resound.backup.BackupSettings
import app.resound.transcribe.local.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], manifest = Config.NONE, application = Application::class)
class LocalLanguage093Test {
    @Test fun selectionPersistsChangesLocalIdentityAndSurvivesBackup() {
        val context = RuntimeEnvironment.getApplication()
        val settings = AndroidTranscribeSettings(context)
        assertEquals(LocalAsrLanguage.Auto, settings.language.value)
        settings.setSource(TranscribeSource.Local)
        val before = settings.identity()
        var changes = 0; settings.onChanged = { changes++ }
        settings.setLanguage(LocalAsrLanguage.Chinese)
        settings.setLanguage(LocalAsrLanguage.Chinese)
        assertEquals(1, changes); assertNotEquals(before, settings.identity())
        assertEquals(LocalAsrLanguage.Chinese, AndroidTranscribeSettings(context).language.value)
        val backup = File(context.cacheDir, "language-backup").apply { mkdirs() }
        BackupSettings.capture(context, backup) { _, _ -> "" }
        settings.setLanguage(LocalAsrLanguage.Japanese)
        BackupSettings.apply(context, backup) { _, _, _ -> }
        assertEquals(LocalAsrLanguage.Chinese, AndroidTranscribeSettings(context).language.value)
    }

    @Test fun unknownStoredLanguageFallsBackAndDoesNotAffectCloudIdentity() {
        val context = RuntimeEnvironment.getApplication()
        // 测的是云端转写的标识（卡 223 起没存过时默认本机识别，这里明确选自定义服务）
        context.getSharedPreferences("transcribe", 0).edit().putString("localLanguage", "unknown").putString("source", "Custom").commit()
        val settings = AndroidTranscribeSettings(context)
        assertEquals(LocalAsrLanguage.Auto, settings.language.value)
        val before = settings.identity()
        settings.setLanguage(LocalAsrLanguage.English)
        assertEquals(before, settings.identity())
    }

    @Test fun selectingXAsrWithoutDownloadUsesIndependentCpuModel() {
        val context = RuntimeEnvironment.getApplication()
        val settings = AndroidTranscribeSettings(context)
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val before = settings.identity()
        settings.setLocalModel(LocalModel.XAsr)
        assertNotEquals(before, settings.identity())
        assertEquals(LocalModel.XAsr, AndroidTranscribeSettings(context).localModel.value)
        assertEquals(LocalBackend.Cpu, settings.localFacts().wish)
        assertFalse(settings.ready.value)
        val work = androidx.work.WorkManager.getInstance(context)
        assertTrue(work.getWorkInfosForUniqueWork(LocalModels.workName(LocalBackend.Cpu, LocalModel.XAsr)).get().isEmpty())
        val config = localRecognizerConfig(LocalBackend.Cpu, LocalAsrLanguage.Auto, LocalModels.xAsr, context.cacheDir, "").modelConfig
        assertEquals("transducer", config.modelType)
        assertTrue(config.transducer.encoder.endsWith(LocalModels.xAsr.modelName))
        assertTrue(config.transducer.decoder.endsWith(LocalModels.xDecoder))
        assertTrue(config.transducer.joiner.endsWith(LocalModels.xJoiner))
        assertEquals("昨天是 Monday。", alignedXAsrTokens("昨天是 Monday。", arrayOf(" 昨", " 天", " 是", " ", "M", "onday", " 。")).joinToString(""))
    }

    @Test fun verificationIncludesEveryTransducerFile() {
        val dir = File(RuntimeEnvironment.getApplication().cacheDir, "verify-extra").also { it.mkdirs() }
        val main = File(dir, "encoder").apply { writeText("encoder") }
        val decoder = File(dir, "decoder").apply { writeText("decoder") }
        val spec = ModelSpec("test", "", 0, "", main.name, main.length(), LocalModels.hash(main), false,
            extraFiles = listOf(ModelFile(decoder.name, decoder.length(), LocalModels.hash(decoder))))
        assertTrue(ModelVerification.verifyExtras(dir, spec))
        ModelVerification.record(dir, spec)
        assertTrue(ModelVerification.ensure(dir, spec))
        decoder.writeText("damaged")
        decoder.setLastModified(decoder.lastModified() + 5000)
        assertFalse(ModelVerification.verifyExtras(dir, spec))
        assertFalse(ModelVerification.ensure(dir, spec))
        decoder.delete()
        assertFalse(ModelVerification.matches(dir, spec))
    }

    @Test fun bothBackendsReceiveSelectedLanguageAndInvalidateModelCacheOnChange() {
        val dir = RuntimeEnvironment.getApplication().cacheDir
        for (backend in LocalBackend.entries) {
            val spec = LocalModels.spec(backend)
            val autoKey = localRecognizerKey(spec, dir, LocalAsrLanguage.Auto)
            for (language in LocalAsrLanguage.entries) {
                val config = localRecognizerConfig(backend, language, spec, dir, "/test/libs")
                assertEquals(language.code, config.modelConfig.senseVoice.language)
                assertEquals(if (backend == LocalBackend.Npu) "qnn" else "cpu", config.modelConfig.provider)
                assertEquals(File(dir, spec.modelName).path, config.modelConfig.senseVoice.model)
                if (language != LocalAsrLanguage.Auto) assertNotEquals(autoKey, localRecognizerKey(spec, dir, language))
            }
        }
    }
}
