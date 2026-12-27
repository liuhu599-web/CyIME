package com.kingzcheung.xime.speech

import org.robolectric.annotation.Config
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.app.Application
import com.kingzcheung.xime.settings.SettingsPreferences
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 内置在线语音已删（第二十六版强制本地、入口隐藏）：只留地址/回包纯逻辑与强制本地门控，联网转写不再测。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class OnlineSpeechApiTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test fun `OpenAI 地址填到 v1 或填全都行，TokenHub 原样用`() {
        assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", OnlineSpeechApi.endpoint("https://api.groq.com/openai/v1/"))
        assertEquals("https://x.cn/v1/audio/transcriptions", OnlineSpeechApi.endpoint("https://x.cn/v1/audio/transcriptions"))
        val hub = "https://tokenhub.tencentmaas.com/v1/wand/asrproxy/sync_transcribe"
        assertEquals(hub, OnlineSpeechApi.endpoint(hub))
        assertTrue(OnlineSpeechApi.isTokenHub(hub))
        assertFalse(OnlineSpeechApi.isTokenHub("https://api.openai.com/v1"))
    }

    @Test fun `DeepSeek 语音识别：地址原样用、只传 file、读顶层 text`() {
        val url = OnlineSpeechApi.DEEPSEEK_ASR_URL
        assertEquals(url, OnlineSpeechApi.endpoint(url))
        assertEquals(url, OnlineSpeechApi.endpoint("$url/"))
        assertTrue(OnlineSpeechApi.isDeepSeekAsr(url))
        assertFalse(OnlineSpeechApi.isDeepSeekAsr("https://api.deepseek.com/v1"))
        assertNull(OnlineSpeechApi.chatFallback(url))
        val body = OnlineSpeechApi.deepSeekBody(OnlineSpeechApi.wav(ByteArray(320)))
        assertEquals(1, body.size)
        assertTrue(body.part(0).headers!!["Content-Disposition"]!!.contains("name=\"file\""))
        assertEquals("转写结果", OnlineSpeechApi.extractText(
            JSONObject("""{"request_id":"r1","text":"转写结果","duration_ms":1200}"""), 0))
        assertEquals("", OnlineSpeechApi.extractText(JSONObject("""{"request_id":"r2","text":"","duration_ms":1000}"""), 0))
    }

    @Test fun `返回里的文字：OpenAI text、腾讯 output text、句子列表`() {
        assertEquals("你好", OnlineSpeechApi.extractText(JSONObject("""{"text":"你好"}"""), 0))
        assertEquals("测试一下", OnlineSpeechApi.extractText(JSONObject("""{"status":"completed","output":{"text":"测试一下"}}"""), 0))
        assertEquals("hello world", OnlineSpeechApi.extractText(JSONObject("""{"segments":[{"text":"hello"},{"text":"world"}]}"""), 0))
        assertNull(OnlineSpeechApi.extractText(JSONObject("""{"id":1}"""), 0))
    }

    @Test fun `出错时显示接口自己的原因`() {
        assertEquals("Invalid API key", OnlineSpeechApi.serverMessage(JSONObject("""{"error":{"message":"Invalid API key"}}"""), ""))
        assertEquals("参数错误", OnlineSpeechApi.serverMessage(JSONObject("""{"Response":{"Error":{"Message":"参数错误"}}}"""), ""))
        assertNull(OnlineSpeechApi.serverMessage(null, "<html>502</html>"))
    }

    @Test fun `在线语音已删：不搬插件密钥，旧存值也不能选回在线`() {
        app.getSharedPreferences("online_speech_api", 0).edit().clear().commit()
        app.getSharedPreferences("plugin_cfg_com.kingzcheung.xime.plugin.online_asr", 0).edit()
            .putString("apiKey", "sk-test").putString("baseUrl", "https://api.siliconflow.cn/v1")
            .putString("model", "FunAudioLLM/SenseVoiceSmall").commit()
        SettingsPreferences.setSttOnlinePluginId(app, "com.kingzcheung.xime.plugin.online_asr")
        SettingsPreferences.setSttUseLocal(app, false)

        OnlineSpeechApi.migrateFromPlugin(app)

        // 不搬密钥、不改选内置；强制本地，旧存值读不回来。
        assertEquals("", OnlineSpeechApi.config(app).apiKey)
        assertFalse(OnlineSpeechApi.isSelected(app))
        assertFalse(OnlineSpeechApi.isActive(app))
        assertTrue(SettingsPreferences.isSttUseLocal(app))
        assertEquals("", SettingsPreferences.getSttOnlinePluginId(app))
    }

    @Test fun `联网开关关着时转写直接拒绝、不发请求`() {
        SettingsPreferences.setNetworkEnabled(app, false)
        // 明文直写配置（无 enc: 前缀按明文读；测试环境没有 Android 密钥库，不能走 save 加密）。
        app.getSharedPreferences("online_speech_api", 0).edit().clear()
            .putString("base_url", "http://127.0.0.1:9/v1")
            .putString("api_key", "sk-test").putString("model", "whisper-1").commit()
        val result = OnlineSpeechApi.transcribe(app, ByteArray(3200), com.kingzcheung.xime.settings.InputLanguage.CHINESE)
        assertEquals("联网开关关着，先打开联网开关", result.exceptionOrNull()?.message)
    }

    @Test fun `小米 MiMo、qwen3-asr 走对话接口，其他照旧`() {
        assertEquals("https://api.xiaomimimo.com/v1/chat/completions", OnlineSpeechApi.endpoint("https://api.xiaomimimo.com/v1", "mimo-v2.5-asr"))
        assertEquals("https://x.cn/compatible-mode/v1/chat/completions", OnlineSpeechApi.endpoint("https://x.cn/compatible-mode/v1/", "qwen3-asr-flash"))
        assertEquals("https://x.cn/v1/chat/completions", OnlineSpeechApi.endpoint("https://x.cn/v1/chat/completions", "whatever"))
        // 硅基流动的 TeleSpeechASR 名字里有 ASR，但走的是 /audio/transcriptions
        assertEquals("https://api.siliconflow.cn/v1/audio/transcriptions", OnlineSpeechApi.endpoint("https://api.siliconflow.cn/v1", "TeleAI/TeleSpeechASR"))
        assertEquals("https://api.groq.com/openai/v1/audio/transcriptions", OnlineSpeechApi.endpoint("https://api.groq.com/openai/v1", "whisper-large-v3-turbo"))
    }

    @Test fun `对话接口的请求体和回包`() {
        val body = OnlineSpeechApi.chatAudioBody("mimo-v2.5-asr", byteArrayOf(1, 2, 3), com.kingzcheung.xime.settings.InputLanguage.CHINESE)
        assertEquals("mimo-v2.5-asr", body.getString("model"))
        val part = body.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(0)
        assertEquals("input_audio", part.getString("type"))
        assertEquals("data:audio/wav;base64,AQID", part.getJSONObject("input_audio").getString("data"))
        assertEquals("wav", part.getJSONObject("input_audio").getString("format"))
        assertEquals("zh", body.getJSONObject("asr_options").getString("language"))
        assertFalse(OnlineSpeechApi.chatAudioBody("m", byteArrayOf(), com.kingzcheung.xime.settings.InputLanguage.JAPANESE).has("asr_options"))

        assertEquals("你好", OnlineSpeechApi.chatText(JSONObject("""{"choices":[{"message":{"role":"assistant","content":"你好"}}]}""")))
        assertEquals("ab", OnlineSpeechApi.chatText(JSONObject("""{"choices":[{"message":{"content":[{"type":"text","text":"a"},{"type":"text","text":"b"}]}}]}""")))
        assertEquals("", OnlineSpeechApi.chatText(JSONObject("""{"choices":[{"message":{"content":null}}]}""")))
        assertNull(OnlineSpeechApi.chatText(JSONObject("""{"text":"x"}""")))
    }

    @Test fun `地址栏连着说明文字粘进来：只取网址；密钥、模型去掉换行空格`() {
        assertEquals("https://api.groq.com/openai/v1",
            OnlineSpeechApi.cleanUrl("https://api.groq.com/openai/v1\n• API 密钥: 粘贴刚复制的 key\n• 模型: whisper-large-v3"))
        assertEquals("https://api.siliconflow.cn/v1", OnlineSpeechApi.cleanUrl("  地址：https://api.siliconflow.cn/v1，模型 FunAudioLLM/SenseVoiceSmall"))
        assertEquals("wss://openspeech.bytedance.com/api/v3/sauc/bigmodel", OnlineSpeechApi.cleanUrl("wss://openspeech.bytedance.com/api/v3/sauc/bigmodel "))
        assertEquals("https://api.xiaomimimo.com/v1", OnlineSpeechApi.cleanUrl("https://api.xiaomimimo.com/v1"))
        assertEquals("abc", OnlineSpeechApi.cleanUrl(" abc "))
        assertEquals("gsk_abc", OnlineSpeechApi.cleanToken(" gsk_a\u200Bb c\n"))
    }

    @Test fun `本地补识别录音缓冲有 10 分钟上限且按原始字节块送检`() {
        assertEquals(10 * 60 * 16_000 * 2, BoundedFallbackPcmBuffer.MAX_BYTES)
        val buf = BoundedFallbackPcmBuffer(maxBytes = 10)
        buf.append(byteArrayOf(1, 2, 3, 4))
        buf.append(byteArrayOf(5, 6, 7, 8))
        buf.append(byteArrayOf(9, 10, 11, 12))
        assertEquals(10, buf.size())
        val taken = buf.takeAndReset()
        assertEquals(0, buf.size())
        assertTrue(taken.contentEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)))

        val chunks = mutableListOf<ByteArray>()
        feedPcmInChunks(taken, chunkBytes = 4) { chunks += it }
        assertEquals(3, chunks.size)
        assertTrue(chunks[0].contentEquals(byteArrayOf(1, 2, 3, 4)))
        assertTrue(chunks[1].contentEquals(byteArrayOf(5, 6, 7, 8)))
        assertTrue(chunks[2].contentEquals(byteArrayOf(9, 10)))
    }
}
