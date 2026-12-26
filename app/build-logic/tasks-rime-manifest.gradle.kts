import java.security.MessageDigest

val manifestOutput = layout.buildDirectory.dir("generated/rime-manifest")
val roots = listOf(
    "rime_ice" to layout.buildDirectory.dir("generated/chinese-assets/rime_ice").get().asFile,
    "rime_chinese" to file("src/main/assets/rime_chinese"),
    "rime_chinese" to layout.buildDirectory.dir("generated/stroke-assets/rime_chinese").get().asFile,
    "rime_chinese" to layout.buildDirectory.dir("generated/cangjie-assets/rime_chinese").get().asFile,
    "rime_japanese" to file("src/main/assets/rime_japanese"),
    "rime_letters" to file("src/main/assets/rime_letters"),
)
// The elder package leaves the Japanese and the letter-language (Spanish, German…) assets out of the APK, so out of the manifest too.
// 与 build.gradle.kts 第26版瘦身 ignoreAssetsPatterns 同一份名单，改一处必须改另一处。
val SLIMMED_OUT = setOf(
    "wubi86.dict.yaml", "wubi86.schema.yaml", "wubi86_extra.dict.yaml",
    "wubi86_pinyin.schema.yaml", "wubi86_trad.schema.yaml", "wubi86_trad_pinyin.schema.yaml",
    "wubi86_user.dict.yaml", "wubi98.dict.yaml", "wubi98.schema.yaml",
    "pinyin_simp_ext.dict.yaml", "pinyin_simp.schema.yaml",
    "squirrel.custom.yaml", "trime.custom.yaml",
)
val elder = providers.gradleProperty("elderEdition").orNull == "true"
val prepareRimeManifest by tasks.registering {
    dependsOn("prepareChineseDictionaries", "prepareStrokeDictionary", "prepareCangjieDictionary", "prepareJapaneseDictionaries")
    inputs.property("elder", elder)
    inputs.files(roots.map { it.second })
    outputs.dir(manifestOutput)
    doLast {
        val entries = sortedMapOf<String, String>()
        for ((assetRoot, root) in roots) if (!(elder && assetRoot in setOf("rime_japanese", "rime_letters"))) root.walkTopDown().filter { it.isFile }.forEach { source ->
            val relative = source.relativeTo(root).invariantSeparatorsPath
            // 长句重排已停用，两种包都不带这个模型（与 build.gradle.kts 的资源忽略规则一致）。
            if (assetRoot == "rime_chinese" && relative == "t9_sentence.onnx") return@forEach
            // 第38版首装修复：第26版瘦身在 build.gradle.kts 用 ignoreAssetsPatterns 剔除了五笔等文件，
            // 但清单生成没同步排除，首装逐项打开缺失文件无限重试。清单必须与进包资产一致，只留全拼/小鹤。
            if (assetRoot == "rime_chinese" && relative in SLIMMED_OUT) return@forEach
            if (relative.endsWith(".md") || relative.startsWith("LICENSE") || relative.endsWith(".custom.yaml")) return@forEach
            // Optional layouts are installed only when missing; a user's edited schema stays theirs.
            if (assetRoot == "rime_ice" && relative in setOf("pinyin_qwjrtk.schema.yaml", "pinyin_cyletix10.schema.yaml", "pinyin_colemak.schema.yaml", "pinyin_typewise.schema.yaml")) return@forEach
            val target = if (assetRoot == "rime_japanese" && relative.endsWith(".lua")) "lua/$relative" else relative
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            entries[target] = "$hash\t${source.length()}\t$assetRoot/$relative\t$target"
        }
        // 构建门禁（第38版）：清单每项的源文件必须真实存在、大小与哈希与清单一致，
        // 且不得包含被瘦身剔除、不会进 APK 的文件；缺一构建失败，不再把问题留到首装。
        val problems = mutableListOf<String>()
        for ((target, line) in entries) {
            val cols = line.split("\t")
            val assetPath = cols.getOrNull(2).orEmpty()
            val fileName = assetPath.substringAfterLast('/')
            if (fileName in SLIMMED_OUT) problems += "$assetPath 被瘦身剔除却进了清单"
            val root = roots.firstOrNull { (name, _) -> assetPath.startsWith("$name/") }?.second
            val source = root?.let { java.io.File(it, assetPath.removePrefix(assetPath.substringBefore('/') + "/")) }
            // 同名根有多个（生成目录与源码目录），逐个找存在的那个核对
            val candidates = roots.filter { (name, _) -> assetPath.startsWith("$name/") }
                .map { (_, dir) -> java.io.File(dir, assetPath.substringAfter('/')) }
                .filter { it.isFile }
            if (candidates.isEmpty()) { problems += "$assetPath 源文件不存在"; continue }
            val ok = candidates.any { f ->
                if (f.length().toString() != cols.getOrNull(1)) false else {
                    val d = MessageDigest.getInstance("SHA-256")
                    f.inputStream().use { input -> val b = ByteArray(65536); while (true) { val n = input.read(b); if (n < 0) break; d.update(b, 0, n) } }
                    d.digest().joinToString("") { "%02x".format(it) } == cols.getOrNull(0)
                }
            }
            if (!ok) problems += "$assetPath 大小或哈希与清单不一致"
        }
        if (problems.isNotEmpty()) throw GradleException(
            "rime-bundled-manifest 门禁失败（${problems.size} 项），清单与进包资产不一致：\n" + problems.joinToString("\n"))
        val output = manifestOutput.get().asFile.apply { mkdirs() }
        File(output, "rime-bundled-manifest.tsv").writeText(entries.values.joinToString("\n", postfix = "\n"))
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(prepareRimeManifest) }
