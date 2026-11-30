package com.litetv.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.litetv.app.iptv.PlaylistRepository
import com.litetv.app.sdui.SduiConfigRepository
import com.litetv.app.update.AppUpdateManager
import com.litetv.app.update.AppUpdateStatus
import com.litetv.app.update.DownloadPhase
import com.litetv.app.update.DownloadProgress
import android.widget.ProgressBar
import kotlinx.coroutines.*
import java.text.SimpleDateFormat
import java.util.*

/**
 * Settings screen for playlist source management and update diagnostics.
 * Allows selecting pre-configured sources, entering a custom URL,
 * refreshing the playlist, inspecting catalogue diffs, and checking app binary updates.
 */
class SettingsActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "SettingsActivity"
        private val DEFAULT_SOURCES = listOf(
            "https://iptv-org.github.io/iptv/countries/in.m3u" to "IPTV-Org India",
            "https://iptv-org.github.io/iptv/categories/news.m3u" to "IPTV-Org News",
            "https://romaxa55.github.io/world_ip_tv/output/index.m3u" to "World IPTV"
        )
    }

    private fun getActiveSources(): List<Pair<String, String>> {
        val config = configRepository.getCachedOrDefault()
        val sduiSources = config.playlistSources
        return if (sduiSources.isNotEmpty()) {
            sduiSources.map { it.url to it.label }
        } else {
            DEFAULT_SOURCES
        }
    }

    private lateinit var playlistRepository: PlaylistRepository
    private lateinit var configRepository: SduiConfigRepository
    private lateinit var updateManager: AppUpdateManager

    private lateinit var customUrlInput: EditText
    private lateinit var lastUpdatedText: TextView
    private lateinit var channelCountText: TextView
    private lateinit var diffSummaryText: TextView
    private lateinit var configStatusText: TextView
    private lateinit var appVersionText: TextView
    private lateinit var updateStatusText: TextView
    private lateinit var sourceProgressContainer: View
    private lateinit var sourceProgressText: TextView
    private lateinit var sourceFeedbackText: TextView
    private lateinit var updateProgressContainer: View
    private lateinit var updateProgressBar: ProgressBar
    private lateinit var updateProgressText: TextView
    private lateinit var cancelUpdateButton: View
    private lateinit var checkUpdatesButton: View
    private var updateDownloadJob: Job? = null
    private var isSourceOperationInFlight = false
    private var initialFocusApplied = false

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        playlistRepository = PlaylistRepository(this)
        configRepository = SduiConfigRepository(this)
        updateManager = AppUpdateManager(this)

        customUrlInput = findViewById(R.id.customUrlInput)
        lastUpdatedText = findViewById(R.id.lastUpdated)
        channelCountText = findViewById(R.id.channelCount)
        diffSummaryText = findViewById(R.id.diffSummary)
        configStatusText = findViewById(R.id.configStatus)
        appVersionText = findViewById(R.id.appVersionText)
        updateStatusText = findViewById(R.id.updateStatusText)
        sourceProgressContainer = findViewById(R.id.sourceProgressContainer)
        sourceProgressText = findViewById(R.id.sourceProgressText)
        sourceFeedbackText = findViewById(R.id.sourceFeedbackText)
        updateProgressContainer = findViewById(R.id.updateProgressContainer)
        updateProgressBar = findViewById(R.id.updateProgressBar)
        updateProgressText = findViewById(R.id.updateProgressText)
        cancelUpdateButton = findViewById(R.id.cancelUpdateButton)
        checkUpdatesButton = findViewById(R.id.checkUpdatesButton)

        setupSourceButtons()
        setupRefreshButton()
        setupSduiConfigSection()
        setupAppUpdateSection()
        restoreCustomUrlIfActive()
        updateStatusDisplay()
        loadCachedCatalogueAndRefreshUi()
    }

    override fun onResume() {
        super.onResume()
        if (!initialFocusApplied) {
            applyInitialSourceFocus()
        }
    }

    private fun applyInitialSourceFocus() {
        val firstVisibleSource = listOf(
            R.id.sourceIptvOrgIndia,
            R.id.sourceIptvOrgNews,
            R.id.sourceWorldIptv
        ).firstNotNullOfOrNull { id ->
            findViewById<View>(id)?.takeIf { it.visibility == View.VISIBLE }
        } ?: return

        firstVisibleSource.viewTreeObserver.addOnGlobalLayoutListener(
            object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                override fun onGlobalLayout() {
                    firstVisibleSource.viewTreeObserver.removeOnGlobalLayoutListener(this)
                    if (!initialFocusApplied && currentFocus == null) {
                        initialFocusApplied = firstVisibleSource.requestFocus()
                    }
                }
            }
        )
        firstVisibleSource.post {
            if (!initialFocusApplied) {
                initialFocusApplied = firstVisibleSource.requestFocus()
            }
        }
    }

    private fun loadCachedCatalogueAndRefreshUi() {
        scope.launch {
            withContext(Dispatchers.IO) {
                playlistRepository.loadFromCache()
            }
            updateStatusDisplay()
            updateAllSourceHighlights()
        }
    }

    private fun setupSourceButtons() {
        val slots = SettingsSourceHelper.resolvePresetSlots(getActiveSources(), maxSlots = 3)
        val cardConfigs = listOf(
            Triple(R.id.sourceIptvOrgIndia, R.id.sourceIptvOrgIndiaLabel, R.id.sourceIptvOrgIndiaStatus),
            Triple(R.id.sourceIptvOrgNews, R.id.sourceIptvOrgNewsLabel, R.id.sourceIptvOrgNewsStatus),
            Triple(R.id.sourceWorldIptv, R.id.sourceWorldIptvLabel, R.id.sourceWorldIptvStatus)
        )

        for (i in cardConfigs.indices) {
            val (cardId, labelId, _) = cardConfigs[i]
            val cardView = findViewById<View>(cardId) ?: continue
            val source = slots.getOrNull(i)
            if (source != null) {
                cardView.visibility = View.VISIBLE
                findViewById<TextView>(labelId)?.text = source.second
                cardView.setOnClickListener {
                    selectSource(source.first, source.second)
                }
                updateSourceHighlight(cardId, source.first)
            } else {
                cardView.visibility = View.GONE
                cardView.setOnClickListener(null)
            }
        }

        // Custom URL source apply button
        val applyCustomUrl = {
            val url = customUrlInput.text.toString().trim()
            if (url.isNotEmpty() && (url.startsWith("https://") || url.startsWith("http://"))) {
                selectSource(url, "Custom")
            } else {
                Toast.makeText(this, "Enter a valid HTTP(S) URL", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnApplyCustomUrl)?.setOnClickListener {
            applyCustomUrl()
        }
        customUrlInput.setOnEditorActionListener { _, _, _ ->
            applyCustomUrl()
            true
        }
    }

    private fun setupRefreshButton() {
        findViewById<View>(R.id.refreshButton)?.setOnClickListener {
            refreshPlaylist()
        }
    }

    private fun setupSduiConfigSection() {
        findViewById<View>(R.id.refreshConfigButton)?.setOnClickListener {
            syncRemoteSduiConfig()
        }
    }

    private fun syncRemoteSduiConfig() {
        scope.launch {
            Toast.makeText(this@SettingsActivity, "Fetching latest SDUI config from GitHub…", Toast.LENGTH_SHORT).show()
            val newConfig = withContext(Dispatchers.IO) {
                configRepository.fetchRemoteConfig(force = true)
            }
            if (newConfig != null) {
                Toast.makeText(
                    this@SettingsActivity,
                    "SDUI config updated (v${newConfig.schemaVersion}, ${newConfig.sections.size} sections)",
                    Toast.LENGTH_LONG
                ).show()
            } else {
                Toast.makeText(this@SettingsActivity, "SDUI config check completed: ${configRepository.lastSyncStatus}", Toast.LENGTH_SHORT).show()
            }
            updateStatusDisplay()
        }
    }

    private fun setupAppUpdateSection() {
        appVersionText.text = "Installed: v${updateManager.currentVersionName} (Build ${updateManager.currentVersionCode})"
        updateStatusText.text = "Status: Ready"

        checkUpdatesButton.setOnClickListener {
            checkForAppUpdates()
        }
        cancelUpdateButton.setOnClickListener {
            updateDownloadJob?.cancel()
        }
    }

    private fun selectSource(url: String, name: String) {
        if (isSourceOperationInFlight) return
        scope.launch {
            setSourceOperationInFlight(true, "Loading playlist from $name…")
            sourceFeedbackText.visibility = View.GONE
            try {
                val success = playlistRepository.switchSource(url)
                if (success) {
                    showSourceFeedback(
                        "Loaded ${playlistRepository.channels.size} channels from $name.",
                        isError = false
                    )
                    updateAllSourceHighlights()
                } else {
                    val reason = playlistRepository.lastSyncResult?.message ?: "Network or parse error"
                    showSourceFeedback(
                        "Failed to load $name ($reason). Previous source kept — select again or press Refresh to retry.",
                        isError = true
                    )
                }
                updateStatusDisplay()
            } finally {
                setSourceOperationInFlight(false)
            }
        }
    }

    private fun refreshPlaylist() {
        if (isSourceOperationInFlight) return
        scope.launch {
            setSourceOperationInFlight(true, "Refreshing active playlist…")
            sourceFeedbackText.visibility = View.GONE
            try {
                val result = playlistRepository.syncCatalogue(force = true)
                if (result.success) {
                    showSourceFeedback(
                        "Catalogue updated: ${playlistRepository.channels.size} channels.",
                        isError = false
                    )
                } else {
                    showSourceFeedback(
                        "Refresh failed (${result.message}). Press Refresh to retry.",
                        isError = true
                    )
                }
                updateStatusDisplay()
            } finally {
                setSourceOperationInFlight(false)
            }
        }
    }

    private fun setSourceOperationInFlight(inFlight: Boolean, message: String? = null) {
        isSourceOperationInFlight = inFlight
        sourceProgressContainer.visibility = if (inFlight) View.VISIBLE else View.GONE
        if (message != null) {
            sourceProgressText.text = message
        }

        val interactiveIds = listOf(
            R.id.sourceIptvOrgIndia,
            R.id.sourceIptvOrgNews,
            R.id.sourceWorldIptv,
            R.id.btnApplyCustomUrl,
            R.id.refreshButton
        )
        for (id in interactiveIds) {
            findViewById<View>(id)?.isEnabled = !inFlight
        }
        customUrlInput.isEnabled = !inFlight
    }

    private fun showSourceFeedback(message: String, isError: Boolean) {
        sourceFeedbackText.text = message
        sourceFeedbackText.setTextColor(
            getColor(if (isError) R.color.accent else R.color.text_secondary)
        )
        sourceFeedbackText.visibility = View.VISIBLE
    }

    private fun checkForAppUpdates() {
        if (updateDownloadJob?.isActive == true) return
        scope.launch {
            checkUpdatesButton.isEnabled = false
            updateStatusText.text = "Status: Checking for updates…"
            val config = withContext(Dispatchers.IO) {
                configRepository.fetchRemoteConfig(force = true)
            }
            if (config == null) {
                updateStatusText.text = "Status: Update check failed — press Check for Application Updates to retry"
                checkUpdatesButton.isEnabled = true
                return@launch
            }

            when (val status = updateManager.checkUpdate(config.appUpdate)) {
                is AppUpdateStatus.UpdateAvailable -> {
                    val mandatoryNote = if (status.isMandatory) {
                        "\n\nThis update is required to continue using all features."
                    } else {
                        ""
                    }
                    updateStatusText.text = "Status: New version available (v${status.config.latestVersionName})"
                    checkUpdatesButton.isEnabled = true
                    AlertDialog.Builder(this@SettingsActivity)
                        .setTitle(if (status.isMandatory) "Required Update Available" else "Update Available")
                        .setMessage(
                            "Installed: v${status.currentVersionName} (Build ${status.currentVersionCode})\n" +
                            "Available: v${status.config.latestVersionName} (Build ${status.config.latestVersionCode})\n\n" +
                            "${status.config.releaseNotes}$mandatoryNote"
                        )
                        .setPositiveButton("Download and Install") { _, _ ->
                            if (!status.config.apkDownloadUrl.isNullOrEmpty()) {
                                startApkDownload(status.config)
                            } else {
                                updateManager.openUpdateChannel(this@SettingsActivity, status.config.updateUrl)
                            }
                        }
                        .setNegativeButton(if (status.isMandatory) "Exit App" else "Later") { _, _ ->
                            if (status.isMandatory) {
                                finishAffinity()
                            }
                        }
                        .setCancelable(!status.isMandatory)
                        .show()
                }
                is AppUpdateStatus.UpToDate -> {
                    updateStatusText.text = "Status: Up to date (v${updateManager.currentVersionName})"
                    checkUpdatesButton.isEnabled = true
                }
                is AppUpdateStatus.Error -> {
                    updateStatusText.text = "Status: Check failed (${status.message}) — press Check to retry"
                    checkUpdatesButton.isEnabled = true
                }
            }
            updateStatusDisplay()
        }
    }

    private fun startApkDownload(config: com.litetv.app.sdui.AppUpdateConfig) {
        if (updateDownloadJob?.isActive == true) return
        checkUpdatesButton.isEnabled = false
        updateProgressContainer.visibility = View.VISIBLE
        updateProgressBar.isIndeterminate = true
        updateProgressText.text = "Downloading…"

        updateDownloadJob = scope.launch {
            try {
                val dlResult = updateManager.downloadAndInstallApk(
                    activity = this@SettingsActivity,
                    config = config,
                    onProgressUpdate = { progress -> renderDownloadProgress(progress) }
                )
                if (dlResult.isSuccess) {
                    updateStatusText.text = "Status: Ready to install — follow system installer prompt"
                } else {
                    val msg = dlResult.exceptionOrNull()?.message ?: "Download failed"
                    updateStatusText.text = "Status: Update failed ($msg) — press Check for Application Updates to retry"
                }
            } catch (_: CancellationException) {
                updateStatusText.text = "Status: Update cancelled — press Check for Application Updates to retry"
            } finally {
                updateProgressContainer.visibility = View.GONE
                checkUpdatesButton.isEnabled = true
                updateDownloadJob = null
            }
        }
    }

    private fun renderDownloadProgress(progress: DownloadProgress) {
        when (progress.phase) {
            DownloadPhase.DOWNLOADING -> {
                val pct = progress.percent
                if (pct != null) {
                    updateProgressBar.isIndeterminate = false
                    updateProgressBar.progress = pct
                    val dlMb = String.format(Locale.US, "%.1f", progress.downloadedBytes / (1024f * 1024f))
                    val totalMb = String.format(Locale.US, "%.1f", progress.totalBytes / (1024f * 1024f))
                    updateProgressText.text = "Downloading: $pct% ($dlMb / $totalMb MB)"
                } else {
                    updateProgressBar.isIndeterminate = true
                    val dlMb = String.format(Locale.US, "%.1f", progress.downloadedBytes / (1024f * 1024f))
                    updateProgressText.text = "Downloading: $dlMb MB (size unknown)"
                }
            }
            DownloadPhase.VERIFYING -> {
                updateProgressBar.isIndeterminate = true
                updateProgressText.text = "Verifying APK integrity…"
            }
            DownloadPhase.READY_TO_INSTALL -> {
                updateProgressBar.isIndeterminate = false
                updateProgressBar.progress = 100
                updateProgressText.text = "Ready to install"
            }
        }
    }

    private fun updateStatusDisplay() {
        val lastRefresh = playlistRepository.lastRefreshTime
        if (lastRefresh > 0) {
            val dateFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
            lastUpdatedText.text = getString(R.string.last_updated, dateFormat.format(Date(lastRefresh)))
        } else {
            lastUpdatedText.text = getString(R.string.last_updated, "Never")
        }

        val count = playlistRepository.channels.size
        channelCountText.text = SettingsSourceHelper.formatChannelCountStatus(
            channelCount = count,
            lastRefreshTime = lastRefresh,
            formattedCount = getString(R.string.channel_count, count)
        )

        // Diff & Config Diagnostics
        diffSummaryText.text = if (count == 0 && lastRefresh == 0L) {
            "Last Sync Diff: Not synced yet"
        } else {
            "Last Sync Diff: ${playlistRepository.lastDiffSummary}"
        }
        configStatusText.text = "SDUI Config: ${configRepository.lastSyncStatus}"
    }

    private fun restoreCustomUrlIfActive() {
        val activeUrl = playlistRepository.activeSourceUrl
        val presetSlots = SettingsSourceHelper.resolvePresetSlots(getActiveSources(), maxSlots = 3)
        if (SettingsSourceHelper.isCustomSourceActive(activeUrl, presetSlots)) {
            if (customUrlInput.text.isNullOrBlank()) {
                customUrlInput.setText(activeUrl)
            }
        }
    }

    private fun updateAllSourceHighlights() {
        val slots = SettingsSourceHelper.resolvePresetSlots(getActiveSources(), maxSlots = 3)
        val cardIds = listOf(R.id.sourceIptvOrgIndia, R.id.sourceIptvOrgNews, R.id.sourceWorldIptv)
        for (i in cardIds.indices) {
            val source = slots.getOrNull(i)
            if (source != null) {
                updateSourceHighlight(cardIds[i], source.first)
            }
        }

        val customStatusView = findViewById<TextView>(R.id.sourceCustomStatus)
        val activeUrl = playlistRepository.activeSourceUrl
        if (SettingsSourceHelper.isCustomSourceActive(activeUrl, slots)) {
            customStatusView?.text = "● Active"
            customStatusView?.setTextColor(getColor(R.color.accent))
            if (customUrlInput.text.isNullOrBlank()) {
                customUrlInput.setText(activeUrl)
            }
        } else {
            customStatusView?.text = ""
        }
    }

    private fun updateSourceHighlight(viewId: Int, sourceUrl: String) {
        if (findViewById<View>(viewId) == null) return
        val statusView = when (viewId) {
            R.id.sourceIptvOrgIndia -> findViewById<TextView>(R.id.sourceIptvOrgIndiaStatus)
            R.id.sourceIptvOrgNews -> findViewById<TextView>(R.id.sourceIptvOrgNewsStatus)
            R.id.sourceWorldIptv -> findViewById<TextView>(R.id.sourceWorldIptvStatus)
            else -> null
        }

        if (playlistRepository.activeSourceUrl == sourceUrl) {
            statusView?.text = "● Active"
            statusView?.setTextColor(getColor(R.color.accent))
        } else {
            statusView?.text = ""
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}

internal object SettingsSourceHelper {
    fun resolvePresetSlots(
        sources: List<Pair<String, String>>,
        maxSlots: Int = 3
    ): List<Pair<String, String>?> {
        return List(maxSlots) { index -> sources.getOrNull(index) }
    }

    fun isCustomSourceActive(
        activeUrl: String,
        presetSlots: List<Pair<String, String>?>
    ): Boolean {
        if (activeUrl.isBlank()) return false
        return presetSlots.filterNotNull().none { it.first == activeUrl }
    }

    fun formatChannelCountStatus(
        channelCount: Int,
        lastRefreshTime: Long,
        formattedCount: String
    ): String {
        return if (channelCount == 0 && lastRefreshTime == 0L) {
            "Channels: Not loaded yet"
        } else {
            formattedCount
        }
    }
}

