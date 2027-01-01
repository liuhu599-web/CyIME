package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Test

class NativeAbiTest {
    @Test fun processArchitectureMapsToTheAbiOfItsLibraries() {
        assertEquals("arm64-v8a", NativeAbi.of("aarch64"))
        // 64 位手机上的 32 位进程
        assertEquals("armeabi-v7a", NativeAbi.of("armv8l"))
        assertEquals("armeabi-v7a", NativeAbi.of("armv7l"))
        assertEquals("x86_64", NativeAbi.of("x86_64"))
        assertEquals("x86", NativeAbi.of("i686"))
    }

    @Test fun ocrEngineIsGoneFromTheCatalog() {
        // 拍照识字已全删：模型目录里不再有 OCR 模型/引擎条目（旧下载靠已停用清单认领删除）。
        assert(BuiltinModelCatalog.models.none {
            it.id == "ocr-engine" || it.id == "ocr-ppocr-v5"
        })
    }
}
