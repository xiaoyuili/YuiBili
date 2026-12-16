package com.yuilittle.bili

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.AudioSink

/** 当前生效的曲目标识：本地下载任务或在线分集。 */
internal sealed class TrackKey {
    data class Local(val taskId: Long) : TrackKey()
    data class Online(val bvid: String, val cid: Long) : TrackKey()
}

/** 播放引擎快照，供 UI 渲染。 */
internal data class PlaybackSnapshot(
    val isOnline: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val coverUrl: String = "",
    val localTaskId: Long = 0L,
    val onlineEpisode: UgcEpisode? = null,
    val seasonTitle: String = "",
    val queueSize: Int = 0,
    val queueIndex: Int = -1,
    val durationMs: Long = 0L,
    val sortOrder: DownloadManager.SeasonSortOrder = DownloadManager.SeasonSortOrder.DEFAULT,
    val playMode: DownloadManager.LocalPlayMode = DownloadManager.LocalPlayMode.SEASON_SEQUENCE,
    val loading: Boolean = false,
    val error: String = ""
)

/** 播放引擎命令回调，避免 UI 直接持有 ExoPlayer。 */
internal interface EngineListener {
    fun onSnapshotChanged(snapshot: PlaybackSnapshot)
    fun onIsPlayingChanged(isPlaying: Boolean)
    fun onPlaybackEnded()
}

/**
 * 音频播放引擎：唯一持有 ExoPlayer 与本地/在线双队列。
 * 服务与 Activity 同进程共享同一实例，Activity 只发命令、只读状态。
 */
@UnstableApi
internal class AudioPlaybackEngine(private val context: Context) {

    val player: ExoPlayer
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<EngineListener>()

    private var isOnline = false
    private var localQueue = ArrayList<DownloadManager.Task>()
    var queueRevision = Any()
        private set
    private var onlineSourceQueue = ArrayList<UgcEpisode>()
    private var onlineQueue = ArrayList<UgcEpisode>()
    private var currentLocalId = 0L
    private var currentEpisode: UgcEpisode? = null
    var onlineLaunch: OnlineAudioLaunch? = null
        private set
    private val prefs by lazy { context.getSharedPreferences("yuibili_audio_player", Context.MODE_PRIVATE) }
    private var sortOrder = DownloadManager.SeasonSortOrder.DEFAULT
    private var playMode = DownloadManager.LocalPlayMode.SEASON_SEQUENCE
    private var pendingStartMs = 0L
    private var generation = 0
    private var request: BiliRequest? = null
    private var loading = false

    private var requestTimeout: Runnable? = null
    private var stallRetries = 0
    private val stablePlayback = Runnable { stallRetries = 0 }
    private val stallWatchdog = Runnable { recoverStall() }

    private fun updateWatchdog() {
        handler.removeCallbacks(stallWatchdog)
        if (!stopped && player.playWhenReady && player.playbackState == Player.STATE_BUFFERING) {
            handler.postDelayed(stallWatchdog, STALL_TIMEOUT_MS)
        }
    }

    private fun recoverStall() {
        if (stopped || !player.playWhenReady || player.playbackState != Player.STATE_BUFFERING) return
        if (stallRetries >= MAX_STALL_RETRIES) {
            player.stop()
            failLoad("音频缓冲超时，请点击播放重试")
            return
        }
        stallRetries++
        if (isOnline) {
            loadOnline(currentEpisode, positionMs(), recovering = true)
        } else {
            localQueue.firstOrNull { it.id == currentLocalId }?.let {
                prepareLocal(it, player.currentMediaItemIndex, positionMs())
            }
        }
    }

    private var lastError = ""
    private var stopped = false

    private val spectrum = PcmSpectrum()
    private var spectrumEnabled = false

    fun setSpectrumEnabled(enabled: Boolean) {
        spectrumEnabled = enabled && !stopped
        spectrum.setEnabled(spectrumEnabled && player.isPlaying)
    }

    /** 低频到高频，最多写入 32 个 0..1 的值。 */
    fun readSpectrum(out: FloatArray) = spectrum.read(out)

    init {
        val analyzer = EnergyAudioProcessor(spectrum)
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink = DefaultAudioSink.Builder(ctx)
                .setAudioProcessors(arrayOf(analyzer))
                .build()
        }.setEnableDecoderFallback(true)

        player = ExoPlayer.Builder(context, renderers)
            .setLoadControl(
                DefaultLoadControl.Builder().setBufferDurationsMs(4_000, 16_000, 200, 400).build()
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
            .also { p ->
                p.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(playing: Boolean) {
                        spectrum.setEnabled(spectrumEnabled && playing)
                        handler.removeCallbacks(stablePlayback)
                        if (playing) handler.postDelayed(stablePlayback, STABLE_PLAYBACK_MS)
                        notifyIsPlaying(playing)
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        updateWatchdog()
                    }

                    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                        // 播放器报错必须立即复位 loading，否则 UI 永远停在加载态
                        handler.removeCallbacks(stallWatchdog)
                        loading = false
                        lastError = "播放失败：${error.errorCodeName}"
                        Log.w("YuiBiliAudio", "player error ${error.errorCodeName}: ${error.message}")
                        notifySnapshot()
                    }

                    override fun onPlaybackStateChanged(state: Int) {
                        updateWatchdog()
                        when (state) {
                            Player.STATE_READY -> {
                                loading = false
                                notifySnapshot()
                            }
                            Player.STATE_ENDED -> {
                                loading = false
                                val gen = generation
                                notifyPlaybackEnded()
                                if (!stopped && gen == generation && p.playWhenReady) playNext(auto = true)
                            }
                        }
                    }
                })
            }
    }

    fun addListener(listener: EngineListener) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun removeListener(listener: EngineListener) {
        listeners.remove(listener)
    }

    fun setPlayMode(mode: DownloadManager.LocalPlayMode) {
        playMode = mode
    }

    fun getPlayMode(): DownloadManager.LocalPlayMode = playMode

    fun setSortOrder(order: DownloadManager.SeasonSortOrder) {
        if (!isOnline || onlineLaunch?.favorite != null) return
        sortOrder = order
        onlineQueue = ArrayList(DownloadManager.sortEpisodes(onlineSourceQueue, order))
        queueRevision = Any()
        notifySnapshot()
    }

    fun setAutoSave(enabled: Boolean) {
        prefs.edit().putBoolean("auto_save_playlist", enabled).apply()
        if (enabled) persistPlaylist() else prefs.edit().remove("saved_playlist_ids").apply()
    }

    private fun persistPlaylist() {
        if (!isOnline && prefs.getBoolean("auto_save_playlist", false)) {
            prefs.edit().putString("saved_playlist_ids", localQueue.joinToString(",") { it.id.toString() }).apply()
        }
    }

    fun removeLocal(id: Long) {
        if (isOnline || id == currentLocalId || localQueue.size <= 1) return
        if (localQueue.removeAll { it.id == id }) {
            queueRevision = Any()
            persistPlaylist()
            notifySnapshot()
        }
    }

    fun appendLocal(ids: List<Long>): Int {
        if (isOnline || localQueue.isEmpty()) return 0
        val existing = localQueue.mapTo(HashSet()) { it.id }
        val added = DownloadManager.resolveSavedAudioPlaylist(ids, DownloadManager.snapshot()).filter { existing.add(it.id) }
        if (added.isNotEmpty()) {
            localQueue.addAll(added)
            queueRevision = Any()
            persistPlaylist()
            notifySnapshot()
        }
        return added.size
    }

    fun getSortOrder(): DownloadManager.SeasonSortOrder = sortOrder

    /** 本地音频入口：按合集/保存列表组队。 */
    fun startLocal(taskId: Long, order: DownloadManager.SeasonSortOrder, resumeIds: List<Long>?,
                   segment: Int, positionMs: Long, play: Boolean) {
        cancelLoad()
        queueRevision = Any()
        onlineQueue.clear()
        onlineSourceQueue.clear()
        isOnline = false
        onlineLaunch = null
        currentEpisode = null
        sortOrder = order
        val snap = DownloadManager.snapshot()
        val entry = snap.firstOrNull { it.id == taskId && it.type == DownloadManager.TYPE_AUDIO }
            ?.takeIf { it.playable() }
            ?: run {
                player.stop()
                player.clearMediaItems()
                localQueue.clear()
                currentLocalId = 0L
                failLoad("本地音频文件不存在")
                return
            }
        localQueue = ArrayList()
        currentLocalId = entry.id
        val ids = resumeIds ?: if (prefs.getBoolean("auto_save_playlist", false)) {
            prefs.getString("saved_playlist_ids", null).orEmpty().split(',').mapNotNull { it.toLongOrNull() }
        } else emptyList()
        if (ids.isNotEmpty()) localQueue.addAll(DownloadManager.resolveSavedAudioPlaylist(ids, snap))
        if (localQueue.isNotEmpty()) {
            if (localQueue.none { it.id == taskId }) localQueue.add(entry)
        } else if (entry.groupId.isNotBlank()) {
            val siblings = snap.filter {
                it.groupId == entry.groupId && it.type == DownloadManager.TYPE_AUDIO &&
                    it.playable()
            }
            localQueue.addAll(
                DownloadManager.sortTasks(siblings, sortOrder).ifEmpty { listOf(entry) }
            )
        } else {
            localQueue.add(entry)
        }
        pendingStartMs = 0L
        persistPlaylist()
        stallRetries = 0
        prepareLocal(entry, segment, positionMs, play)
    }

    /** 在线入口：视频交接过来，从指定毫秒继续。 */
    fun startOnline(launch: OnlineAudioLaunch, order: DownloadManager.SeasonSortOrder, play: Boolean) {
        sortOrder = if (launch.favorite == null) order else DownloadManager.SeasonSortOrder.DEFAULT
        isOnline = true
        onlineLaunch = launch
        currentLocalId = 0L
        localQueue = ArrayList()
        currentEpisode = launch.entry
        pendingStartMs = launch.startPositionMs.coerceAtLeast(0L)
        // 收藏夹队列优先：保持收藏夹原顺序，不应用排序
        onlineSourceQueue = launch.audioSourceQueue()
        onlineQueue = ArrayList(DownloadManager.sortEpisodes(onlineSourceQueue, sortOrder))
        queueRevision = Any()
        loadOnline(launch.entry, pendingStartMs, play = play)
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun prepareLocal(task: DownloadManager.Task, resumeIndex: Int? = null, startMs: Long = 0L, play: Boolean? = null) {
        cancelLoad()
        if (resumeIndex == null) stallRetries = 0
        val metadata = MediaMetadata.Builder()
            .setTitle(task.title.ifBlank { "未命名音频" })
            .setArtist(task.owner)
            .setArtworkUri(task.coverUrl.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) })
            .build()
        val sources = try {
            task.localMediaSources(context, metadata)
        } catch (_: Exception) { emptyList() }
        if (sources.isEmpty()) {
            player.stop()
            player.clearMediaItems()
            failLoad("本地音频不可用，请检查文件位置和存储权限")
            return
        }
        loading = false
        lastError = ""
        if (resumeIndex == null) {
            player.setMediaSources(sources, true)
            player.playWhenReady = true
        } else {
            player.setMediaSources(sources, resumeIndex.coerceIn(sources.indices), startMs)
            if (play != null) player.playWhenReady = play
        }
        updateWatchdog()
        player.prepare()
        notifySnapshot()
        return
    }

    private fun cancelLoad() {
        generation++
        requestTimeout?.let { handler.removeCallbacks(it) }
        requestTimeout = null
        request?.cancel()
        request = null
        handler.removeCallbacks(stallWatchdog)
        handler.removeCallbacks(stablePlayback)
        loading = false
    }

    private fun failLoad(message: String) {
        loading = false
        lastError = message
        player.pause()
        notifySnapshot()
    }

    private fun beginRequest(timeoutError: String): Int {
        val gen = ++generation
        val timeout = Runnable {
            if (!stopped && gen == generation) {
                cancelLoad()
                failLoad(timeoutError)
            }
        }
        requestTimeout = timeout
        handler.postDelayed(timeout, REQUEST_TIMEOUT_MS)
        return gen
    }

    private fun finishRequest(gen: Int): Boolean {
        if (stopped || gen != generation || requestTimeout == null) return false
        requestTimeout?.let { handler.removeCallbacks(it) }
        requestTimeout = null
        request = null
        return true
    }

    private fun loadOnline(episode: UgcEpisode?, startMs: Long, recovering: Boolean = false, play: Boolean = true) {
        val target = episode ?: return
        cancelLoad()
        currentEpisode = target
        pendingStartMs = startMs.coerceAtLeast(0L)
        player.stop()
        player.clearMediaItems()
        if (target.bvid.isBlank()) {
            failLoad("该分集暂无可用音源")
            return
        }
        loading = true
        lastError = ""
        if (!recovering) {
            stallRetries = 0
            player.playWhenReady = play
        }
        // 收藏夹队列的 cid 为 0，需先拉详情补全才能取流
        if (target.cid <= 0L) {
            val gen = beginRequest("获取分集信息超时，请点击播放重试")
            request = BiliApi.fetchDetail(target.bvid, target.aid) { item, _, error ->
                handler.post {
                    if (!finishRequest(gen)) return@post
                    val cid = item?.cid ?: 0L
                    if (cid <= 0L) {
                        failLoad(error ?: "该分集暂无可用音源")
                        return@post
                    }
                    val resolved = target.copy(cid = cid, cover = target.cover.ifBlank { item?.cover.orEmpty() })
                    // 同步回队列，避免后续切集重复拉详情
                    val idx = onlineQueue.indexOf(target)
                    if (idx >= 0) onlineQueue[idx] = resolved
                    val srcIdx = onlineSourceQueue.indexOf(target)
                    if (srcIdx >= 0) onlineSourceQueue[srcIdx] = resolved
                    currentEpisode = resolved
                    queueRevision = Any()
                    fetchAudio(resolved)
                    notifySnapshot()
                }
            }
        } else {
            fetchAudio(target)
        }
        notifySnapshot()
    }

    private fun fetchAudio(target: UgcEpisode) {
        val gen = beginRequest("获取在线音轨超时，请点击播放重试")
        request = BiliPlayUrl.fetchPlayUrlDetailed(
            target.bvid, target.cid, BiliPlayUrl.QUALITY_360,
            allowProgressiveFallback = false,
            bypassCache = stallRetries > 0
        ) { stream, error, _ ->
            handler.post {
                if (!finishRequest(gen)) return@post
                val audio = stream?.let { BiliPlayUrl.selectAudioOnlyStream(it) }
                if (audio == null) {
                    failLoad(error ?: "该视频暂无可用的在线音轨")
                    return@post
                }
                val source = OnlinePlaybackSource.createAudioOnly(
                    audio,
                    "online:${target.bvid}:${target.cid}",
                    MediaMetadata.Builder()
                        .setTitle(target.title.ifBlank { "未命名音频" })
                        .setArtist(onlineLaunch?.season?.title.orEmpty())
                        .setArtworkUri(
                            target.cover.takeIf { it.isNotBlank() }?.let { android.net.Uri.parse(it) }
                        )
                        .build()
                )
                if (source == null) {
                    failLoad("音源构建失败")
                    return@post
                }
                val safeStart = if (audio.durationMs > 0L) {
                    pendingStartMs.coerceAtMost(audio.durationMs - 1L)
                } else pendingStartMs
                player.setMediaSource(source, safeStart)
                player.prepare()
                pendingStartMs = 0L
                notifySnapshot()
            }
        }
    }

    fun play() {
        if (stopped) return
        if (isOnline && player.mediaItemCount == 0 && request == null) {
            loadOnline(currentEpisode, pendingStartMs)
            return
        }
        if (lastError.isNotEmpty()) {
            stallRetries = 0
            lastError = ""
            notifySnapshot()
        }
        player.playWhenReady = true
        if (request != null) return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
    }

    fun pause() {
        player.playWhenReady = false
        player.pause()
    }

    /** 用户离开音频页时彻底停止：清空媒体与队列，回到空闲态。 */
    fun stopPlayback() {
        setSpectrumEnabled(false)
        cancelLoad()
        pendingStartMs = 0L
        lastError = ""
        player.playWhenReady = false
        player.stop()
        player.clearMediaItems()
        localQueue = ArrayList()
        onlineQueue = ArrayList()
        onlineSourceQueue = ArrayList()
        currentLocalId = 0L
        currentEpisode = null
        onlineLaunch = null
        queueRevision = Any()
        notifySnapshot()
    }

    fun seekTo(positionMs: Long) {
        if (isOnline && player.mediaItemCount == 0) {
            pendingStartMs = positionMs.coerceAtLeast(0L)
        } else {
            player.seekTo(positionMs.coerceAtLeast(0L))
        }
    }

    fun playNext(auto: Boolean = false) {
        if (isOnline) {
            if (onlineQueue.isEmpty()) return
            val idx = onlineIndex()
            val target = when {
                playMode == DownloadManager.LocalPlayMode.SINGLE_LOOP && auto -> currentEpisode
                playMode == DownloadManager.LocalPlayMode.SEASON_SEQUENCE ->
                    if (idx >= 0 && idx < onlineQueue.lastIndex) onlineQueue[idx + 1] else null
                playMode == DownloadManager.LocalPlayMode.SHUFFLE -> {
                    val pool = onlineQueue.filter { currentEpisode?.let { cur -> !it.samePlaybackPart(cur) } != false }
                    pool.randomOrNull() ?: currentEpisode
                }
                else -> if (idx >= 0) onlineQueue[(idx + 1) % onlineQueue.size]
                else onlineQueue.firstOrNull()
            }
            if (target == null) {
                notifySnapshot()
                return
            }
            if (target == currentEpisode) {
                player.seekTo(0L)
                play()
                return
            }
            currentEpisode = target
            loadOnline(target, 0L)
            return
        }
        if (localQueue.isEmpty()) return
        val idx = localQueue.indexOfFirst { it.id == currentLocalId }
        val nextId = DownloadManager.resolveNextPlayableTaskId(localQueue, currentLocalId, playMode)
        if (nextId == null) {
            notifySnapshot()
            return
        }
        if (nextId == currentLocalId) {
            player.seekTo(0L)
            play()
            return
        }
        currentLocalId = nextId
        localQueue.firstOrNull { it.id == nextId }?.let { prepareLocal(it) }
    }

    fun playPrevious() {
        if (isOnline) {
            if (onlineQueue.size <= 1) return
            val idx = onlineIndex()
            if (idx < 0) return
            val target = when (playMode) {
                DownloadManager.LocalPlayMode.SEASON_SEQUENCE -> if (idx > 0) onlineQueue[idx - 1] else return
                else -> onlineQueue[(idx - 1 + onlineQueue.size) % onlineQueue.size]
            }
            currentEpisode = target
            loadOnline(target, 0L)
            return
        }
        if (localQueue.size <= 1) return
        val navMode = if (playMode == DownloadManager.LocalPlayMode.SINGLE_LOOP) {
            DownloadManager.LocalPlayMode.LIST_LOOP
        } else playMode
        val prevId = DownloadManager.resolvePrevPlayableTaskId(localQueue, currentLocalId, navMode) ?: return
        if (prevId == currentLocalId) return
        currentLocalId = prevId
        localQueue.firstOrNull { it.id == prevId }?.let { prepareLocal(it) }
    }

    fun selectLocal(taskId: Long) {
        if (isOnline || taskId == currentLocalId) return
        val task = localQueue.firstOrNull { it.id == taskId } ?: return
        currentLocalId = taskId
        prepareLocal(task)
    }

    fun selectOnline(episode: UgcEpisode) {
        if (!isOnline || currentEpisode?.samePlaybackPart(episode) == true) return
        currentEpisode = episode
        loadOnline(episode, 0L)
    }

    private fun onlineIndex(): Int = onlineQueue.audioIndex(currentEpisode)

    fun canSkipNext(): Boolean {
        if (isOnline) {
            val idx = onlineIndex()
            return onlineQueue.size > 1 &&
                (playMode != DownloadManager.LocalPlayMode.SEASON_SEQUENCE || idx < onlineQueue.lastIndex)
        }
        val idx = localQueue.indexOfFirst { it.id == currentLocalId }
        return localQueue.size > 1 &&
            (playMode != DownloadManager.LocalPlayMode.SEASON_SEQUENCE || idx < localQueue.lastIndex)
    }

    fun canSkipPrevious(): Boolean {
        if (isOnline) {
            val idx = onlineIndex()
            return onlineQueue.size > 1 &&
                (playMode != DownloadManager.LocalPlayMode.SEASON_SEQUENCE || idx > 0)
        }
        val idx = localQueue.indexOfFirst { it.id == currentLocalId }
        return localQueue.size > 1 &&
            (playMode != DownloadManager.LocalPlayMode.SEASON_SEQUENCE || idx > 0)
    }

    /** 在线队列标题：收藏夹播放态显示收藏夹名，否则显示合集名。 */
    private fun onlineQueueTitle(): String =
        onlineLaunch?.favorite?.folderName?.takeIf { it.isNotBlank() }
            ?: onlineLaunch?.season?.title.orEmpty()

    fun snapshot(): PlaybackSnapshot {
        if (isOnline) {
            val ep = currentEpisode
            val idx = onlineIndex()
            return PlaybackSnapshot(
                isOnline = true,
                title = ep?.title.orEmpty().ifBlank { "未命名音频" },
                subtitle = onlineLaunch?.season?.title.orEmpty(),
                coverUrl = ep?.cover.orEmpty(),
                onlineEpisode = ep,
                seasonTitle = onlineLaunch?.season?.title.orEmpty(),
                queueSize = onlineQueue.size,
                queueIndex = idx,
                durationMs = ep?.duration?.toLong()?.times(1000L) ?: 0L,
                sortOrder = sortOrder,
                playMode = playMode,
                loading = loading,
                error = lastError
            )
        }
        val task = localQueue.firstOrNull { it.id == currentLocalId }
        val idx = localQueue.indexOfFirst { it.id == currentLocalId }
        return PlaybackSnapshot(
            isOnline = false,
            title = task?.title.orEmpty().ifBlank { "未命名音频" },
            subtitle = listOfNotNull(
                task?.owner?.takeIf { it.isNotBlank() },
                task?.groupTitle?.takeIf { it.isNotBlank() }
            ).joinToString(" · "),
            coverUrl = task?.coverUrl.orEmpty(),
            localTaskId = currentLocalId,
            queueSize = localQueue.size,
            queueIndex = idx,
            durationMs = task?.durationMs ?: 0L,
            sortOrder = sortOrder,
            playMode = playMode,
            loading = loading,
            error = lastError
        )
    }

    fun localQueueSnapshot(): List<DownloadManager.Task> = ArrayList(localQueue)

    fun onlineQueueSnapshot(): List<UgcEpisode> = ArrayList(onlineQueue)

    fun isOnlineMode(): Boolean = isOnline

    fun currentLocalTaskId(): Long = currentLocalId

    fun currentOnlineEpisode(): UgcEpisode? = currentEpisode

    fun positionMs(): Long = if (isOnline && player.mediaItemCount == 0) pendingStartMs
        else player.currentPosition.coerceAtLeast(0L)

    fun durationMs(): Long = player.duration.takeIf { it > 0L } ?: snapshot().durationMs

    fun isPlaying(): Boolean = player.isPlaying

    fun playWhenReady(): Boolean = player.playWhenReady

    /** 释放资源，仅在服务销毁时调用。 */
    fun release() {
        stopped = true
        setSpectrumEnabled(false)
        cancelLoad()
        handler.removeCallbacksAndMessages(null)
        listeners.clear()
        player.release()
    }

    private fun notifySnapshot() {
        val snap = snapshot()
        listeners.toList().forEach { it.onSnapshotChanged(snap) }
    }

    private fun notifyIsPlaying(playing: Boolean) {
        listeners.toList().forEach { it.onIsPlayingChanged(playing) }
    }

    private fun notifyPlaybackEnded() {
        listeners.toList().forEach { it.onPlaybackEnded() }
    }

    /** 供 Session 层订阅队列变化的轻量时间戳。 */
    var lastChangeAt: Long = SystemClock.elapsedRealtime()
        private set

    fun markChanged() {
        lastChangeAt = SystemClock.elapsedRealtime()
        notifySnapshot()
    }

    private companion object {
        const val REQUEST_TIMEOUT_MS = 20_000L
        const val MAX_STALL_RETRIES = 2
        const val STABLE_PLAYBACK_MS = 30_000L
        const val STALL_TIMEOUT_MS = 20_000L
    }
}
