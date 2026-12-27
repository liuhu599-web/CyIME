package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 网上模型目录补内置模型的新版本（11-19）：目录里现存模型的新版本不用发新版 App 就能更新。
 * 手写 ochwpro、生僻字模板等已从模型目录删掉，网上目录再列也一律忽略（见 publishedIndexIsFullyAccepted）。 */
class RemoteModelVersionsTest {
    private val sha = "e0250abf61e7efdf9ae0e4abd64ef7d52d86fc412d9f11a7c2615cdd4fca6d2b"
    private val index = """
        models:
          - id: candidate-gloss
            name: 候选中英释义词典
            category: other
            versions:
              - version: v13
                size: 3.0 MB
                files:
                  - name: cyime_gloss-v13.tsv
                    url: "https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/cyime_gloss-v13.tsv"
                    sha256: "$sha"
                    sizeBytes: 3000000
                    mirrors:
                      - "https://github.com/Cyletix/CyIME/releases/download/models/cyime_gloss-v13.tsv"
              - version: v12
                files:
                  - name: cyime_gloss-v12.tsv
                    url: "https://example.com/changed-on-the-server.tsv"
                    sha256: "$sha"
                    sizeBytes: 2747059
              - version: unpinned
                files:
                  - name: cyime_gloss-v13.tsv
                    url: "https://example.com/cyime_gloss-v13.tsv"
          - id: words-es
            name: 西班牙语补全词表
            category: language
            versions:
              - version: v2pack
                archive:
                  url: "https://github.com/Cyletix/CyIME/releases/download/models/words-es-v2pack.tar.bz2"
                  mirrors:
                    - "https://www.modelscope.cn/models/Cyletix/cyime-model/resolve/master/words-es-v2pack.tar.bz2"
                sha256: "$sha"
                files:
                  - name: cyime-words-es-v2.txt
                    sha256: "$sha"
                    sizeBytes: 10
          - id: not-in-the-app
            name: 别的
            category: other
            versions:
              - version: "1"
                files:
                  - name: a.bin
                    url: "https://example.com/a.bin"
                    sha256: "$sha"
                    sizeBytes: 1
    """.trimIndent()

    private val merged = RemoteModelVersions.merge(BuiltinModelCatalog.models, ModelIndexLoader.parseModelsIndex(index))

    @Test fun newVersionGoesFirstAndBuiltinVersionsStay() {
        val builtin = BuiltinModelCatalog.models.first { it.id == "candidate-gloss" }
        val model = merged.first { it.id == "candidate-gloss" }
        assertEquals(listOf("v13") + builtin.versions.map { it.version }, model.versions.map { it.version })
        val file = model.versions.first().files.first { it.name == "cyime_gloss-v13.tsv" }
        assertEquals(3000000L, file.sizeBytes)
        assertEquals(listOf("https://github.com/Cyletix/CyIME/releases/download/models/cyime_gloss-v13.tsv"), file.mirrors)
        // 自动更新把它当成比装着的 v12 新
        assertTrue(ModelAutoUpdater.isNewer(model, model.versions[0], model.versions.first { it.version == "v12" }))
        assertEquals("v13", ModelAutoUpdater.pendingUpdate(model, model.versions.first { it.version == "v12" }, null)?.version)
    }

    @Test fun serverCannotRewriteAVersionTheAppAlreadyHas() {
        val v12 = merged.first { it.id == "candidate-gloss" }.versions.single { it.version == "v12" }
        assertEquals(BuiltinModelCatalog.models.first { it.id == "candidate-gloss" }.versions.single { it.version == "v12" }, v12)
    }

    @Test fun archivePackKeepsItsMirrors() {
        val pack = merged.first { it.id == "words-es" }.versions.first()
        assertEquals("v2pack", pack.version)
        assertEquals(1, pack.archiveMirrors.size)
    }

    @Test fun unknownModelsAndUnpinnedVersionsAreIgnored() {
        assertEquals(BuiltinModelCatalog.models.map { it.id }, merged.map { it.id })
        assertFalse(merged.first { it.id == "candidate-gloss" }.versions.any { it.version == "unpinned" })
        val untouched = BuiltinModelCatalog.models.first { it.id == BuiltinModelCatalog.JAPANESE_DICTIONARY }
        assertSame(untouched, merged.first { it.id == untouched.id })
    }

    /** 仓库里发出去的那份目录：App 里还有的模型每个版本都收；已删模型（手写 ochwpro、生僻字/日语手写模板等）
     * 目录里还列着也一律忽略，不会重新出现在模型管理里。 */
    @Test fun publishedIndexIsFullyAccepted() {
        val published = ModelIndexLoader.parseModelsIndex(java.io.File("../store/models/index.yaml").readText())
        assertTrue(published.isNotEmpty())
        val ids = BuiltinModelCatalog.models.map { it.id }.toSet()
        val all = RemoteModelVersions.merge(BuiltinModelCatalog.models, published)
        assertEquals(BuiltinModelCatalog.models.map { it.id }, all.map { it.id })
        for (model in published) {
            if (model.id !in ids) continue // 已删模型：忽略，不收新版本
            for (version in model.versions) assertTrue("${model.id} ${version.version}", RemoteModelVersions.pinned(version))
            assertEquals(model.versions.first().version, all.first { it.id == model.id }.versions.first().version)
        }
        // 现存模型至少整句模型还在目录里且被收下
        assertTrue(published.any { it.id == CandidateModelCatalog.NGRAM && it.id in ids })
    }

    /** #498：网上目录不能换、不能加程序库，带原生库的模型只用 App 里写死的版本。 */
    @Test fun serverCannotSendNativeCode() {
        val lib = ModelFile("libopencv_java4.so", "https://example.com/libopencv_java4.so", sha, 1)
        val data = ModelFile("a.bin", "https://example.com/a.bin", sha, 1)
        assertTrue(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data, lib))))
        assertTrue(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data.copy(name = "x.DEX")))))
        assertFalse(RemoteModelVersions.carriesCode(ModelVersion("1", files = listOf(data))))
        val remote = listOf(
            ModelInfo(BuiltinModelCatalog.JAPANESE_ENGINE, "", "", ModelCategory.LANGUAGE, versions = listOf(ModelVersion("new", files = listOf(data)))),
            ModelInfo("candidate-gloss", "", "", ModelCategory.OTHER, versions = listOf(ModelVersion("evil", files = listOf(data, lib)))),
            // 已删的手写/拍照模型不在目录里，网上再列也不回来
            ModelInfo("ochwpro", "", "", ModelCategory.HANDWRITING, versions = listOf(ModelVersion("evil", files = listOf(data)))),
            ModelInfo(BuiltinModelCatalog.OCR_ENGINE, "", "", ModelCategory.OTHER, versions = listOf(ModelVersion("new", files = listOf(lib)))),
        )
        val out = RemoteModelVersions.merge(BuiltinModelCatalog.models, remote)
        assertEquals(BuiltinModelCatalog.models.map { it.id }, out.map { it.id })
        for (id in listOf(BuiltinModelCatalog.JAPANESE_ENGINE, "candidate-gloss")) {
            val builtin = BuiltinModelCatalog.models.firstOrNull { it.id == id } ?: continue
            assertSame(id, builtin, out.first { it.id == id })
        }
        // App 里没有一个模型是从网上目录拿程序库的
        assertFalse(BuiltinModelCatalog.models.any { it.id == "speech-engine" })
    }

    @Test fun pinnedNeedsHttpsAndChecksums() {
        val file = ModelFile("a.bin", "https://example.com/a.bin", sha, 1)
        assertTrue(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(downloadUrl = "http://example.com/a.bin")))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(sha256 = "abc")))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(sizeBytes = 0)))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file.copy(mirrors = listOf("http://x/a.bin"))))))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1", files = listOf(file), archiveUrl = "https://example.com/a.tar.bz2")))
        assertFalse(RemoteModelVersions.pinned(ModelVersion("1")))
    }

    /** 1.16.11：网上目录还写着只有 .lm 的 v10d，内置的 v10d-dr5pro 带着同一个 .lm 加重排；v10d 不能排到前面当「新版」。 */
    @Test fun remoteVersionWhoseFilesTheAppAlreadyShipsIsNotNewer() {
        val ngram = BuiltinModelCatalog.models.first { it.id == CandidateModelCatalog.NGRAM }
        val lm = ngram.versions.first().files.first { it.name == "t9_ngram.lm" }
        val remote = ModelIndexLoader.parseModelsIndex("""
            models:
              - id: ${CandidateModelCatalog.NGRAM}
                name: 整句模型
                category: candidate
                versions:
                  - version: v10d
                    files:
                      - name: t9_ngram.lm
                        url: "https://github.com/Cyletix/CyIME/releases/download/models/sentence-model-v10d.lm"
                        sha256: "${lm.sha256}"
                        sizeBytes: ${lm.sizeBytes}
        """.trimIndent())
        val model = RemoteModelVersions.merge(BuiltinModelCatalog.models, remote).first { it.id == CandidateModelCatalog.NGRAM }
        assertEquals(ngram.versions.map { it.version }, model.versions.map { it.version })
        assertEquals(ngram.versions.first().version, ModelAutoUpdater.latestVersion(model)?.version)
    }
}
