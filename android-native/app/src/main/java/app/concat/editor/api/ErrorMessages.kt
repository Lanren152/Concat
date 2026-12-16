// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Concat contributors

package app.concat.editor.api

/**
 * S-01: Translates raw English engine / IO error messages into concise,
 * actionable Chinese messages for Toast, dialogs, and screen-reader output.
 * Already-Chinese messages pass through unchanged.
 */
object ErrorMessages {
    private val HAS_CJK = Regex("[\\u4E00-\\u9FFF]")
    private val QUOTED = Regex("\"[^\"]*\"|'[^']*'|「[^」]*」|“[^”]*”")
    private val FILE_PATH = Regex("(?:[A-Za-z]:\\\\|/)[^\\s:;,()\"']+")

    fun zh(raw: String?, code: String = "", fallback: String = "操作未成功，请重试。"): String {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return fromCode(code, fallback)
        // P1-1: Strip quoted names AND bare file paths before checking if the
        // message is already Chinese, so English IO errors containing Chinese
        // folder/file names (e.g. `/storage/emulated/0/下载/a.mp4: No such file`)
        // still get translated cleanly.
        val stripped = FILE_PATH.replace(QUOTED.replace(text, ""), "")
        if (HAS_CJK.containsMatchIn(stripped)) return text

        val low = text.lowercase()
        return when {
            code == "cancelled" || "cancelled" in low || "canceled" in low ->
                "操作已取消。"
            code == "busy" || "already running" in low || "another export" in low ->
                "已有任务正在运行，请等待完成或先取消。"
            "out of memory" in low || "memory allocation" in low || "enomem" in low ->
                "手机内存不足，请关闭其他应用后重试。"
            "no space left" in low || "enospc" in low || "disk full" in low ->
                "手机存储空间不足，请清理空间后重试。"
            "permission denied" in low || "eacces" in low ->
                "没有文件访问权限，请检查系统存储授权。"
            "no such file" in low || "enoent" in low || "does not exist" in low || "not found on disk" in low ->
                "找不到对应文件，原素材可能已被移动或删除。"
            "overlap" in low || "collides" in low || "occupied" in low ->
                "片段时间重叠，请先腾出空位或放到其他轨道。"
            "already exists" in low ->
                "同名项目或模板已存在，请换一个名称。"
            "slot" in low && "need" in low ->
                "模板还有空槽位未填充素材。"
            "not open" in low || code == "notOpen" ->
                "工程尚未打开，请返回首页重试。"
            "open in" in low && ("window" in low || "process" in low) ->
                "该工程正在被其他会话占用，请先关闭后再打开。"
            "not found" in low || code == "notFound" ->
                "找不到对应项目、片段或任务。"
            "network" in low || "timed out" in low || "timeout" in low || "could not download" in low ||
                "connection refused" in low || "connection reset" in low || "unable to resolve host" in low ||
                "dns" in low || "ssl" in low ->
                "网络连接异常，请检查网络后重试。"
            "no audio" in low || "no sound" in low ->
                "该素材没有可用的音频轨道。"
            "no video" in low || "no picture" in low ->
                "该素材没有可用的画面轨道。"
            "codec" in low || "decoder" in low || "encoder" in low || "unsupported" in low ->
                "当前素材编码不受支持或编码器初始化失败，请尝试切换编码格式。"
            "cutout" in low && "nothing to analyse" in low ->
                "这个片段没有可分析的画面。"
            "caption" in low && ("empty" in low || "no cue" in low || "no subtitle" in low) ->
                "没有找到可导入或导出的字幕内容。"
            "too short" in low || "minimum" in low || "duration" in low && "zero" in low ->
                "片段时长过短，无法继续缩短。"
            "outside" in low || "out of range" in low || "bounds" in low ->
                "位置超出有效时间范围，请调整后重试。"
            code == "invalid" || "did not read" in low ->
                "参数格式无效，请检查输入后重试。"
            code == "refused" ->
                "当前状态不允许这项操作。"
            else -> fromCode(code, fallback)
        }
    }

    private fun fromCode(code: String, fallback: String): String = when (code) {
        "cancelled" -> "操作已取消。"
        "busy" -> "已有任务正在运行，请稍后再试。"
        "notOpen" -> "工程尚未打开，请返回首页重试。"
        "notFound" -> "找不到对应对象。"
        "invalid" -> "参数无效，请检查后重试。"
        "refused" -> "当前状态不允许这项操作。"
        else -> fallback
    }
}
