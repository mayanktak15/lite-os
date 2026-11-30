package com.litetv.app

import android.app.AlertDialog
import android.content.Context
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.litetv.app.iptv.Channel
import com.litetv.app.iptv.PlaylistRepository
import com.litetv.app.player.PlaybackErrorInfo
import com.litetv.app.player.PlaybackState
import com.litetv.app.player.PlayerChannelAdapter
import com.litetv.app.player.PlayerManager

/**
 * Full-screen IPTV video playback activity for Android TV.
 *
 * Designed for reliable playback on TV hardware:
 * - Direct Media3 ExoPlayer integration with memory constraints
 * - Explicit visual states (Connecting, Buffering, Reconnecting, Error)
 * - Watchdog-driven recovery preventing indefinite "Buffering..." freezes
 * - Bounded automatic failover to next channel upon permanent failure
 * - Intuitive TV D-pad remote controls (OK, Left, Right, Up, Down, Back)
 */
class PlayerActivity : AppCompatActivity(), PlayerManager.PlayerListener {

    companion object {
        private const val TAG = "PlayerActivity"
        const val EXTRA_STREAM_URL = "stream_url"
        const val EXTRA_CHANNEL_NAME = "channel_name"
        const val EXTRA_CHANNEL_GROUP = "channel_group"
        const val EXTRA_CHANNEL_INDEX = "channel_index"
        const val EXTRA_CHANNEL_URLS = "channel_urls"
        const val EXTRA_CHANNEL_NAMES = "channel_names"

        private const val OVERLAY_HIDE_DELAY_MS = 5000L
        private const val FAILOVER_COUNTDOWN_SECONDS = 3
        private const val MAX_CONSECUTIVE_FAILOVERS = 3
    }

    private lateinit var playerManager: PlayerManager
    private lateinit var playerView: PlayerView

    // Buffering / status views
    private lateinit var bufferingOverlay: View
    private lateinit var bufferingStatusText: TextView
    private lateinit var bufferingDetailText: TextView

    // Channel metadata banner
    private lateinit var channelInfoOverlay: LinearLayout
    private lateinit var channelNameText: TextView
    private lateinit var channelGroupText: TextView

    // Error overlay & actions
    private lateinit var errorOverlay: View
    private lateinit var errorTitle: TextView
    private lateinit var errorText: TextView
    private lateinit var errorDiagnostics: TextView
    private lateinit var failoverCountdownText: TextView
    private lateinit var btnRetry: Button
    private lateinit var btnNextChannel: Button
    private lateinit var btnBack: Button

    // Playback controls overlay & channel browser
    private lateinit var playerControlsOverlay: View
    private lateinit var overlayChannelTitle: TextView
    private lateinit var overlayLiveBadge: TextView
    private lateinit var overlayTimeText: TextView
    private lateinit var overlaySeekRow: View
    private lateinit var playerSeekBar: SeekBar
    private lateinit var btnGoLive: Button
    private lateinit var btnOverlayPlayPause: Button
    private lateinit var btnVolumeDown: Button
    private lateinit var btnMuteToggle: Button
    private lateinit var btnVolumeUp: Button
    private lateinit var btnQualityMenu: Button
    private lateinit var btnChannelBrowser: Button
    private lateinit var btnHideControls: Button
    private lateinit var channelBrowserPanel: View
    private lateinit var channelBrowserTitle: TextView
    private lateinit var btnBrowserFilter: Button
    private lateinit var channelBrowserEmptyText: TextView
    private lateinit var channelBrowserRecyclerView: RecyclerView
    private lateinit var channelBrowserAdapter: PlayerChannelAdapter
    private lateinit var audioManager: AudioManager
    private var fullCatalogue: List<Channel> = emptyList()
    private var currentChannelGroup: String = ""
    private var browserFilterByGroup = false
    private var isQualityDialogShowing = false

    private var currentIndex = 0
    private var channelUrls: List<String> = emptyList()
    private var channelNames: List<String> = emptyList()

    // Bounded failover state tracking
    private val failedChannelIndices = mutableSetOf<Int>()
    private var consecutiveFailures = 0
    private var isAutoFailoverEnabled = true
    private var failoverSecondsRemaining = 0
    private var pendingFailoverTargetIndex = -1

    private val handler = Handler(Looper.getMainLooper())
    private val hideOverlayRunnable = Runnable { hideChannelInfo() }
    private val hideControlsRunnable = Runnable {
        if (!isQualityDialogShowing &&
            channelBrowserPanel.visibility != View.VISIBLE &&
            errorOverlay.visibility != View.VISIBLE &&
            bufferingOverlay.visibility != View.VISIBLE
        ) {
            hideControlsOverlay()
        }
    }

    private val failoverTickRunnable = object : Runnable {
        override fun run() {
            if (failoverSecondsRemaining > 0) {
                val targetName = channelNames.getOrElse(pendingFailoverTargetIndex) {
                    "Channel ${pendingFailoverTargetIndex + 1}"
                }
                failoverCountdownText.visibility = View.VISIBLE
                failoverCountdownText.text = "Switching to '$targetName' in ${failoverSecondsRemaining}s… (Press OK to cancel)"
                failoverSecondsRemaining--
                handler.postDelayed(this, 1000L)
            } else {
                executeFailover()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        bindViews()
        setupActionButtons()
        setupPlayerControlsOverlay()
        setupChannelBrowser()

        // Extract channel data from intent
        val streamUrl = intent.getStringExtra(EXTRA_STREAM_URL) ?: run {
            Log.e(TAG, "No stream URL provided in intent")
            finish()
            return
        }
        val channelName = intent.getStringExtra(EXTRA_CHANNEL_NAME) ?: "Unknown"
        val channelGroup = intent.getStringExtra(EXTRA_CHANNEL_GROUP) ?: ""
        currentChannelGroup = channelGroup
        currentIndex = intent.getIntExtra(EXTRA_CHANNEL_INDEX, 0)
        val urlsExtra = intent.getStringArrayListExtra(EXTRA_CHANNEL_URLS)
        val namesExtra = intent.getStringArrayListExtra(EXTRA_CHANNEL_NAMES)

        if (!urlsExtra.isNullOrEmpty()) {
            channelUrls = urlsExtra
            channelNames = namesExtra ?: urlsExtra
        } else {
            // Load catalogue from repository to allow switching between all channels without Binder limit
            val repo = PlaylistRepository(this)
            repo.loadFromCache()
            if (repo.channels.isNotEmpty()) {
                channelUrls = repo.channels.map { it.streamUrl }
                channelNames = repo.channels.map { it.name }
                val idx = channelUrls.indexOf(streamUrl)
                if (idx != -1) {
                    currentIndex = idx
                }
            } else {
                channelUrls = listOf(streamUrl)
                channelNames = listOf(channelName)
            }
        }

        // Initialize PlayerManager
        playerManager = PlayerManager(this)
        val player = playerManager.initialize()
        playerManager.listener = this
        playerView.player = player

        // Start initial playback
        updateChannelInfo(channelName, channelGroup)
        playerManager.play(streamUrl, channelName)

        showChannelInfo()
    }

    private fun bindViews() {
        playerView = findViewById(R.id.playerView)

        bufferingOverlay = findViewById(R.id.bufferingOverlay)
        bufferingStatusText = findViewById(R.id.bufferingStatusText)
        bufferingDetailText = findViewById(R.id.bufferingDetailText)

        channelInfoOverlay = findViewById(R.id.channelInfoOverlay)
        channelNameText = findViewById(R.id.playerChannelName)
        channelGroupText = findViewById(R.id.playerChannelGroup)

        errorOverlay = findViewById(R.id.playerErrorOverlay)
        errorTitle = findViewById(R.id.playerErrorTitle)
        errorText = findViewById(R.id.playerErrorText)
        errorDiagnostics = findViewById(R.id.playerErrorDiagnostics)
        failoverCountdownText = findViewById(R.id.playerFailoverCountdownText)

        btnRetry = findViewById(R.id.btnRetry)
        btnNextChannel = findViewById(R.id.btnNextChannel)
        btnBack = findViewById(R.id.btnBack)

        playerControlsOverlay = findViewById(R.id.playerControlsOverlay)
        overlayChannelTitle = findViewById(R.id.overlayChannelTitle)
        overlayLiveBadge = findViewById(R.id.overlayLiveBadge)
        overlayTimeText = findViewById(R.id.overlayTimeText)
        overlaySeekRow = findViewById(R.id.overlaySeekRow)
        playerSeekBar = findViewById(R.id.playerSeekBar)
        btnGoLive = findViewById(R.id.btnGoLive)
        btnOverlayPlayPause = findViewById(R.id.btnOverlayPlayPause)
        btnVolumeDown = findViewById(R.id.btnVolumeDown)
        btnMuteToggle = findViewById(R.id.btnMuteToggle)
        btnVolumeUp = findViewById(R.id.btnVolumeUp)
        btnQualityMenu = findViewById(R.id.btnQualityMenu)
        btnChannelBrowser = findViewById(R.id.btnChannelBrowser)
        btnHideControls = findViewById(R.id.btnHideControls)

        channelBrowserPanel = findViewById(R.id.channelBrowserPanel)
        channelBrowserTitle = findViewById(R.id.channelBrowserTitle)
        btnBrowserFilter = findViewById(R.id.btnBrowserFilter)
        channelBrowserEmptyText = findViewById(R.id.channelBrowserEmptyText)
        channelBrowserRecyclerView = findViewById(R.id.channelBrowserRecyclerView)
    }

    private fun setupActionButtons() {
        btnRetry.setOnClickListener {
            cancelFailoverCountdown()
            errorOverlay.visibility = View.GONE
            failedChannelIndices.remove(currentIndex)
            consecutiveFailures = 0
            playerManager.retry()
        }

        btnNextChannel.setOnClickListener {
            cancelFailoverCountdown()
            switchToNextChannel()
        }

        btnBack.setOnClickListener {
            cancelFailoverCountdown()
            finish()
        }
    }

    private fun setupPlayerControlsOverlay() {
        btnOverlayPlayPause.setOnClickListener {
            playerManager.togglePlayPause()
            updateControlsOverlayState()
            scheduleControlsAutoHide()
        }
        findViewById<View>(R.id.btnOverlayPrevChannel).setOnClickListener {
            switchToPreviousChannel()
            scheduleControlsAutoHide()
        }
        findViewById<View>(R.id.btnOverlayNextChannel).setOnClickListener {
            switchToNextChannel()
            scheduleControlsAutoHide()
        }
        btnVolumeDown.setOnClickListener {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI
            )
            updateVolumeButtonLabels()
            scheduleControlsAutoHide()
        }
        btnVolumeUp.setOnClickListener {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_RAISE,
                AudioManager.FLAG_SHOW_UI
            )
            updateVolumeButtonLabels()
            scheduleControlsAutoHide()
        }
        btnMuteToggle.setOnClickListener {
            val isMuted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                if (isMuted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE,
                AudioManager.FLAG_SHOW_UI
            )
            updateVolumeButtonLabels()
            scheduleControlsAutoHide()
        }
        btnQualityMenu.setOnClickListener {
            showQualityMenu()
        }
        btnChannelBrowser.setOnClickListener {
            openChannelBrowser()
        }
        btnHideControls.setOnClickListener {
            hideControlsOverlay()
        }
        btnGoLive.setOnClickListener {
            playerManager.seekToLiveEdge()
            updateControlsOverlayState()
            scheduleControlsAutoHide()
        }
        playerSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val timeline = playerManager.getPlaybackTimelineState()
                    if (timeline.isSeekable && timeline.durationMs > 0) {
                        val targetMs = (timeline.durationMs * progress) / 1000L
                        playerManager.seekToPosition(targetMs)
                    }
                    scheduleControlsAutoHide()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                handler.removeCallbacks(hideControlsRunnable)
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                scheduleControlsAutoHide()
            }
        })
    }

    private fun setupChannelBrowser() {
        channelBrowserAdapter = PlayerChannelAdapter { selected ->
            val idx = channelUrls.indexOf(selected.streamUrl)
            if (idx != -1) {
                currentIndex = idx
            }
            currentChannelGroup = selected.group
            channelNameText.text = selected.name
            channelGroupText.text = selected.group
            closeChannelBrowser()
            hideControlsOverlay()
            failedChannelIndices.clear()
            consecutiveFailures = 0
            playerManager.play(selected.streamUrl)
            showChannelInfo()
        }
        channelBrowserRecyclerView.layoutManager = LinearLayoutManager(this)
        channelBrowserRecyclerView.adapter = channelBrowserAdapter

        btnBrowserFilter.setOnClickListener {
            browserFilterByGroup = !browserFilterByGroup
            refreshChannelBrowserList()
        }
    }

    private fun refreshChannelBrowserList() {
        if (fullCatalogue.isEmpty()) {
            val repo = PlaylistRepository(this)
            repo.loadFromCache()
            fullCatalogue = if (repo.channels.isNotEmpty()) {
                repo.channels
            } else {
                channelUrls.mapIndexed { index, url ->
                    Channel(
                        id = url,
                        name = channelNames.getOrElse(index) { "Channel ${index + 1}" },
                        logoUrl = "",
                        streamUrl = url,
                        group = currentChannelGroup
                    )
                }
            }
        }

        val canFilterGroup = currentChannelGroup.isNotBlank()
        val useGroupFilter = browserFilterByGroup && canFilterGroup
        btnBrowserFilter.text = if (useGroupFilter) currentChannelGroup else "All"
        btnBrowserFilter.visibility = if (canFilterGroup) View.VISIBLE else View.GONE

        val filtered = if (useGroupFilter) {
            fullCatalogue.filter { it.group.equals(currentChannelGroup, ignoreCase = true) }
        } else {
            fullCatalogue
        }

        val activeUrl = channelUrls.getOrElse(currentIndex) { "" }
        channelBrowserAdapter.submitList(filtered, activeUrl)
        channelBrowserEmptyText.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE

        val activeIdx = channelBrowserAdapter.indexOfActive()
        if (activeIdx >= 0) {
            channelBrowserRecyclerView.scrollToPosition(activeIdx)
        }
    }

    private fun openChannelBrowser() {
        handler.removeCallbacks(hideControlsRunnable)
        refreshChannelBrowserList()
        channelBrowserPanel.visibility = View.VISIBLE
        channelBrowserRecyclerView.post {
            channelBrowserRecyclerView.requestFocus()
        }
    }

    private fun closeChannelBrowser() {
        channelBrowserPanel.visibility = View.GONE
        if (playerControlsOverlay.visibility == View.VISIBLE) {
            btnChannelBrowser.requestFocus()
            scheduleControlsAutoHide()
        }
    }

    private fun showControlsOverlay() {
        updateControlsOverlayState()
        playerControlsOverlay.visibility = View.VISIBLE
        btnOverlayPlayPause.requestFocus()
        scheduleControlsAutoHide()
    }

    private fun hideControlsOverlay() {
        handler.removeCallbacks(hideControlsRunnable)
        playerControlsOverlay.visibility = View.GONE
    }

    private fun scheduleControlsAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, OVERLAY_HIDE_DELAY_MS)
    }

    private fun updateControlsOverlayState() {
        overlayChannelTitle.text = channelNames.getOrElse(currentIndex) { "Live TV" }
        btnOverlayPlayPause.text = if (playerView.player?.isPlaying == true) "Pause" else "Play"
        updateVolumeButtonLabels()

        val qualities = playerManager.getAvailableVideoQualities()
        val selectedQuality = qualities.firstOrNull { it.isSelected }?.label ?: "Auto"
        btnQualityMenu.text = "Quality: $selectedQuality"

        val timeline = playerManager.getPlaybackTimelineState()
        if (timeline.isSeekable && timeline.durationMs > 0L) {
            overlaySeekRow.visibility = View.VISIBLE
            playerSeekBar.max = 1000
            playerSeekBar.progress = ((timeline.currentPositionMs * 1000L) / timeline.durationMs)
                .toInt().coerceIn(0, 1000)
            btnGoLive.visibility = if (timeline.isBehindLiveEdge) View.VISIBLE else View.GONE
            overlayLiveBadge.visibility = if (timeline.isLive && !timeline.isBehindLiveEdge) View.VISIBLE else View.GONE
        } else {
            overlaySeekRow.visibility = View.GONE
            btnGoLive.visibility = View.GONE
            overlayLiveBadge.visibility = View.VISIBLE
        }
    }

    private fun updateVolumeButtonLabels() {
        val current = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val isMuted = audioManager.isStreamMute(AudioManager.STREAM_MUSIC) || current == 0
        val pct = (current * 100) / max
        btnMuteToggle.text = if (isMuted) "Unmute (0%)" else "Mute ($pct%)"
    }

    private fun showQualityMenu() {
        val qualities = playerManager.getAvailableVideoQualities()
        if (qualities.size <= 1) {
            isQualityDialogShowing = true
            AlertDialog.Builder(this)
                .setTitle("Video Quality")
                .setMessage("Manual quality selection is unavailable for this single-rendition stream.")
                .setPositiveButton("OK", null)
                .setOnDismissListener {
                    isQualityDialogShowing = false
                    scheduleControlsAutoHide()
                }
                .show()
            return
        }

        val labels = qualities.map { it.label }.toTypedArray()
        val checkedIndex = qualities.indexOfFirst { it.isSelected }.coerceAtLeast(0)
        isQualityDialogShowing = true
        AlertDialog.Builder(this)
            .setTitle("Video Quality")
            .setSingleChoiceItems(labels, checkedIndex) { dialog, which ->
                playerManager.selectVideoQuality(qualities[which])
                updateControlsOverlayState()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener {
                isQualityDialogShowing = false
                scheduleControlsAutoHide()
            }
            .show()
    }

    // --- TV D-pad Controls ---

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Prevent accidental double/rapid switches on held remote keys
        if (event != null && event.repeatCount > 0) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_CHANNEL_DOWN,
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
                KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_PAGE_DOWN -> return true
            }
        }

        // If error overlay is active and user interacts, cancel automatic failover countdown
        if (errorOverlay.visibility == View.VISIBLE) {
            cancelFailoverCountdown()
            when (keyCode) {
                KeyEvent.KEYCODE_BACK -> {
                    finish()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_LEFT,
                KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP,
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    switchToPreviousChannel()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    switchToNextChannel()
                    return true
                }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    currentFocus?.performClick()
                    return true
                }
            }
            return super.onKeyDown(keyCode, event)
        }

        if (channelBrowserPanel.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                closeChannelBrowser()
                return true
            }
            return super.onKeyDown(keyCode, event)
        }

        if (playerControlsOverlay.visibility == View.VISIBLE) {
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                hideControlsOverlay()
                return true
            }
            scheduleControlsAutoHide()
            return super.onKeyDown(keyCode, event)
        }

        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                playerManager.togglePlayPause()
                showControlsOverlay()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                playerManager.resume()
                true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                playerManager.pause()
                true
            }
            // Vertical navigation (remote Up/Down, Channel +/-) cycles channels sequentially like Tab
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_UP -> {
                switchToPreviousChannel()
                true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_DOWN -> {
                switchToNextChannel()
                true
            }
            // Horizontal navigation (Left/Right) also switches channels or shows/hides info
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                switchToPreviousChannel()
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> {
                switchToNextChannel()
                true
            }
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_MENU -> {
                if (channelInfoOverlay.visibility == View.VISIBLE) {
                    hideChannelInfo()
                } else {
                    showChannelInfo()
                }
                true
            }
            KeyEvent.KEYCODE_BACK -> {
                finish()
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    private fun switchToNextChannel() {
        if (channelUrls.isEmpty()) return
        cancelFailoverCountdown()
        currentIndex = (currentIndex + 1) % channelUrls.size
        playCurrentChannel()
    }

    private fun switchToPreviousChannel() {
        if (channelUrls.isEmpty()) return
        cancelFailoverCountdown()
        currentIndex = if (currentIndex > 0) currentIndex - 1 else channelUrls.size - 1
        playCurrentChannel()
    }

    private fun playCurrentChannel() {
        val url = channelUrls.getOrNull(currentIndex) ?: return
        val name = channelNames.getOrElse(currentIndex) { "Channel ${currentIndex + 1}" }

        cancelFailoverCountdown()
        errorOverlay.visibility = View.GONE
        bufferingOverlay.visibility = View.GONE

        updateChannelInfo(name, "")
        showChannelInfo()

        Log.i(TAG, "User switched to channel index $currentIndex: '$name'")
        playerManager.switchChannel(url, name)
    }

    private fun updateChannelInfo(name: String, group: String) {
        channelNameText.text = name
        channelGroupText.text = group
        channelGroupText.visibility = if (group.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun showChannelInfo() {
        channelInfoOverlay.visibility = View.VISIBLE
        handler.removeCallbacks(hideOverlayRunnable)
        handler.postDelayed(hideOverlayRunnable, OVERLAY_HIDE_DELAY_MS)
    }

    private fun hideChannelInfo() {
        channelInfoOverlay.visibility = View.GONE
        handler.removeCallbacks(hideOverlayRunnable)
    }

    // --- Automatic Failover ---

    private fun scheduleAutoFailoverIfEligible() {
        if (!isAutoFailoverEnabled || channelUrls.size <= 1) return

        failedChannelIndices.add(currentIndex)
        consecutiveFailures++

        if (consecutiveFailures > MAX_CONSECUTIVE_FAILOVERS) {
            Log.w(TAG, "Max consecutive failovers reached ($consecutiveFailures). Halting failover loop.")
            failoverCountdownText.visibility = View.GONE
            errorDiagnostics.append("\n(Stopped automatic failover after $MAX_CONSECUTIVE_FAILOVERS attempts)")
            return
        }

        if (failedChannelIndices.size >= channelUrls.size) {
            Log.w(TAG, "All ${channelUrls.size} channels in playlist have failed.")
            failoverCountdownText.visibility = View.GONE
            errorDiagnostics.append("\n(All channels in catalogue are currently unavailable)")
            return
        }

        // Find next eligible channel not yet failed
        val nextEligible = findNextEligibleChannelIndex()
        if (nextEligible != -1) {
            pendingFailoverTargetIndex = nextEligible
            failoverSecondsRemaining = FAILOVER_COUNTDOWN_SECONDS
            handler.removeCallbacks(failoverTickRunnable)
            handler.post(failoverTickRunnable)
        }
    }

    private fun findNextEligibleChannelIndex(): Int {
        for (i in 1 until channelUrls.size) {
            val candidate = (currentIndex + i) % channelUrls.size
            if (!failedChannelIndices.contains(candidate)) {
                return candidate
            }
        }
        return -1
    }

    private fun executeFailover() {
        if (pendingFailoverTargetIndex in channelUrls.indices) {
            Log.i(TAG, "Executing automatic failover to channel index $pendingFailoverTargetIndex")
            currentIndex = pendingFailoverTargetIndex
            pendingFailoverTargetIndex = -1
            playCurrentChannel()
        }
    }

    private fun cancelFailoverCountdown() {
        handler.removeCallbacks(failoverTickRunnable)
        failoverCountdownText.visibility = View.GONE
        pendingFailoverTargetIndex = -1
    }

    // --- PlayerManager.PlayerListener Callbacks ---

    override fun onStateChanged(state: PlaybackState, message: String) {
        when (state) {
            PlaybackState.CONNECTING -> {
                cancelFailoverCountdown()
                errorOverlay.visibility = View.GONE
                bufferingOverlay.visibility = View.VISIBLE
                bufferingStatusText.text = "Connecting to channel…"
                bufferingDetailText.text = message
            }
            PlaybackState.BUFFERING -> {
                cancelFailoverCountdown()
                errorOverlay.visibility = View.GONE
                bufferingOverlay.visibility = View.VISIBLE
                bufferingStatusText.text = getString(R.string.buffering)
                bufferingDetailText.text = message
            }
            PlaybackState.RECONNECTING -> {
                cancelFailoverCountdown()
                errorOverlay.visibility = View.GONE
                bufferingOverlay.visibility = View.VISIBLE
                bufferingStatusText.text = "Reconnecting…"
                bufferingDetailText.text = message
            }
            PlaybackState.PLAYING -> {
                cancelFailoverCountdown()
                bufferingOverlay.visibility = View.GONE
                errorOverlay.visibility = View.GONE
                consecutiveFailures = 0
                failedChannelIndices.remove(currentIndex)
            }
            PlaybackState.ERROR -> {
                bufferingOverlay.visibility = View.GONE
                errorOverlay.visibility = View.VISIBLE
            }
            PlaybackState.IDLE, PlaybackState.ENDED -> {
                bufferingOverlay.visibility = View.GONE
            }
        }
    }

    override fun onBuffering(isBuffering: Boolean) {
        bufferingOverlay.visibility = if (isBuffering) View.VISIBLE else View.GONE
    }

    override fun onPlaying() {
        cancelFailoverCountdown()
        bufferingOverlay.visibility = View.GONE
        errorOverlay.visibility = View.GONE
        consecutiveFailures = 0
        failedChannelIndices.remove(currentIndex)
    }

    override fun onError(errorInfo: PlaybackErrorInfo) {
        cancelFailoverCountdown()
        bufferingOverlay.visibility = View.GONE
        errorOverlay.visibility = View.VISIBLE

        errorTitle.text = when (errorInfo.category) {
            PlaybackErrorInfo.Category.NETWORK -> "Network Error"
            PlaybackErrorInfo.Category.TIMEOUT -> "Connection Timed Out"
            PlaybackErrorInfo.Category.UNSUPPORTED -> "Unsupported Format"
            PlaybackErrorInfo.Category.MALFORMED -> "Invalid Stream Data"
            PlaybackErrorInfo.Category.UNKNOWN -> "Channel Unavailable"
        }

        errorText.text = errorInfo.userFriendlyMessage

        val diag = buildString {
            append("Host: ${errorInfo.sanitizedHost}")
            if (errorInfo.httpStatusCode != null) {
                append(" | HTTP ${errorInfo.httpStatusCode}")
            }
            append(" | Code: ${errorInfo.errorCode}")
            val seconds = errorInfo.bufferingDurationMs / 1000
            if (seconds > 0) {
                append(" | Buffering: ${seconds}s")
            }
            if (errorInfo.retryAttempts > 0) {
                append(" | Retries: ${errorInfo.retryAttempts}")
            }
        }
        errorDiagnostics.text = diag

        // Focus retry button for TV remote
        btnRetry.post { btnRetry.requestFocus() }

        // Start bounded auto failover countdown
        scheduleAutoFailoverIfEligible()
    }

    override fun onError(message: String) {
        bufferingOverlay.visibility = View.GONE
        errorOverlay.visibility = View.VISIBLE
        errorText.text = message
        btnRetry.post { btnRetry.requestFocus() }
    }

    override fun onEnded() {
        Log.i(TAG, "Stream ended. Automatically switching to next channel.")
        switchToNextChannel()
    }

    // --- Lifecycle ---

    override fun onStart() {
        super.onStart()
        com.litetv.app.update.AppUpdateManager.isPlaybackActive = true
        playerManager.resume()
    }

    override fun onStop() {
        super.onStop()
        com.litetv.app.update.AppUpdateManager.isPlaybackActive = false
        cancelFailoverCountdown()
        playerManager.pause()
    }

    override fun onDestroy() {
        super.onDestroy()
        com.litetv.app.update.AppUpdateManager.isPlaybackActive = false
        cancelFailoverCountdown()
        handler.removeCallbacksAndMessages(null)
        playerManager.release()
    }
}
