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
internal const val INGEST_NOTICE_CHANNEL = "phone_album_ingest_v1"
private const val BATCH = "batch"
internal const val INGEST_OPEN_BATCH = "album_ingest_open_batch"
private const val RETRY_BUDGET = 30L * 60_000

internal object IngestRuntime {
    private val active = AtomicReference<IngestRunner?>()
    private val serial = ReentrantLock()
    @Volatile private var launchingLegacy: String? = null
    private var lastNotice: Pair<String, IngestNotice>? = null
    fun pair(context: Context) = AlbumPair.decode(context.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
        .getString("pair", null))
    fun scheduled(c: Context, id: String? = null): Boolean {
        if (active.get()?.let { !it.stopped && (id == null || it.id == id) } == true) return true
        if (Build.VERSION.SDK_INT < 34) {
            val launching = launchingLegacy ?: return false
            return id == null || id == launching
        }
        val pending = c.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) ?: return false
        return id == null || pending.extras.getString(BATCH) == id
    }

    @Synchronized fun start(c: Context, id: String): Boolean {
        if (scheduled(c)) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= 34) {
                val network = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
                val job = JobInfo.Builder(JOB_ID, ComponentName(c, AlbumIngestJob::class.java))
                    .setUserInitiated(true).setRequiredNetwork(network).setBackoffCriteria(10_000,
                        JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setExtras(PersistableBundle().apply { putString(BATCH, id) }).build()
                c.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
            } else {
                launchingLegacy = id
                c.startForegroundService(Intent(c, AlbumIngestService::class.java).putExtra(BATCH, id)); true
            }
        }.onFailure { launchingLegacy = null }.getOrDefault(false)
    }
    @Synchronized fun stop(c: Context) {
        launchingLegacy = null
        active.get()?.stop()
        if (Build.VERSION.SDK_INT >= 34) c.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        else c.stopService(Intent(c, AlbumIngestService::class.java))
        clearNotice(c)
    }
    fun run(runner: IngestRunner) {
        val thread = Thread.currentThread()
        runner.thread = thread
        try {
            serial.lockInterruptibly()
            try {
                active.set(runner)
                if (launchingLegacy == runner.id) launchingLegacy = null
                if (!runner.stopped) runner.run()
            } finally { active.compareAndSet(runner, null); serial.unlock() }
        } catch (_: InterruptedException) { thread.interrupt() }
        finally { runner.thread = null }
    }
    fun noticeVisible(c: Context): Boolean {
        val manager = c.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(INGEST_NOTICE_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }
    fun channelCreated(c: Context) = c.getSystemService(NotificationManager::class.java)
        .getNotificationChannel(INGEST_NOTICE_CHANNEL) != null

    @Synchronized fun initialNotice(c: Context, id: String): Notification =
        notification(c, id, lastNotice?.takeIf { it.first == id }?.second ?: IngestNotice())

    private fun notification(c: Context, id: String, info: IngestNotice): Notification {
        c.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(INGEST_NOTICE_CHANNEL, "手机相册备份到电脑", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(c, 0, Intent(c, AlbumIngestActivity::class.java)
            .putExtra(INGEST_OPEN_BATCH, id).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = info.content()
        val builder = Notification.Builder(c, INGEST_NOTICE_CHANNEL).setContentTitle(text.title)
            .setContentText(text.collapsed).setStyle(Notification.BigTextStyle().bigText(text.expanded))
            .setCategory(Notification.CATEGORY_PROGRESS).setShowWhen(false)
            .setSmallIcon(android.R.drawable.stat_sys_upload).setOnlyAlertOnce(true).setOngoing(info.ongoing)
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PRIVATE)
        if (info.ongoing) {
            if (!info.scanned) builder.setProgress(0, 0, true)
            else {
                val shown = if (info.photos.found > 0) info.photos else info.videos
                if (shown.found > 0) builder.setProgress(shown.found, shown.synced, false)
            }
        }
        return builder.build()
    }
    @Synchronized fun notice(c: Context, id: String, info: IngestNotice, stillRunning: () -> Boolean = { true }) {
        if (!stillRunning()) return
        lastNotice = id to info
        val n = notification(c, id, info)
        if (noticeVisible(c)) runCatching { c.getSystemService(NotificationManager::class.java).notify(JOB_ID, n) }
    }
    @Synchronized fun interrupted(c: Context, id: String, reason: String) {
        val previous = lastNotice?.takeIf { it.first == id }?.second ?: IngestNotice()
        if (previous.ongoing) notice(c, id, previous.copy(state = "waiting", reason = reason))
    }
    @Synchronized private fun clearNotice(c: Context) {
        lastNotice = null
        c.getSystemService(NotificationManager::class.java).cancel(JOB_ID)
    }

}

@android.annotation.TargetApi(34)
internal class AlbumIngestJob : JobService() {
    private var job: IngestRunner? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val id = params.extras.getString(BATCH) ?: return false
        job?.stop()
        setNotification(params, JOB_ID, IngestRuntime.initialNotice(this, id), JOB_END_NOTIFICATION_POLICY_DETACH)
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
        val previous = job
        previous?.stop(); job = null
        val retry = params.stopReason != JobParameters.STOP_REASON_USER &&
            params.stopReason != JobParameters.STOP_REASON_CANCELLED_BY_APP
        if (retry && previous != null) IngestRuntime.interrupted(this, previous.id,
            if (params.stopReason == JobParameters.STOP_REASON_CONSTRAINT_CONNECTIVITY) "WIFI_REQUIRED" else "SYSTEM_WAIT")
        return retry
    }
    override fun onDestroy() { job?.stop(); job = null; super.onDestroy() }
}

internal class AlbumIngestService : Service() {
    private var job: IngestRunner? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getStringExtra(BATCH)
        if (id == null) { stopSelf(startId); return START_NOT_STICKY }
        startForeground(JOB_ID, IngestRuntime.initialNotice(this, id))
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
        job?.stop(); job = null; stopForeground(STOP_FOREGROUND_DETACH); super.onDestroy()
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
    private fun shouldNotify(force: Boolean = false): Boolean {
        if (stopped) return false
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNotice < 1000L) return false
        lastNotice = now
        return true
    }
    private fun notice(force: Boolean = false) {
        if (!shouldNotify(force)) return
        val snapshot = store.snapshot(id) ?: return
        IngestRuntime.notice(c, id, IngestNotice.batch(snapshot)) { !stopped }
    }
    private fun scanNotice(photos: Int, videos: Int, force: Boolean = false) {
        if (!shouldNotify(force)) return
        IngestRuntime.notice(c, id, IngestNotice(photos = IngestNoticeCounts(photos),
            videos = IngestNoticeCounts(videos), state = "scanning")) { !stopped }
    }
    fun run() {
        var delay = 2000L; var waitSince: Long? = null
        val repeats = mutableMapOf<String, Int>()
        while (!stopped) {
            try {
                val b = store.snapshot(id)?.takeIf { it.live } ?: return
                // Restore confirmed counts immediately on OS restart, before connecting to Windows.
                if (b.scanned) IngestRuntime.notice(c, id, IngestNotice.batch(b)) { !stopped }
                val pair = pair(b)
                val trial = b.scope == AlbumTrial.SCOPE
                if (trial) check(b.scanned && b.total in 1..AlbumTrial.MAX_PHOTOS && b.videos.found == 0)
                if (!b.scanned) {
                    status("scanning")
                    var images = 0
                    var videos = 0
                    store.scan(id) { insert ->
                        media.scan(::check) { row ->
                            insert(row)
                            if (row.image) images++ else videos++
                            scanNotice(images, videos)
                        }
                    }
                    // Only after the durable snapshot commits can a known denominator be shown.
                    notice(true)
                }
                check()
                val prefs = c.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
                val target = AlbumAddress.parse(prefs.getString("endpoint", "").orEmpty())
                val discovery = AlbumDiscovery(c, AlbumDiagnostics(), strictWifi = true)
                val client = AlbumConnectPlan.open(null, target, false) { address, diagnose ->
                    discovery.find(pair, address, diagnose)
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
                        val hash = known ?: hash(item, limits.file, trial).also { store.digest(id, item.id, it); known = it }
                        if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                        val reply = IngestItemTransfer.send(id, item, hash, limits.chunk, api, { media.stream(item, trial) }, ::check) {
                            store.progress(id, item.id, it); notice()
                        }
                        store.settled(id, item.id, reply.status)
                    } catch (e: IngestSource) {
                        check()
                        if (e.code == "ORIGINAL_PERMISSION" || e.code == "PAIR_CHANGED" ||
                            (e.code == "MEDIA_PERMISSION" && !trial && !media.scope().available)) throw e
                        store.settled(id, item.id, "failed", e.code)
                    } catch (e: IngestHttp) {
                        val problem = itemError(e, item, known, limits, repeats, trial) ?: throw e
                        store.settled(id, item.id, "failed", problem)
                    }
                    repeats.remove(item.id)
                    delay = 2000L; waitSince = null
                    notice()
                }
                val end = store.snapshot(id)?.takeIf { it.live } ?: return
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
                        if (!stopped) runCatching {
                            IngestRuntime.notice(c, id, IngestNotice(state = "blocked", reason = why)) { !stopped }
                        }
                    }
                    return
                }
                status("waiting", why)
                try { Thread.sleep(delay) } catch (_: InterruptedException) { return }
                delay = minOf(delay * 2, 60_000)
            } finally { remote = null }
        }
    }
    private fun hash(item: IngestMedia, limit: Long, trial: Boolean): IngestHash = try {
        media.stream(item, trial).use { IngestBytes.hash(it, limit, ::check) }
    } catch (e: IngestSource) { throw e }
    catch (e: InterruptedIOException) { throw e }
    catch (_: IOException) { throw IngestSource("READ_FAILED") }

    private fun itemError(e: IngestHttp, item: IngestMedia, saved: IngestHash?, limits: IngestLimits,
                          repeats: MutableMap<String, Int>, trial: Boolean): String? {
        check()
        fun bump() = (repeats[item.id] ?: 0).plus(1).also { repeats[item.id] = it }
        return when {
            e.code == "FILE_DIGEST_MISMATCH" -> {
                val now = try { hash(item, limits.file, trial) } catch (local: IngestSource) {
                    if (!trial && local.code in listOf("MEDIA_PERMISSION", "ORIGINAL_PERMISSION")) throw local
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
    "SYSTEM_WAIT" -> "安卓暂缓了后台任务，会在条件允许时继续"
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
