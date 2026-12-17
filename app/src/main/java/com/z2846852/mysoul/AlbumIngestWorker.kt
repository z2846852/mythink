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
    @Volatile private var launchingService: String? = null
    private var lastNotice: Pair<String, IngestNotice>? = null
    private var lastNoticeAt = 0L
    fun pair(context: Context) = AlbumPair.decode(context.getSharedPreferences("computer_album_v1", Context.MODE_PRIVATE)
        .getString("pair", null))
    fun scheduled(c: Context, id: String? = null): Boolean {
        if (active.get()?.let { id == null || it.id == id } == true) return true
        launchingService?.let { if (id == null || id == it) return true }
        if (Build.VERSION.SDK_INT < 34) return false
        val pending = c.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) ?: return false
        return id == null || pending.extras.getString(BATCH) == id
    }

    fun currentPreview(id: String): IngestPreviewItem? =
        active.get()?.takeIf { it.id == id && !it.stopped }?.preview()

    fun executing(id: String): Boolean = active.get()?.let { it.id == id && !it.stopped } == true
    @Synchronized fun currentNotice(id: String): IngestNotice? =
        lastNotice?.takeIf { it.first == id }?.second?.let {
            if (SystemClock.elapsedRealtime() - lastNoticeAt > 3_000) it.copy(bytesPerSecond = 0) else it
        }

    @Synchronized fun start(c: Context, id: String): Boolean {
        if (scheduled(c)) return false
        // Start actual work from the user's tap, rather than merely enqueueing a UIDT.
        launchingService = id
        try {
            c.startForegroundService(Intent(c, AlbumIngestService::class.java).putExtra(BATCH, id))
            Handler(c.mainLooper).postDelayed({
                if (launchPending(id) && !executing(id)) {
                    failLaunch(c, id, "SERVICE_NOT_STARTED")
                    c.stopService(Intent(c, AlbumIngestService::class.java))
                }
            }, 15_000)
            return true
        } catch (e: Exception) {
            launchingService = null
            android.util.Log.w("AlbumIngest", "Foreground launch rejected: " + e.javaClass.simpleName)
        }
        // Secondary Android 14+ path when the system refuses foreground service startup.
        if (Build.VERSION.SDK_INT >= 34) return runCatching {
            val network = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
            val job = JobInfo.Builder(JOB_ID, ComponentName(c, AlbumIngestJob::class.java))
                .setUserInitiated(true).setRequiredNetwork(network)
                .setExtras(PersistableBundle().apply { putString(BATCH, id) }).build()
            c.getSystemService(JobScheduler::class.java).schedule(job) == JobScheduler.RESULT_SUCCESS
        }.onFailure { android.util.Log.w("AlbumIngest", "Job launch rejected: " + it.javaClass.simpleName) }.getOrDefault(false)
        return false
    }
    fun launchPending(id: String): Boolean = launchingService == id
    @Synchronized fun clearLaunch(id: String) {
        if (launchingService == id) launchingService = null
    }
    @Synchronized fun failLaunch(c: Context, id: String, reason: String) {
        if (!launchPending(id)) return
        clearLaunch(id)
        val info = currentNotice(id) ?: IngestNotice()
        notice(c, id, info.copy(state = "blocked", reason = reason))
        Thread({
            if (!scheduled(c, id)) runCatching { IngestStore.open(c).state(id, "blocked", reason) }
        }, "album-ingest-launch-error").start()
    }

    @Synchronized fun stop(c: Context) {
        launchingService = null
        active.get()?.stop()
        if (Build.VERSION.SDK_INT >= 34) c.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
        c.stopService(Intent(c, AlbumIngestService::class.java))
        clearNotice(c)
    }
    fun run(runner: IngestRunner) {
        val thread = Thread.currentThread()
        runner.thread = thread
        try {
            serial.lockInterruptibly()
            try {
                active.set(runner)
                clearLaunch(runner.id)
                if (!runner.stopped) runner.run()
            } finally {
                runner.persistSystemStop()
                active.compareAndSet(runner, null); serial.unlock()
            }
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
        lastNoticeAt = SystemClock.elapsedRealtime()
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
        try {
            startForeground(JOB_ID, IngestRuntime.initialNotice(this, id))
        } catch (e: Exception) {
            android.util.Log.w("AlbumIngest", "Foreground promotion rejected: " + e.javaClass.simpleName)
            IngestRuntime.failLaunch(applicationContext, id, "SERVICE_NOT_STARTED")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!IngestRuntime.launchPending(id)) {
            if (job?.id != id || job?.stopped != false) stopSelf(startId)
            return START_NOT_STICKY
        }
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
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.stopForTimeout()
        stopSelf(startId)
    }
    override fun onDestroy() {
        job?.let { IngestRuntime.clearLaunch(it.id); it.stop() }
        job = null; stopForeground(STOP_FOREGROUND_DETACH); super.onDestroy()
    }
}

internal class IngestRunner(private val c: Context, val id: String) {
    private val store = IngestStore.open(c)
    private val media = IngestMediaSource(c)
    @Volatile var thread: Thread? = null
    @Volatile var stopped = false
        private set
    @Volatile private var remote: IngestClient? = null
    @Volatile private var currentItem: IngestPreviewItem? = null
    fun preview() = if (stopped) null else currentItem
    private data class TransferWork(val media: IngestMedia, val known: IngestHash? = null,
                                    val preflight: IngestPreflightOutcome = IngestPreflightOutcome.Deferred)
    private var lastNotice = 0L
    private val rate = AlbumTransferRate()
    @Volatile private var systemStopReason: String? = null
    fun stopForTimeout() { systemStopReason = "SERVICE_TIME_LIMIT"; stop() }
    fun persistSystemStop() {
        val reason = systemStopReason ?: return
        runCatching {
            if (store.snapshot(id)?.live == true) store.state(id, "blocked", reason)
            val b = store.snapshot(id) ?: return
            IngestRuntime.notice(c, id, IngestNotice.batch(b))
        }
    }
    fun stop() {
        stopped = true
        currentItem = null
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
        IngestRuntime.notice(c, id, IngestNotice.batch(snapshot).copy(
            bytesPerSecond = if (snapshot.state == "running") rate.speed(SystemClock.elapsedRealtime()) else 0L)) { !stopped }
    }
    private fun scanNotice(photos: Int, videos: Int, force: Boolean = false) {
        if (!shouldNotify(force)) return
        IngestRuntime.notice(c, id, IngestNotice(photos = IngestNoticeCounts(photos),
            videos = IngestNoticeCounts(videos), state = "scanning")) { !stopped }
    }
    fun run() {
        var delay = 2000L; var waitSince: Long? = null
        val repeats = mutableMapOf<String, Int>()
        val bulkRetry = AlbumPreflightRetry()
        while (!stopped) {
            try {
                val b = store.snapshot(id)?.takeIf { it.live } ?: return
                // Restore confirmed counts immediately on OS restart, before connecting to Windows.
                if (b.scanned) IngestRuntime.notice(c, id, IngestNotice.batch(b)) { !stopped }
                val pair = pair(b)
                val trial = b.scope == AlbumTrial.SCOPE
                if (trial) check(b.scanned && b.total in 1..AlbumTrial.MAX_PHOTOS && b.videos.found == 0)
                // Register Window's batch early; its inventory can run during phone scanning.
                // A failed connection must not prevent the phone from building its local inventory.
                status("connecting")
                val connection = runCatching {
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
                    try { api.batch(id) } catch (e: IngestHttp) {
                        if (e.code !in setOf("INDEX_BUILDING", "INDEX_FAILED")) throw e
                    }
                    api to limits
                }
                if (!b.scanned) {
                    check()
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
                    notice(true)
                }
                check()
                val (api, limits) = connection.getOrThrow()
                status("connecting")
                api.batch(id)
                status("running")
                val pending = ArrayDeque<TransferWork>()
                while (true) {
                    ensurePair(pair, b)
                    if (pending.isEmpty()) {
                        if (!trial && !bulkRetry.disabled && api.preflightSupported && limits.preflightItems > 1 && limits.preflightBytes > 0) {
                            val page = store.pendingPage(id, limits.preflightItems)
                            if (page.isEmpty()) break
                            val prepared = prepareFingerprintPage(b, pair, limits, page)
                            if (prepared.isEmpty()) continue
                            ensurePair(pair, b)
                            val outcomes = try {
                                api.preflight(id, prepared, limits).also { bulkRetry.succeeded() }
                            } catch (e: Exception) {
                                if (!bulkRetry.isSafeToDefer(e)) throw e
                                prepared.map { IngestPreflightOutcome.Deferred }
                            }
                            ensurePair(pair, b)
                            val confirmed = ArrayList<Pair<String, IngestReceipt>>()
                            for ((index, outcome) in outcomes.withIndex()) {
                                val preparedItem = prepared[index]
                                val accepted = (outcome as? IngestPreflightOutcome.Accepted)?.receipt
                                if (accepted?.done == true) confirmed.add(preparedItem.media.id to accepted)
                                else pending.addLast(TransferWork(preparedItem.media, preparedItem.hash, outcome))
                            }
                            // Checkpoint all durable results before uploading any potentially large new item.
                            store.applyConfirmed(id, confirmed)
                            if (confirmed.isNotEmpty()) {
                                for ((itemId, _) in confirmed) repeats.remove(itemId)
                                delay = 2000L; waitSince = null
                            }
                            notice()
                            if (pending.isEmpty()) continue
                        } else {
                            val item = store.next(id) ?: break
                            pending.addLast(TransferWork(item, item.hash))
                        }
                    }
                    val work = pending.removeFirst()
                    val item = work.media
                    var known = work.known
                    rate.beginItem()
                    currentItem = preview(item, trial)
                    try {
                        when (val outcome = work.preflight) {
                            is IngestPreflightOutcome.Rejected -> throw IngestHttp(outcome.httpStatus, outcome.error)
                            else -> Unit
                        }
                        val hash = known ?: hash(item, limits.file, trial).also { store.digest(id, item.id, it); known = it }
                        if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                        val staged = (work.preflight as? IngestPreflightOutcome.Accepted)?.receipt
                        val reply = sendPrepared(api, item, hash, limits, trial, staged)
                        store.settled(id, item.id, reply.status)
                    } catch (e: IngestSource) {
                        settleSourceFailure(item, e, trial)
                    } catch (e: IngestHttp) {
                        val problem = itemError(e, item, known, limits, repeats, trial) ?: throw e
                        store.settled(id, item.id, "failed", problem)
                    } finally {
                        currentItem = null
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
    private fun preview(item: IngestMedia, trial: Boolean) =
        IngestPreviewItem(item.uri, item.name, item.source, item.image, trial)

    private fun prepareFingerprintPage(batch: IngestBatch, pair: AlbumPair, limits: IngestLimits,
                                       rows: List<IngestMedia>): List<IngestFingerprint> {
        val started = SystemClock.elapsedRealtime()
        val prepared = ArrayList<IngestFingerprint>()
        var scannedBytes = 0L
        for ((index, item) in rows.withIndex()) {
            if (index > 0 && (scannedBytes >= 256L * 1024 * 1024 ||
                    SystemClock.elapsedRealtime() - started >= 8_000L)) break
            ensurePair(pair, batch)
            currentItem = preview(item, false)
            try {
                val hash = item.hash ?: hash(item, limits.file, false).also {
                    check(); store.digest(id, item.id, it); scannedBytes += it.count
                }
                if (hash.count > limits.file) throw IngestSource("FILE_TOO_LARGE")
                prepared.add(IngestFingerprint(item, hash))
            } catch (e: IngestSource) {
                settleSourceFailure(item, e, false)
            } finally { currentItem = null }
            notice()
        }
        return prepared
    }

    private fun settleSourceFailure(item: IngestMedia, e: IngestSource, trial: Boolean) {
        check()
        if (e.code == "ORIGINAL_PERMISSION" || e.code == "PAIR_CHANGED" ||
            (e.code == "MEDIA_PERMISSION" && !trial && !media.scope().available)) throw e
        store.settled(id, item.id, "failed", e.code)
    }

    private fun sendPrepared(api: IngestClient, item: IngestMedia, hash: IngestHash, limits: IngestLimits,
                             trial: Boolean, staged: IngestReceipt?): IngestReceipt =
        IngestPreflightTransfer.send(id, item, hash, limits.chunk, api, staged,
            { media.stream(item, trial) }, ::check, rate::beginItem) {
            rate.ack(it, SystemClock.elapsedRealtime())
            store.progress(id, item.id, it)
            notice()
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
    "AUTH_FAILED" -> "电脑没有接受当前配对，请检查 Windows 端授权"
    "PIN_ERROR" -> "Windows 证书没有通过核对，未发送照片"
    "PAIR_CHANGED" -> "当前配对不是本批次的目标电脑"
    "WIFI_REQUIRED" -> "请接入与电脑相同的 Wi-Fi，并检查 VPN 的局域网权限"
    "MEDIA_PERMISSION" -> "照片或视频授权失效"
    "ORIGINAL_PERMISSION" -> "需要允许读取照片原始元数据，才能原样复制"
    "PHONE_NO_SPACE" -> "手机存储空间不足，无法保存进度"
    "NO_SPACE" -> "Windows 剩余空间不足"
    "SYSTEM_WAIT" -> "安卓暂缓了后台任务，会在条件允许时继续"
    "SCHEDULE_FAILED" -> "安卓拒绝启动备份服务和后台任务，请在本页继续"
    "SERVICE_NOT_STARTED" -> "安卓未能启动前台备份服务，请在本页继续"
    "SERVICE_TIME_LIMIT" -> "安卓后台传输已达系统时限，回本页继续"
    "INDEX_FAILED" -> "电脑盘点失败，正在重试"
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
