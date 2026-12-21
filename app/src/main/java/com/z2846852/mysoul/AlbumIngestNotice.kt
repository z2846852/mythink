package com.z2846852.mysoul

import java.text.NumberFormat

internal data class IngestNoticeCounts(val found: Int = 0, val copied: Int = 0,
                                       val duplicates: Int = 0, val failed: Int = 0) {
    val synced get() = copied + duplicates
}

internal data class IngestNotice(
    val scanned: Boolean = false,
    val photos: IngestNoticeCounts = IngestNoticeCounts(),
    val videos: IngestNoticeCounts = IngestNoticeCounts(),
    val state: String = "queued",
    val reason: String = "",
    val bytesPerSecond: Long = 0
) {
    val ongoing get() = state in setOf("queued", "scanning", "connecting", "running", "waiting")
    val total get() = photos.found + videos.found
    val synced get() = photos.synced + videos.synced

    fun content(locale: java.util.Locale = java.util.Locale.getDefault()): IngestNoticeText {
        val format = NumberFormat.getIntegerInstance(locale)
        fun n(value: Int) = format.format(value)
        val mode = when (state) {
            "queued" -> "等待后台启动"
            "connecting" -> "正在连接电脑、登记批次"
            "scanning" -> "正在扫描已授权的相册"
            "waiting" -> "等待重试"
            "paused" -> "已暂停"
            "blocked" -> "等待处理"
            "finished" -> "备份结束"
            else -> ""
        }
        val status = if (reason.isEmpty()) mode else mode + "：" + ingestError(reason)
        if (!scanned) {
            val title = if (mode.isEmpty()) "手机相册备份" else mode
            val found = "本轮已发现 " + n(photos.found) + " 张照片 · " + n(videos.found) + " 段视频"
            val scope = "仅计已授权且已扫描到的内容，扫描完才确定本轮总数"
            return IngestNoticeText(title, found, listOf(found, status, scope).filter { it.isNotEmpty() }.joinToString("\n"))
        }
        val videoOnly = photos.found == 0 && videos.found > 0
        val chosen = if (videoOnly) videos else photos
        val kind = if (videoOnly) "视频" else "照片"
        val title = "$kind " + n(chosen.synced) + "/" + n(chosen.found) + " 已同步"
        fun breakdown(count: IngestNoticeCounts) = "新复制 " + n(count.copied) + " · 重复已核对 " + n(count.duplicates)
        fun line(name: String, count: IngestNoticeCounts) =
            "$name " + n(count.synced) + "/" + n(count.found) + " 已同步（" + breakdown(count) + "）"
        val collapsed = (if (mode.isNotEmpty()) "$mode · " else "") + breakdown(chosen)
        val failures = photos.failed + videos.failed
        val failLine = if (failures == 0) "" else
            "未同步失败：" + n(photos.failed) + " 张照片 · " + n(videos.failed) + " 段视频"
        return IngestNoticeText(title, collapsed,
            listOf(line("本轮照片", photos), line("本轮视频", videos), failLine, status)
                .filter { it.isNotEmpty() }.joinToString("\n"))
    }

    companion object {
        fun batch(batch: IngestBatch) = IngestNotice(batch.scanned, batch.photos, batch.videos, batch.state, batch.reason)
    }
}

internal data class IngestNoticeText(val title: String, val collapsed: String, val expanded: String)

// Kept for historical backup diagnostic text and fixture validation.
internal fun ingestState(state: String, error: String) = when (state) {
    "queued" -> "已保存备份任务，等待后台启动"
    "connecting" -> "正在连接电脑、登记备份批次并核对接收端"
    "scanning" -> "正在盘点已授权的照片和视频"
    "running" -> "正在备份，可以锁屏"
    "paused" -> "已暂停，已确认的内容不会重传"
    "waiting" -> ingestError(error) + "，正在后台重试"
    "blocked" -> ingestError(error) + "。进度保留，可继续"
    "finished" -> "本轮已处理完，盘点 TXT 已保存到电脑"
    else -> "尚未开始"
}

internal fun ingestError(code: String) = when (code) {
    "OLD_RECEIVER" -> "Windows 相册需要更新，当前版本不支持断点续传"
    "INGEST_DISABLED" -> "请在 Windows 相册开启手机备份并选择主相册目录"
    "INDEX_BUILDING" -> "电脑正在盘点已有素材"
    "LIBRARY_UNAVAILABLE" -> "Windows 主相册或存储盘暂不可用"
    "INGEST_RESTARTING" -> "Windows 正在重启，已确认的断点保留"
    "AUTO_REVOKED" -> "自动续传授权已关闭或照片权限已变更"
    "AUTH_FAILED" -> "电脑没有接受当前配对，请检查 Windows 端授权"
    "PIN_ERROR" -> "Windows 证书没有通过核对，未发送照片"
    "PAIR_CHANGED" -> "当前配对不是本批次的目标电脑"
    "WIFI_REQUIRED" -> "未检测到可用的物理 Wi-Fi，请连上与电脑相同的 Wi-Fi"
    "PC_OFF_WIFI" -> "电脑地址不在当前 Wi-Fi 局域网，可回电脑相册重新连接"
    "WIFI_ROUTE_DENIED" -> "系统拒绝局域网直连，请检查当前 Wi-Fi 或 VPN 的局域网权限"
    "MEDIA_PERMISSION" -> "照片或视频授权失效"
    "ORIGINAL_PERMISSION" -> "需要允许读取照片原始元数据，才能原样复制"
    "PHONE_NO_SPACE" -> "手机存储空间不足，无法保存进度"
    "NO_SPACE" -> "Windows 剩余空间不足"
    "SYSTEM_WAIT" -> "安卓暂缓了后台任务，会在条件允许时继续"
    "SCHEDULE_FAILED" -> "安卓拒绝启动备份服务和后台任务，请在本页继续"
    "SERVICE_NOT_STARTED" -> "安卓未能启动前台备份服务，请在本页继续"
    "SERVICE_TIME_LIMIT" -> "安卓后台传输已达系统时限，回本页继续"
    "TEMP_BACKUP_LIMIT" -> "临时传输已到 10 分钟，已保存断点；长时备份未接管时可继续"
    "INDEX_FAILED" -> "电脑盘点失败，正在重试"
    "SCAN_FAILED" -> "安卓未返回相册清单"
    "PROTOCOL_MISMATCH" -> "手机与电脑的同步协议不一致"
    "UNSUPPORTED_FORMAT", "INVALID_MEDIA" -> "文件格式或名称不支持"
    "FILE_TOO_LARGE" -> "文件超过单个备份上限"
    "EMPTY_FILE" -> "文件内容为空"
    "READ_FAILED" -> "读取失败"
    "SOURCE_GONE" -> "文件已移动或不可读"
    "SOURCE_FOLDER_CHANGED" -> "视频文件夹已变化或不可确认，本批未上传"
    "SOURCE_CHANGED" -> "文件在同步期间发生变化，下次新建批次再试"
    "FILE_DIGEST_MISMATCH", "CHUNK_DIGEST_MISMATCH" -> "完整性校验失败"
    "OFFSET_MISMATCH" -> "正在重新核对断点"
    "LOCAL_ERROR" -> "手机无法继续读取或保存同步进度"
    else -> "暂时连不到 Windows 相册"
}
