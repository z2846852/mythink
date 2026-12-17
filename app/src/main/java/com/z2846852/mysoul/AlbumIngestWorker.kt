package com.z2846852.mysoul

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.PersistableBundle
import android.os.SystemClock
import java.io.IOException
import java.io.InterruptedIOException
import java.security.cert.CertificateException
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

private const val JOB_ID = 0x5750
private const val CHANNEL = "phone_album_ingest_v1"
private const val BATCH = "batch"
private const val RETRY_BUDGET = 30L * 60_000

internal object IngestRuntime {
    private val active = AtomicReference<IngestRunner?>()
    private val serial = ReentrantLock()
    fun pair(context: Context) = AlbumPair.decode(context.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
        .getString("pair", null))
    fun scheduled(c: Context): Boolean = active.get()?.stopped == false ||
        (Build.VERSION.SDK_INT >= 34 && c.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) != null)

    fun start(c: Context, id: String): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 34) {
            val network = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val job = JobInfo.Builder(JOB_ID, ComponentName(c, AlbumIngestJob::class.java))
                .setUserInitiated(true).setRequiredNetwork(network).setBackoffCriteria(10_000,
                    JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .setExtras(PersistableBundle().apply { putString(BATCH, id) }).build()
            c.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        } else {
            c.startForegroundService(Intent(c, AlbumIngestService::class.java).putExtra(BATCH, id)); true
        }
    }.getOrDefault(false)
    fun stop(c: Context) {
        active.get()?.stop()
        if (Build.VERSION.SDK_INT >= 34) c.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        else c.stopService(Intent(c, AlbumIngestService::class.java))
    }
    fun run(runner: IngestRunner) {
        val thread = Thread.currentThread()
        runner.thread = thread
        try {
            serial.lockInterruptibly()
            try {
                active.set(runner)
                if (!runner.stopped) runner.run()
            } finally { active.compareAndSet(runner, null); serial.unlock() }
        } catch (_: InterruptedException) { thread.interrupt() }
        finally { runner.thread = null }
    }
    fun notification(c: Context, text: String): Notification {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "手机相册备份到电脑", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 0, Intent(c, AlbumIngestActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(c, CHANNEL).setContentTitle("手机相册 → Windows").setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOnlyAlertOnce(true).setOngoing(true)
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }
    fun notice(c: Context, text: String) {
        c.getSystemService(NotificationManager::class.java).notify(JOB_ID, notification(c, text))
    }
}

@android.annotation.TargetApi(34)
internal class AlbumIngestJob : JobService() {
    private var job: IngestRunner? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.extras.getString(BATCH) ?: return false
        job?.stop()
        setNotification(params, JOB_ID, IngestRuntime.notification(this, "正在准备备份…"), JOB_END_NOTIFICATION_POLICY_REMOVE)
        val runner = IngestRunner(applicationContext, id)
        job = runner
        Thread({
            try { IngestRuntime.run(runner) }
            finally { Handler(mainLooper).post {
                if (job === runner) { job = null; jobFinished(params, false) }
            } }
        }, "album-ingest-job").start()
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        job?.stop(); job = null
        return params.stopReason != JobParameters.STOP_REASON_USER &&
            params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP
    }
    override fun onDestroy() { job?.stop(); job = null; super.onDestroy() }
}

internal class AlbumIngestService : Service() {
    private var job: IngestRunner? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(BATCH)
        if (id == null) { stopSelf(startId); return START_NOT_STICKY }
        startForeground(JOB_ID, IngestRuntime.notification(this, "正在准备备份…"))
        if (job?.id == id && job?.stopped == false) return START_NOT_STICKY
        job?.stop()
        val runner = IngestRunner(applicationContext, id)
        job = runner
        Thread({
            val lock = runCatching {
                getSystemService(android.os.PowerManager::class.java)
                    .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MyThink:AlbumIngest").apply {
                        setReferenceCounted(false)
                        acquire(6L * 3600 * 1000)
                    }
            }.getOrNull()
            try { IngestRuntime.run(runner) } finally {
                runCatching { if (lock?.isHeld == true) lock.release() }
                Handler(mainLooper).post { if (job === runner) { job = null; stopSelf() } }
            }
        }, "album-ingest-service").start()
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        job?.stop(); job = null; stopForeground(STOP_FOREGROUND_REMOVE); super.onDestroy()
    }
}

internal class IngestRunner(private val c: Context, val id: String) {
    private val store = IngestStore.open(c)
    private val media = IngestMediaSource(c)
    @Volatile var thread: Thread? = null
    @Volatile var stopped = false
        private set
    @Volatile private var remote: IngestClient? = null
    private var lastNotice = 0L
    fun stop() {
        stopped = true
        thread?.interrupt()
        remote?.let { Thread(it::cancel, "album-ingest-cancel").start() }
    }
    private fun check() { if (stopped || Thread.currentThread().isInterrupted) throw InterruptedIOException() }
    private fun status(state: String, code: String = "") {
        check(); store.state(id, state, code); notice(true)
    }
    private fun notice(force: Boolean = false) {
        if (stopped) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotice < 2000) return
        lastNotice = now
        val s = store.snapshot()?.takeIf { it.id == id } ?: return
        val text = if (s.state == "running") "已确认 " + (s.sent + s.duplicate) + "/" + s.total + "，失败 " + s.failed
            else ingestState(s.state, s.reason)
        runCatching { IngestRuntime.notice(c, text) }
    }
    fun run() {
        var delay = 2000L; var waitSince: Long? = null
        val repeats = mutableMapOf<String, Int>()
        while (!stopped) {
            try {
                val b = store.snapshot()?.takeIf { it.id == id && it.live } ?: return
                val pair = pair(b)
                if (!b.scanned) {
                    status("scanning")
                    store.scan(id) { insert -> media.scan(::check, insert) }
                }
                check()
                val prefs = c.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
                val target = AlbumAddress.parse(prefs.getString("endpoint", "").orEmpty())
                val discovery = AlbumDiscovery(c, AlbumDiagnostics(), strictWifi = true)
                val client = if (target == null) discovery.find(pair, null, false) else try {
                    discovery.find(pair, target, false)
                } catch (e: Exception) {
                    check()
                    if (trustFailure(e)) throw e
                    try { discovery.find(pair, null, false) } catch (_: AlbumNotFound) { throw e }
                }
                ensurePair(pair, b)
                prefs.edit().putString("endpoint", client.endpoint.toString()).apply()
                val api = IngestClient { ensurePair(pair, b); client.transferConnection(it, pair) }
                remote = api
                val limits = api.limits()
                api.batch(id)
                status("running")
                while (true) {
                    ensurePair(pair, b)
                    val item = store.next(id) ?: break
                    var known = item.hash
                    try {
                        val hash = known ?: hash(item, limits.file).also { store.digest(id, item.id, it); known = it }
                        if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                        val reply = IngestItemTransfer.send(id, item, hash, limits.chunk, api, { media.stream(item) }, ::check) {
                            store.progress(id, item.id, it); notice()
                        }
                        store.settled(id, item.id, reply.status)
                    } catch (e: IngestSource) {
                        check()
                        if (e.code == "ORIGINAL_PERMISSION" || e.code == "PAIR_CHANGED" ||
                            (e.code == "MEDIA_PERMISSION" && !media.scope().available)) throw e
                        store.settled(id, item.id, "failed", e.code)
                    } catch (e: IngestHttp) {
                        val problem = itemError(e, item, known, limits, repeats) ?: throw e
                        store.settled(id, item.id, "failed", problem)
                    }
                    repeats.remove(item.id)
                    delay = 2000L; waitSince = null
                    notice()
                }
                val end = store.snapshot()?.takeIf { it.id == id && it.live } ?: return
                val report = api.report(id, end.total, store.failures(id), end.failed)
                check()
                store.state(id, "finished", report = report)
                notice(true)
                return
            } catch (e: Exception) {
                if (stopped || Thread.currentThread().isInterrupted) return
                val (why, retry) = error(e)
                val now = SystemClock.elapsedRealtime()
                val start = waitSince ?: now.also { waitSince = it }
                if (!retry || now - start >= RETRY_BUDGET) {
                    runCatching { status("blocked", why) }.onFailure {
                        // If the database disk itself is full, there is no place to persist this error.
                        if (!stopped) runCatching { IngestRuntime.notice(c, ingestError(why)) }
                    }
                    return
                }
                status("waiting", why)
                try { Thread.sleep(delay) } catch (_: InterruptedException) { return }
                delay = minOf(delay * 2, 60_000)
            } finally { remote = null }
        }
    }
    private fun hash(item: IngestMedia, limit: Long): IngestHash = try {
        media.stream(item).use { IngestBytes.hash(it, limit, ::check) }
    } catch (e: IngestSource) { throw e }
    catch (e: InterruptedIOException) { throw e }
    catch (_: IOException) { throw IngestSource("READ_FAILED") }

    private fun itemError(e: IngestHttp, item: IngestMedia, saved: IngestHash?, limits: IngestLimits,
                          repeats: MutableMap<String, Int>): String? {
        check()
        fun bump() = (repeats[item.id] ?: 0).plus(1).also { repeats[item.id] = it }
        return when {
            e.code == "FILE_DIGEST_MISMATCH" -> {
                val now = try { hash(item, limits.file) } catch (local: IngestSource) {
                    if (local.code in listOf("MEDIA_PERMISSION", "ORIGINAL_PERMISSION")) throw local
                    return local.code
                }
                if (saved != null && now != saved) "SOURCE_CHANGED" else if (bump() >= 2) e.code else null
            }
            e.code == "CHUNK_DIGEST_MISMATCH" -> if (bump() >= 3) e.code else null
            e.code == "ITEM_CONFLICT" -> "SOURCE_CHANGED"
            e.status == 400 -> "INVALID_MEDIA"
            e.status == 413 -> "FILE_TOO_LARGE"
            else -> null
        }
    }
    private fun pair(batch: IngestBatch): AlbumPair {
        check()
        return IngestRuntime.pair(c)?.takeIf { it.id == batch.peer } ?: throw IngestSource("PAIR_CHANGED")
    }
    private fun ensurePair(expected: AlbumPair, batch: IngestBatch) {
        val now = pair(batch)
        if (now.pin != expected.pin || now.token != expected.token) throw IngestSource("PAIR_CHANGED")
    }
    private fun trustFailure(e: Throwable) = generateSequence(e) { it.cause }.take(10)
        .any { it is CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException }
    private fun error(e: Exception): Pair<String, Boolean> = when {
        trustFailure(e) -> "PIN_ERROR" to false
        e is IngestSource -> e.code to false
        e is android.database.sqlite.SQLiteFullException -> "PHONE_NO_SPACE" to false
        e is IngestMalformed || e is AlbumProtocolError -> "PROTOCOL_MISMATCH" to false
        e is IngestHttp -> when {
            e.status == 401 || e.status == 403 -> "AUTH_FAILED" to false
            e.code in setOf("OLD_RECEIVER", "INGEST_DISABLED", "ITEM_CONFLICT") -> e.code to false
            e.status == 507 -> "NO_SPACE" to true
            e.status >= 500 || e.status in listOf(404, 408, 429) ||
                e.code in setOf("OFFSET_MISMATCH", "FILE_DIGEST_MISMATCH", "CHUNK_DIGEST_MISMATCH") ->
                e.code.ifEmpty { "WINDOWS_UNAVAILABLE" } to true
            else -> "PROTOCOL_MISMATCH" to false
        }
        e is AlbumNoWifi || e is AlbumOffLink || e is AlbumRouteChanged || AlbumDiagnostics.bindingDenied(e) ->
            "WIFI_REQUIRED" to true
        e is SecurityException -> "MEDIA_PERMISSION" to false
        e is IOException -> "WINDOWS_UNAVAILABLE" to true
        else -> "LOCAL_ERROR" to false
    }
}

internal fun ingestState(state: String, error: String) = when (state) {
    "queued" -> "等待系统在 Wi-Fi 上启动"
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
    "AUTH_FAILED" -> "电脑没有接受当前配对，请检查 Windows 端授权"
    "PIN_ERROR" -> "Windows 证书没有通过核对，未发送照片"
    "PAIR_CHANGED" -> "当前配对不是本批次的目标电脑"
    "WIFI_REQUIRED" -> "请接入与电脑相同的 Wi-Fi，并检查 VPN 的局域网权限"
    "MEDIA_PERMISSION" -> "照片或视频授权失效"
    "ORIGINAL_PERMISSION" -> "需要允许读取照片原始元数据，才能原样复制"
    "PHONE_NO_SPACE" -> "手机存储空间不足，无法保存进度"
    "NO_SPACE" -> "Windows 剩余空间不足"
    "SCHEDULE_FAILED" -> "安卓未启动备份，请在本页再点继续"
    "SCAN_FAILED" -> "安卓未返回相册清单"
    "PROTOCOL_MISMATCH" -> "手机与电脑的同步协议不一致"
    "UNSUPPORTED_FORMAT", "INVALID_MEDIA" -> "文件格式或名称不支持"
    "FILE_TOO_LARGE" -> "文件超过单个备份上限"
    "EMPTY_FILE" -> "文件内容为空"
    "READ_FAILED" -> "读取失败"
    "SOURCE_GONE" -> "文件已移动或不可读"
    "SOURCE_CHANGED" -> "文件在同步期间发生变化，下次新建批次再试"
    "FILE_DIGEST_MISMATCH", "CHUNK_DIGEST_MISMATCH" -> "完整性校验失败"
    "OFFSET_MISMATCH" -> "正在重新核对断点"
    "LOCAL_ERROR" -> "手机无法继续读取或保存同步进度"
    else -> "暂时连不到 Windows 相册"
}
