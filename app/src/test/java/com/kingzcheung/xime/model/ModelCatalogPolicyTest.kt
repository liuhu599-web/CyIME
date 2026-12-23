package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** 第二十七版目录收口：只留 Paraformer/SenseVoice/X-ASR + 整句三档，下载必须 https + sha256。 */
class ModelCatalogPolicyTest {
    private val sha = "a".repeat(64)

    private fun model(id: String, version: ModelVersion) =
        ModelInfo(id, id, "", ModelCategory.ASR, versions = listOf(version))

    @Test fun builtinCatalogFiltersToSpeechAndSentenceOnly() {
        val ids = ModelCatalogPolicy.filter(BuiltinModelCatalog.models).map { it.id }.toSet()
        assertEquals(ModelCatalogPolicy.downloadableIds, ids)
    }

    @Test fun everyWhitelistedBuiltinVersionPassesDownloadCheck() {
        for (model in ModelCatalogPolicy.filter(BuiltinModelCatalog.models)) {
            val version = model.resolvedVersion()
            assertNotNull(model.id, version)
            assertNull(model.id, ModelCatalogPolicy.downloadRejection(model, version!!))
        }
    }

    @Test fun unrelatedModelIsRejectedEvenWithGoodSource() {
        val version = ModelVersion(files = listOf(ModelFile("m.onnx", "https://example.com/m.onnx", sha, 10L)))
        assertNotNull(ModelCatalogPolicy.downloadRejection(model("qwen3-asr-0.6b", version), version))
        assertNotNull(ModelCatalogPolicy.downloadRejection(model("ochwpro", version), version))
    }

    @Test fun httpOrMissingShaIsRejected() {
        val id = "paraformer-zh-en-int8"
        val http = ModelVersion(files = listOf(ModelFile("m.onnx", "http://example.com/m.onnx", sha, 10L)))
        assertNotNull(ModelCatalogPolicy.downloadRejection(model(id, http), http))
        val noSha = ModelVersion(files = listOf(ModelFile("m.onnx", "https://example.com/m.onnx", "", 10L)))
        assertNotNull(ModelCatalogPolicy.downloadRejection(model(id, noSha), noSha))
        val httpMirror = ModelVersion(files = listOf(
            ModelFile("m.onnx", "https://example.com/m.onnx", sha, 10L, mirrors = listOf("http://mirror.example.com/m.onnx"))))
        assertNotNull(ModelCatalogPolicy.downloadRejection(model(id, httpMirror), httpMirror))
    }

    @Test fun archiveNeedsHttpsAndArchiveSha() {
        val id = "xasr-zh-en-punct-int8"
        val ok = ModelVersion(
            archiveUrl = "https://example.com/a.tar.bz2", sha256 = sha,
            files = listOf(ModelFile("encoder.onnx", "", "", 0L)),
        )
        assertNull(ModelCatalogPolicy.downloadRejection(model(id, ok), ok))
        val noSha = ok.copy(sha256 = "")
        assertNotNull(ModelCatalogPolicy.downloadRejection(model(id, noSha), noSha))
        val http = ok.copy(archiveUrl = "http://example.com/a.tar.bz2")
        assertNotNull(ModelCatalogPolicy.downloadRejection(model(id, http), http))
    }
}
