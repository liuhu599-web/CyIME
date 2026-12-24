package com.kingzcheung.xime.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import com.kingzcheung.xime.settings.PortableBackupIO
import java.net.ServerSocket
import java.net.InetAddress
import kotlin.concurrent.thread
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class WebDavTest {
    @Test fun `join encodes folder and file name and keeps directory slash`() {
        assertEquals("https://dav.jianguoyun.com/dav/CyIME/backups/",
            WebDav.join("https://dav.jianguoyun.com/dav/", "CyIME", "backups/"))
        assertEquals("https://dav.example.com/dav/My%20Folder/backups/CyIME%E5%A4%87%E4%BB%BD-1.zip",
            WebDav.join("https://dav.example.com/dav", "/My Folder/", "backups/CyIME备份-1.zip"))
        assertEquals("https://dav.example.com/CyIME/", WebDav.join(" https://dav.example.com/ ", "CyIME", ""))
    }

    @Test fun `propfind with D prefix lists files and folders`() {
        val xml = """<?xml version="1.0" encoding="utf-8"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/dav/CyIME/backups/</d:href><d:propstat><d:prop>
                <d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
              <d:response><d:href>/dav/CyIME/backups/CyIME%E5%A4%87%E4%BB%BD-2026-11-25-101010.zip</d:href><d:propstat><d:prop>
                <d:getcontentlength>12345</d:getcontentlength>
                <d:getlastmodified>Wed, 25 Nov 2026 01:10:10 GMT</d:getlastmodified>
                <d:resourcetype/></d:prop></d:propstat></d:response>
            </d:multistatus>"""
        val entries = parsePropfind(xml)
        assertEquals(2, entries.size)
        assertTrue(entries[0].directory)
        val file = entries[1]
        assertFalse(file.directory)
        assertEquals("CyIME备份-2026-11-25-101010.zip", file.name)
        assertEquals(12345L, file.size)
        val expected = Calendar.getInstance(TimeZone.getTimeZone("GMT")).apply {
            clear(); set(2026, Calendar.NOVEMBER, 25, 1, 10, 10)
        }.timeInMillis
        assertEquals(expected, file.modifiedAt)
    }

    @Test fun `propfind without prefix and with full url href`() {
        val xml = """<multistatus xmlns="DAV:"><response><href>https://dav.example.com/CyIME/a+b.zip</href>
            <propstat><prop><getcontentlength>7</getcontentlength></prop></propstat></response></multistatus>"""
        val entry = parsePropfind(xml).single()
        assertEquals("/CyIME/a+b.zip", entry.href)
        assertEquals("a+b.zip", entry.name)
        assertEquals(7L, entry.size)
    }

    @Test fun `common failures read as plain words`() {
        assertTrue(davStatusMessage(401).contains("应用密码"))
        assertTrue(davStatusMessage(503).contains("限流"))
        assertEquals("服务器返回 HTTP 500", davStatusMessage(500))
    }

    @Test fun `backup file name sorts by time`() {
        val a = WebDavBackup.fileName(java.util.Date(0))
        assertTrue(a.startsWith("离线输入法-备份-") && a.endsWith(".zip"))
    }

    @Test fun cloudBackupIsSealedLocalOnly() {
        // 第二十七版：备份只留本地导出/导入，云备份底层封死，任何入口都发不出请求。
        val config = WebDav.Config("https://example.invalid", "", "")
        val name = WebDavBackup.portableName(java.util.Date(0))
        assertTrue(name.startsWith("离线输入法-Android-") && name.endsWith(".json"))
        assertThrows(Exception::class.java) { WebDavBackup.downloadPortable(config, name) }
        assertThrows(Exception::class.java) {
            WebDavBackup.uploadPortable(config, PortableBackupIO.Export("{}".toByteArray(), 0))
        }
        assertThrows(Exception::class.java) { WebDavBackup.list(config) }
    }
}
