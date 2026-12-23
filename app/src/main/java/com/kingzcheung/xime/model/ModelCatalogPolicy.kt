package com.kingzcheung.xime.model

/**
 * 第二十七版模型目录收口：下载目录只留现行语音模型和整句（候选）模型。
 *
 * 手写、日语、日语词库/引擎、离线翻译、Qwen3、声纹、拍照、语言补全词表、释义词典等
 * 旧条目即使还在 [BuiltinModelCatalog] 里（认旧文件、其它死代码引用），也不再进
 * [ModelManager] 的目录：不列、不下载、自动更新不拉。远程索引合并后同样过滤，
 * 服务器把已删模型写回索引也加不回来。已下载的旧模型文件不强制删，
 * 存储空间「离线模型」清理时一并清掉。
 */
object ModelCatalogPolicy {
    /** Paraformer / SenseVoice / X-ASR（id 与 SpeechModelCatalog 常量一致）+ 整句三档。 */
    val downloadableIds: Set<String> = setOf(
        "paraformer-zh-en-int8",
        "sensevoice-multilingual-int8",
        "xasr-zh-en-punct-int8",
    ) + CandidateModelCatalog.NGRAM_TIERS

    fun isDownloadable(modelId: String): Boolean = modelId in downloadableIds

    fun filter(models: List<ModelInfo>): List<ModelInfo> = models.filter { isDownloadable(it.id) }

    private fun isSha256(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

    private fun isHttps(url: String): Boolean = url.startsWith("https://", ignoreCase = true)

    /**
     * 下载前校验来源：只许 https，且必须有 sha256 可核对。
     * 归档模型核对归档本身的 sha256（包内文件可不逐个写哈希，如 X-ASR）；
     * 逐文件下载的每个文件都要有 https 地址、sha256 和大小。
     * 返回 null 表示可下载，否则是给用户看的拒绝原因。
     */
    fun downloadRejection(model: ModelInfo, version: ModelVersion): String? {
        if (!isDownloadable(model.id)) return "这个模型已停用，不再下载"
        if (version.files.isEmpty()) return "模型没有文件清单，不下载"
        val archive = version.archiveUrl
        if (archive != null) {
            if (!isHttps(archive) || !version.archiveMirrors.all(::isHttps)) {
                return "模型下载地址不是 HTTPS，不下载"
            }
            if (!isSha256(version.sha256)) return "模型没有 SHA-256 校验值，不下载"
            // 包内文件写了哈希的也要是真哈希，写错格式说明目录坏了。
            if (version.files.any { it.sha256.isNotBlank() && !isSha256(it.sha256) }) {
                return "模型校验值格式不对，不下载"
            }
            return null
        }
        val bad = version.files.any { file ->
            !isHttps(file.downloadUrl) || !file.mirrors.all(::isHttps) ||
                !isSha256(file.sha256) || file.sizeBytes <= 0
        }
        return if (bad) "模型下载地址或校验值不完整，不下载" else null
    }
}
