// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorMessagesTest {
    @Test fun chineseMessagesPassThroughUnchanged() {
        assertEquals("请先选中一个片段。", ErrorMessages.zh("请先选中一个片段。"))
    }

    @Test fun translatesCommonEngineErrors() {
        assertTrue(ErrorMessages.zh("clip overlaps existing item", "refused").contains("重叠"))
        assertTrue(ErrorMessages.zh("No space left on device", "failed").contains("存储空间不足"))
        assertTrue(ErrorMessages.zh("Out of memory during decode", "failed").contains("内存不足"))
        assertTrue(ErrorMessages.zh("another export is already running", "busy").contains("正在运行"))
        assertTrue(ErrorMessages.zh("a template named \"口播\" already exists", "failed").contains("已存在"))
    }

    @Test fun fallsBackByErrorCodeWhenUnknownEnglish() {
        assertEquals("工程尚未打开，请返回首页重试。", ErrorMessages.zh("session missing", "notOpen"))
        assertEquals("操作已取消。", ErrorMessages.zh("user aborted", "cancelled"))
    }

    @Test fun translatesEnglishErrorsContainingUnquotedChinesePaths() {
        val msg = ErrorMessages.zh("/storage/emulated/0/下载/素材.mp4: No such file or directory", "failed")
        assertTrue(msg.contains("找不到对应文件"))
        val filterMsg = ErrorMessages.zh("failed to connect filter graph", "failed")
        assertTrue(!filterMsg.contains("网络"))
    }
}
