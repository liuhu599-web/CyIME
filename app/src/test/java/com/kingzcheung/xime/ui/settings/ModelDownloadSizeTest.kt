package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.model.BuiltinModelCatalog
import com.kingzcheung.xime.speech.SpeechModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Test

class ModelDownloadSizeTest {
    @Test fun `first-run size is written the way the model centre writes MB`() {
        // 手写模型 ochwpro 已从模型目录删掉，首装只剩 SenseVoice 一份。
        val bytes = BuiltinModelCatalog.models.first { it.id == SpeechModelCatalog.SENSEVOICE }
            .files.sumOf { it.sizeBytes }
        assertEquals("228 MB", formatModelMegabytes(bytes))
        assertEquals("0 MB", formatModelMegabytes(0))
        assertEquals("1 MB", formatModelMegabytes(524_288))
    }
}
