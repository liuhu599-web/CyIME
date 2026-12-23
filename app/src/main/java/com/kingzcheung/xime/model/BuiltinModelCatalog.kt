package com.kingzcheung.xime.model

/** Versioned local catalog: downloads go directly to model publishers, without a market request. */
object BuiltinModelCatalog {
    /** CyIME 自己 Release 里的原样转存（许可见该 Release 的 NOTICE-models.txt），海外线路优先。 */
    private const val RELEASE = "https://github.com/Cyletix/CyIME/releases/download/models/"
    // Firefox Translations (MPL-2.0). Files pinned to Mozilla Remote Settings translations-models-v2
    // decompressedHash/decompressedSize. DownloadMirrors also provides the domestic hf-mirror.com route.
    private const val FIREFOX = "https://huggingface.co/midudev/firefox-translations/resolve/6f6acd72c26975a06a8e61b72d1fbacbd184c23f/"
    const val SPEAKER_MODEL = "speaker-campplus-zh"
    const val SPEAKER_MODEL_FILE = "3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx"
    /** 拍照识别（PP-OCRv5 mobile）。轻量版不带，第一次拍照识别时下载；带模型的安装包仍内置在 assets/ocr/ppocr-v5。 */
    const val OCR_MODEL = "ocr-ppocr-v5"
    /** 拍照识别引擎（OpenCV 原生库）。轻量版不带，和拍照识别模型一起下载（ocr/OcrEngine.kt）。 */
    const val OCR_ENGINE = "ocr-engine"
    /** 手写生僻字模板、日语手写模板（assets/handwriting 里的几份大文件）。轻量版不带，和手写模型、开日语时一起下载（handwriting/HandwritingAssets.kt）。 */
    const val HANDWRITING_RARE = "handwriting-rare"
    const val JAPANESE_HANDWRITING = "japanese-handwriting"
    /** 日语词库（azooKey 词典 zip）和日语转换引擎（libCyAzooKey.so）。轻量版不带，在「语言与方案」打开日语时下载（settings/JapanesePack.kt）。 */
    const val JAPANESE_DICTIONARY = "japanese-dictionary"
    const val JAPANESE_ENGINE = "japanese-engine"

    val models = com.kingzcheung.xime.speech.SpeechModelCatalog.models + CandidateModelCatalog.models + listOf(
        // 日语词库：tasks-japanese.gradle.kts 生成的 azooKey 词典 zip（上游固定提交 + Mozc 名词，内容哈希 7776faa0…，
        // 和以前打进安装包的 assets/azookey/dictionary.zip 逐字节相同），原样传到 Release `models` 和魔搭。
        // 轻量版开日语时下载，解到 rime/azookey/dictionary；完整版、离线包仍在安装包里。
        ModelInfo(JAPANESE_DICTIONARY, "日语词库", "日语转换用的 azooKey 词库（含 Mozc 的人名地名）。轻量版开日语时下载，完整版已内置。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "7776faa0", size = "18.3 MB",
                files = listOf(
                    ModelFile("dictionary.zip", RELEASE + "japanese-dictionary-7776faa0.zip", "0fd3bb8689ee4fde6519d0d12ad4fbc7e000d112be566ddae80499c6cbc7c486", 19213569L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-dictionary-7776faa0.zip")),
                )))),
        // 候选注释“释义”用的词典（tools/dictionaries/glossary/build_glossary.py 生成）；id 与 CandidateGlossary.MODEL_ID 一致。
        ModelInfo("candidate-gloss", "候选中英释义词典", "候选注释选「释义」时用：中文候选旁显示英文，英文候选旁显示中文。英→中取自 ECDICT，中→英取自 CC-CEDICT（MDBG）。", ModelCategory.OTHER,
            // v8：去掉俚语／粗口义项，多音字按 Rime 常用读音、义项按英文反查来选（v1 有 几号 → heroin）；补齐常用单字和词组；
            // 常见的说话用短语用电脑上离线翻译翻好、且译回中文一致的才收，不收带地名人名的（带 “+”，只显示）。
            // v10：单字只给常用且意思明确的（公开语料最常用约 870 字人工看过），生僻字不显示；公开聊天语料最常用的词组人工补齐、改正错义项；v11 常用实词不再被过严的筛子挡掉，补“X的”形容词；v12 不用截断的长释义，常用动词加“了”给过去式。
            versions = listOf(ModelVersion(version = "v12", size = "2.7 MB",
                files = listOf(
                    ModelFile("cyime_gloss-v12.tsv", "https://github.com/Cyletix/CyIME/releases/download/models/cyime_gloss-v12.tsv", "46ad175c5ea63cf1d9de5999aa615dbaf09a5689e71dc7d20c17e177fd22e761", 2747059L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime_gloss-v12.tsv")),
                )))),
        // 2026-11-03 起不再提供下载：中文边说边出字用 Paraformer，定稿用 SenseVoice / X-ASR（效果更好）。
        // 已经下载、正在用的照旧能用；条目留着，模型管理里可以删。
        ModelInfo("zipformer-zh-int8", "Zipformer · 中文", "中文语音识别，边说边出字。", ModelCategory.ASR,
            versions = listOf(ModelVersion(version = "v1.0", size = "132.63MB", retired = true,
                archiveUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2", sha256 = "5a2832047ea1f97dd0dc595b816c230c4bafad65cfc0341fa57517cadc50afd0",
                // 魔搭上的同一归档（2026-10-12 核对哈希一致），国内线路优先用它。
                archiveMirrors = listOf("https://www.modelscope.cn/models/bikeand/asr/resolve/master/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2"),
                files = listOf(
                    ModelFile("encoder.int8.onnx", "", "", 0L),
                    ModelFile("decoder.onnx", "", "", 0L),
                    ModelFile("joiner.int8.onnx", "", "", 0L),
                    ModelFile("tokens.txt", "", "", 0L),
                )))),
        // 离线翻译（翻译插件没填 API 时用，translate/OfflineTranslation.kt；引擎 libcytranslate.so 在安装包里）。
        // Mozilla Firefox 翻译模型，取自 storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data
        // 的 db/models.json（2026-11-08），解压后原样转存到 Release `models` 和魔搭，文件名前加 translate-<方向>-v1-。
        // 中译英：Firefox「Release Android」版 models/zh-en/cjk_retrain_base-memory_cNY_yaJCStGwnTeXgW8A5w，两边共用一个词表。
        ModelInfo("translate-zh-en", "离线翻译 · 中译英", "不联网把中文翻成英文。Mozilla Firefox 的翻译模型。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "52.0 MB",
                files = listOf(
                    ModelFile("model.zhen.intgemm.alphas.bin", RELEASE + "translate-zh-en-v1-model.zhen.intgemm.alphas.bin", "5cd149601802fc8a18124a1c1306144dbbedc058630c4ddb2d53aa76fa9c7c06", 43977787L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-model.zhen.intgemm.alphas.bin")),
                    ModelFile("vocab.zhen.spm", RELEASE + "translate-zh-en-v1-vocab.zhen.spm", "dff594318ab7d8b7b60b844ab98ebe6b932ae8045fab15235404c787715965b3", 1359697L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-vocab.zhen.spm")),
                    ModelFile("lex.50.50.zhen.s2t.bin", RELEASE + "translate-zh-en-v1-lex.50.50.zhen.s2t.bin", "8524dd4c93ffd7f0ae7be32f77a7c14fea7cdbbebe34ea6ad0ec368d5ddd8b13", 9219192L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-zh-en-v1-lex.50.50.zhen.s2t.bin")),
                )))),
        // 英译中：Firefox「Release」版 models/en-zh/llmaat_finetune10M_qe8_f2_ByQcSxGXQRqGi-UTxYE43g，源、目标各一个词表。
        ModelInfo("translate-en-zh", "离线翻译 · 英译中", "不联网把英文翻成中文。Mozilla Firefox 的翻译模型。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v1", size = "48.7 MB",
                files = listOf(
                    ModelFile("model.enzh.intgemm.alphas.bin", RELEASE + "translate-en-zh-v1-model.enzh.intgemm.alphas.bin", "ce4486f728641a36269a245248dcb53405e76d96d9eba68dcb4172f29521e092", 42992955L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-model.enzh.intgemm.alphas.bin")),
                    ModelFile("srcvocab.enzh.spm", RELEASE + "translate-en-zh-v1-srcvocab.enzh.spm", "bd9b65504acc6d9726dd281f7defc2adb7c2c22d0688fe2f84697de25197c8c5", 806952L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-srcvocab.enzh.spm")),
                    ModelFile("trgvocab.enzh.spm", RELEASE + "translate-en-zh-v1-trgvocab.enzh.spm", "aded6993c36e440284d11cec3f6b8aef9c0e43188a772d80be342a713adf223d", 772004L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-trgvocab.enzh.spm")),
                    ModelFile("lex.50.50.enzh.s2t.bin", RELEASE + "translate-en-zh-v1-lex.50.50.enzh.s2t.bin", "4a5e5827788060f1d718a8132b69440929387514a045796e9b77f935db68c055", 6506248L,
                        mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "translate-en-zh-v1-lex.50.50.enzh.s2t.bin")),
                )))),
        // 中日互译在本机经英语中转，复用上面的中英文件。日译英使用 Mozilla Android 版本。
        ModelInfo("translate-en-ja", "离线翻译 · 英译日", "中译日需要中译英和英译日两个模型，全程在本机翻译。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v3.0", size = "47.3 MB", files = listOf(
                ModelFile("model.enja.intgemm.alphas.bin", FIREFOX + "en-ja/model.enja.intgemm.alphas.bin", "59ae659f9bb63e4f81f474fe3c03d3f4499434b5f9e779fab7c12a45f31fd562", 43849787L),
                ModelFile("srcvocab.enja.spm", FIREFOX + "en-ja/srcvocab.enja.spm", "970c98d174fc01e0339fbabbf45af36a4be3f26f819ec1a5ea1189f71e091889", 796275L),
                ModelFile("trgvocab.enja.spm", FIREFOX + "en-ja/trgvocab.enja.spm", "3b3d9f8f3a034d98d0a476f1794fa79c01e4e98a967ceb6777a66ba2d03ec1e1", 827144L),
                ModelFile("lex.50.50.enja.s2t.bin", FIREFOX + "en-ja/lex.50.50.enja.s2t.bin", "edfb7eb47b98a2689b804ab3614c31b24f1257aa54b1154da3d85e1ae8152d9f", 4128360L),
            )))),
        ModelInfo("translate-ja-en", "离线翻译 · 日译英", "日译中需要日译英和英译中两个模型，全程在本机翻译。", ModelCategory.OTHER,
            versions = listOf(ModelVersion(version = "v3.1", size = "52.2 MB", files = listOf(
                ModelFile("model.jaen.intgemm.alphas.bin", FIREFOX + "ja-en/model.jaen.intgemm.alphas.bin", "3a603e20bfe1be86071913f9e23ab5129075bc0a8490151020ac4821e4f17302", 43977787L),
                ModelFile("vocab.jaen.spm", FIREFOX + "ja-en/vocab.jaen.spm", "5cb217758bae05877bb3f0c2f612e4e7c1e4cb03c10db11f4a47098d7ae62919", 1443222L),
                ModelFile("lex.50.50.jaen.s2t.bin", FIREFOX + "ja-en/lex.50.50.jaen.s2t.bin", "525f412f0d210536c2933c78ae395fa0bf2b5ee6cc5dda61ebc2e79410ebaee4", 9348172L),
            )))),
        // 字母逐字上屏的语言（LetterLanguage）的补全词表：不进安装包，开启语言时下载。
        // 源文件在 tools/wordlists（build_words.py 生成，来源见 NOTICE），原样传到 Release `models` 和魔搭。
        ModelInfo("words-es", "西班牙语补全词表", "西班牙语键盘的单词补全，约 4 万个常用词。不打重音也能补全：cancion → canción、ano → año。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.34 MB",
                files = listOf(ModelFile("cyime-words-es-v1.txt", RELEASE + "cyime-words-es-v1.txt", "883f448de2eb617dd1e8269d8b3ce6c63a253c08c2b4e7ec9df27cfc606be9cf", 351490L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-es-v1.txt")))))),
        ModelInfo("words-de", "德语补全词表", "德语键盘的单词补全，约 4 万个常用词。不打变音也能补全：uber → über、strasse → Straße。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.35 MB",
                files = listOf(ModelFile("cyime-words-de-v1.txt", RELEASE + "cyime-words-de-v1.txt", "0b72230518bd82fe1e19b28f54154b2fdf91d4513c4c87cdec700ed051b2203a", 365973L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-de-v1.txt")))))),
        ModelInfo("words-fr", "法语补全词表", "法语键盘的单词补全，约 4 万个常用词。不打重音也能补全：tres → très、francais → français。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.32 MB",
                files = listOf(ModelFile("cyime-words-fr-v1.txt", RELEASE + "cyime-words-fr-v1.txt", "5ed4378b44aecce3afba69f312bbb802f53ede4b8f8c3a941370a9a791b95a19", 339957L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-fr-v1.txt")))))),
        ModelInfo("words-it", "意大利语补全词表", "意大利语键盘的单词补全，约 4 万个常用词。不打重音也能补全：perche → perché、citta → città。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.34 MB",
                files = listOf(ModelFile("cyime-words-it-v1.txt", RELEASE + "cyime-words-it-v1.txt", "a746aaaea5d3142fe22dc940cf8f390709242bddbc7a71d4dca67124cfc1d5a2", 356137L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-it-v1.txt")))))),
        ModelInfo("words-ru", "俄语补全词表", "俄语键盘的单词补全，约 4 万个常用词。不打 ё 也能补全：еще → ещё。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.62 MB",
                files = listOf(ModelFile("cyime-words-ru-v1.txt", RELEASE + "cyime-words-ru-v1.txt", "7a818abbe5e85670b76cdac369453848c664540122cf33112365eae749728177", 654612L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-ru-v1.txt")))))),
        ModelInfo("words-ko", "韩语补全词表", "韩语键盘的单词补全，约 4 万个常用词。按键比，打到一半也能补全：안녕핫 → 안녕하세요。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.41 MB",
                files = listOf(ModelFile("cyime-words-ko-v1.txt", RELEASE + "cyime-words-ko-v1.txt", "b5150d38746139db8d8af66704d7c94ef4da4335b77d38224c9bc0be9a708a7f", 425080L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-ko-v1.txt")))))),
        ModelInfo("words-vi", "越南语补全词表", "越南语键盘的音节补全，约 6 千个常用音节。不打声调也能补全：nguoi → người、duoc → được。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.03 MB",
                files = listOf(ModelFile("cyime-words-vi-v1.txt", RELEASE + "cyime-words-vi-v1.txt", "ba0b904e941d1f60826b54a36b8b272aa866bfeec97cd1b2b836636a36b0aa22", 35000L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-vi-v1.txt")))))),
        ModelInfo("words-ms", "马来语补全词表", "马来语键盘的单词补全，约 2 万个常用词。叠词打 kanak- 就补 kanak-kanak，马来语词不够时补英文词。", ModelCategory.LANGUAGE,
            versions = listOf(ModelVersion(version = "v1", size = "0.20 MB",
                files = listOf(ModelFile("cyime-words-ms-v1.txt", RELEASE + "cyime-words-ms-v1.txt", "df3794541aa76d58bdd9bf5cd3e1534b355c6c9eb091bb63879ceb09ed510e64", 199430L,
                    mirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "cyime-words-ms-v1.txt")))))),
        // 日语转换引擎：tools/azookey/build-android.sh 编译的 libCyAzooKey.so（和 tasks-japanese.gradle.kts 登记的哈希相同），
        // 每个 ABI 一个 tar.bz2。Swift 不支持 32 位 x86，那里没有这一项（日语照旧只显示罗马字）。
        // 日语翻译器（jni/cyime_azookey）先找安装包里的，再找这里下载的 files/models/japanese-engine。
    ) + listOfNotNull(if (NativeAbi.current == "x86") null else
        ModelInfo(JAPANESE_ENGINE, "日语转换引擎", "把假名转换成汉字（azooKey）。轻量版开日语时下载，完整版已内置。", ModelCategory.LANGUAGE,
            versions = listOf(when (NativeAbi.current) {
                "armeabi-v7a" -> ModelVersion(version = "01f5b76a", size = "5.8 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-01f5b76a-armeabi-v7a.tar.bz2", sha256 = "67508e978a5f5344fd2df0f729342aa0b364b06ab765052a38ebcf55a53af4c7",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-01f5b76a-armeabi-v7a.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "01f5b76a443b22993de965aa3c4d0eeca67afb1b087451ca9b7bc585cd318f19", 15919728L)))
                "x86_64" -> ModelVersion(version = "6589da41", size = "5.6 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-6589da41-x86_64.tar.bz2", sha256 = "ca4dce56918c5b9dfaa289b7a21c8bc71adefc642e7f3b5323a9993ad4b46b6d",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-6589da41-x86_64.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "6589da4104294f49b430b1a65000b6e6a064841298bad6ef9303ebc3518287dc", 17043248L)))
                else -> ModelVersion(version = "16907c1a", size = "5.3 MB",
                    archiveUrl = RELEASE + "japanese-engine-azookey-16907c1a-arm64-v8a.tar.bz2", sha256 = "344037fa37a2cd65cc3005201bcf7e2ca23a51c039f3c7cfc1232590c16180d0",
                    archiveMirrors = listOf(DownloadMirrors.CYIME_MODELSCOPE + "japanese-engine-azookey-16907c1a-arm64-v8a.tar.bz2"),
                    files = listOf(ModelFile("libCyAzooKey.so", "", "16907c1acf748d8b0b731106fcc65c07d70f72eb04d6a5430718b39604b53b50", 15978288L)))
            })),
    )
}
