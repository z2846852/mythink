package com.z2846852.mysoul

import java.util.Locale

internal enum class IngestPerfStage(val label: String) {
    SCAN("手机盘点"), HASH("手机指纹计算"), DB("手机数据库"),
    PREFLIGHT("批量指纹比对"), OFFER("单项登记/比对"), CHUNK("分块上传请求"),
    COMPLETE("完成校验请求"), CONTROL("连接/控制请求"),
    WINDOW("Window 处理总耗时"), BODY("Window 接收请求体"), LOCK("Window 等锁"),
    VERIFY("Window 文件读取/哈希"), WRITE("Window 数据写入/flush"),
    FSYNC("Window fsync"), SQLITE("Window SQLite 调用/提交"), EXTRA("客户端与往返剩余耗时（估计）")
}

internal enum class IngestPerfCounter { HASHED, HASH_BYTES, ACK_BYTES, DONE, DUPLICATE, COMPARED, DEFERRED, REQUESTS, ERRORS, SERVER_SAMPLES, FSYNCS }

internal data class IngestPerfStat(val count: Long, val ns: Long, val maxNs: Long)

internal data class AlbumIngestPerfSnapshot(
    val seconds: Double, val stages: List<IngestPerfStat>, val counters: List<Long>,
    val active: List<Pair<IngestPerfStage, Long>>, val indexState: String?, val indexRows: Long?
) {
    private fun counter(c: IngestPerfCounter) = counters[c.ordinal]
    private fun num(n: Double) = String.format(Locale.ROOT, "%.2f", n)
    fun text(): String = buildString {
        val secs = seconds.coerceAtLeast(1.0)
        append("最近 ").append(num(seconds)).append(" 秒 · 本次运行内存统计\n")
        append("确认传输 ").append(num(counter(IngestPerfCounter.ACK_BYTES) / 1048576.0 / secs)).append(" MiB/s")
        append(" · 处理 ").append(num(counter(IngestPerfCounter.DONE) / secs)).append(" 项/s\n")
        append("指纹新算 ").append(counter(IngestPerfCounter.HASHED)).append(" 项 / ")
            .append(num(counter(IngestPerfCounter.HASH_BYTES) / 1048576.0)).append(" MiB\n")
        append("批量比对已回应 ").append(counter(IngestPerfCounter.COMPARED)).append(" 项 · 延后 ")
            .append(counter(IngestPerfCounter.DEFERRED)).append(" 项 · 去重确认 ")
            .append(counter(IngestPerfCounter.DUPLICATE)).append(" 项\n")
        append("HTTPS 请求 ").append(counter(IngestPerfCounter.REQUESTS)).append(" 次 · 失败 ")
            .append(counter(IngestPerfCounter.ERRORS)).append(" 次\n")
        append("电脑指纹索引：").append(when (indexState) {
            "snapshot" -> indexRows?.let { "$it 条原始图片指纹缓存记录（不等于全部有效文件）" } ?: "快照已识别，条数未知"
            "inventory" -> "接收端本机盘点索引"
            "unavailable" -> "配置的图片快照不可用"
            else -> "未取得索引诊断（旧版 Window 或尚未连接）"
        })
        if (active.isNotEmpty()) {
            append("\n\n正在执行\n")
            for ((stage, ns) in active) append(stage.label).append(" ").append(num(ns / 1e9)).append(" s\n")
        }
        append("\n\n阶段耗时（最近窗口内完成的操作；并行可重叠）")
        for (stage in IngestPerfStage.values().take(8)) {
            val v = stages[stage.ordinal]
            if (v.count > 0) append("\n").append(stage.label).append(" · ").append(num(v.ns / 1e9))
                .append(" s / ").append(v.count).append(" 次，最长 ").append(num(v.maxNs / 1e6)).append(" ms")
        }
        if (counter(IngestPerfCounter.SERVER_SAMPLES) == 0L) {
            append("\n\nWindow 细分耗时：最近未收到数据（接收端未更新、无成功请求或离线）")
        } else {
            append("\n\nWindow 细分 · ").append(counter(IngestPerfCounter.SERVER_SAMPLES)).append(" 次成功请求")
            for (stage in IngestPerfStage.values().drop(8)) {
                val v = stages[stage.ordinal]
                append("\n").append(stage.label).append(" · ").append(num(v.ns / 1e9)).append(" s")
            }
            append("\nfsync ").append(counter(IngestPerfCounter.FSYNCS)).append(" 次")
            append("\n接收请求体包含网络等待；SQLite 只统计语句调用/事务，非完整查询遍历。")
        }
        append("\n\n不含文件名、路径、证书、凭据；不写磁盘。")
    }
}

/** Bounded 30-second ring, safe across a fingerprint worker and the sender. */
internal class AlbumIngestPerf(private val clock: () -> Long = System::nanoTime) {
    internal class Ticket(val stage: IngestPerfStage, val start: Long)
    private class Bucket(val second: Long) {
        val count = LongArray(IngestPerfStage.values().size)
        val ns = LongArray(count.size)
        val max = LongArray(count.size)
        val counters = LongArray(IngestPerfCounter.values().size)
        fun stage(s: IngestPerfStage, duration: Long) {
            val i = s.ordinal
            count[i]++; ns[i] += duration; max[i] = maxOf(max[i], duration)
        }
    }
    private val started = clock()
    private val buckets = arrayOfNulls<Bucket>(30)
    private val active = mutableSetOf<Ticket>()
    private var previousOffset: Long? = null
    private var indexState: String? = null
    private var indexRows: Long? = null

    private fun bucket(now: Long): Bucket {
        val second = (now - started).coerceAtLeast(0) / 1_000_000_000L
        val pos = (second % buckets.size).toInt()
        return buckets[pos]?.takeIf { it.second == second } ?: Bucket(second).also { buckets[pos] = it }
    }

    @Synchronized fun begin(stage: IngestPerfStage) = Ticket(stage, clock()).also { active.add(it) }

    @Synchronized fun end(ticket: Ticket): Long {
        if (!active.remove(ticket)) return 0
        val now = clock()
        val elapsed = (now - ticket.start).coerceAtLeast(0)
        bucket(now).stage(ticket.stage, elapsed)
        return elapsed
    }

    fun <T> measure(stage: IngestPerfStage, action: () -> T): T {
        val ticket = begin(stage)
        return try { action() } finally { end(ticket) }
    }

    @Synchronized fun add(counter: IngestPerfCounter, amount: Long = 1L) {
        if (amount >= 0) bucket(clock()).counters[counter.ordinal] += amount
    }

    @Synchronized fun beginItem() { previousOffset = null }
    @Synchronized fun ack(offset: Long) {
        val prior = previousOffset
        previousOffset = offset
        if (prior != null && offset > prior) add(IngestPerfCounter.ACK_BYTES, offset - prior)
    }

    @Synchronized fun index(state: String?, rows: Long?) {
        indexState = state?.takeIf { it in setOf("snapshot", "inventory", "unavailable") }
        indexRows = rows?.takeIf { it >= 0 }
    }

    @Synchronized fun requestEnd(ticket: Ticket, ok: Boolean, serverUs: Map<IngestPerfStage, Long>?, fsyncs: Long) {
        val elapsed = end(ticket)
        val now = clock()
        val b = bucket(now)
        b.counters[IngestPerfCounter.REQUESTS.ordinal]++
        if (!ok) b.counters[IngestPerfCounter.ERRORS.ordinal]++
        if (!ok || serverUs == null || IngestPerfStage.WINDOW !in serverUs) return
        b.counters[IngestPerfCounter.SERVER_SAMPLES.ordinal]++
        b.counters[IngestPerfCounter.FSYNCS.ordinal] += fsyncs.coerceIn(0, 1_000_000)
        for ((stage, us) in serverUs) if (us in 0..1_800_000_000L) b.stage(stage, us * 1000)
        val server = serverUs[IngestPerfStage.WINDOW] ?: 0
        b.stage(IngestPerfStage.EXTRA, (elapsed - server * 1000).coerceAtLeast(0))
    }

    @Synchronized fun snapshot(): AlbumIngestPerfSnapshot {
        val now = clock()
        val elapsed = (now - started).coerceAtLeast(0)
        val second = elapsed / 1_000_000_000L
        val recent = buckets.filterNotNull().filter { it.second in (second - 29)..second }
        val stages = IngestPerfStage.values().map { s ->
            val i = s.ordinal
            IngestPerfStat(recent.sumOf { it.count[i] }, recent.sumOf { it.ns[i] }, recent.maxOfOrNull { it.max[i] } ?: 0)
        }
        return AlbumIngestPerfSnapshot(minOf(elapsed / 1e9, 30.0), stages,
            IngestPerfCounter.values().map { c -> recent.sumOf { it.counters[c.ordinal] } },
            active.map { it.stage to (now - it.start).coerceAtLeast(0) }, indexState, indexRows)
    }
}
