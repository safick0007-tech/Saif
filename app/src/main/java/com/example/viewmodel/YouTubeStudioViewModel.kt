package com.example.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.ai.JarvisAiEngine
import com.example.core.ytstudio.ChannelBrandingKit
import com.example.core.ytstudio.PeakPublishSlot
import com.example.core.ytstudio.StudioSubTab
import com.example.core.ytstudio.StudioVideoFormat
import com.example.core.ytstudio.VideoCriticReport
import com.example.core.ytstudio.VideoViralRemakePack
import com.example.core.ytstudio.ViralBlueprintPayload
import com.example.core.ytstudio.ViralMessageType
import com.example.core.ytstudio.ViralVideoTrendItem
import com.example.core.ytstudio.YouTubeChannelProfile
import com.example.core.ytstudio.YouTubeChannelProfileStore
import com.example.core.ytstudio.YouTubeDirectPublishHelper
import com.example.core.ytstudio.YouTubeStudioScheduler
import com.example.core.ytstudio.YouTubeViralStudioEngine
import com.example.data.AssistantSettings
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import com.example.data.PermanentKeyStore
import com.example.data.YouTubeScheduledUploadEntity
import com.example.data.YouTubeViralMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "YouTubeStudioVM"

data class SchedulerDraftState(
    val videoUriString: String = "",
    val videoDisplayName: String = "",
    val title: String = "",
    val description: String = "",
    val tagsCsv: String = "",
    val format: StudioVideoFormat = StudioVideoFormat.SHORTS,
    val visibilityMode: String = "SCHEDULED", // SCHEDULED or UNLISTED (recommended over instant Public)
    val selectedSlotId: String = "",
    val selectedTimeMillis: Long = System.currentTimeMillis() + 3_600_000L,
    val selectedPeakReasonBn: String = ""
)

data class YouTubeStudioUiState(
    val selectedSubTab: StudioSubTab = StudioSubTab.INBOX,
    val profile: YouTubeChannelProfile = YouTubeChannelProfile(),
    val isOnline: Boolean = true,
    val isScanningTrends: Boolean = false,
    val trendingVideos: List<ViralVideoTrendItem> = emptyList(),
    val isGeneratingBlueprint: Boolean = false,
    val activeBlueprint: ViralBlueprintPayload? = null,
    val blueprintTopicInput: String = "",
    val blueprintFormat: StudioVideoFormat = StudioVideoFormat.SHORTS,
    val isReviewingVideo: Boolean = false,
    val pickedVideoUri: String = "",
    val pickedVideoName: String = "",
    val videoGoalNote: String = "",
    val activeVideoReport: VideoCriticReport? = null,
    val isGeneratingVideoRemake: Boolean = false,
    val activeVideoRemake: VideoViralRemakePack? = null,
    val isGeneratingChannelKit: Boolean = false,
    val channelNicheInput: String = "",
    val activeChannelKit: ChannelBrandingKit? = null,
    val peakSlots: List<PeakPublishSlot> = emptyList(),
    val schedulerDraft: SchedulerDraftState = SchedulerDraftState(),
    val statusBanner: String? = null
)

class YouTubeStudioViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val database = JarvisDatabase.getInstance(appContext)
    private val preferences = JarvisPreferences(appContext)
    private val repository = JarvisRepository(database, preferences)
    private val aiEngine = JarvisAiEngine()
    private val studioEngine = YouTubeViralStudioEngine(aiEngine)

    val viralMessages: StateFlow<List<YouTubeViralMessageEntity>> = repository.ytViralMessages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val unreadViralCount: StateFlow<Int> = repository.ytUnreadViralCount.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = 0
    )

    val scheduledUploads: StateFlow<List<YouTubeScheduledUploadEntity>> = repository.ytScheduledUploads.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    @Volatile
    private var initialProfile = YouTubeChannelProfile()
    private val initialSlots = studioEngine.recommendBestPeakSlots(StudioVideoFormat.SHORTS)

    private val _uiState = MutableStateFlow(
        YouTubeStudioUiState(
            profile = initialProfile,
            isOnline = true,
            blueprintTopicInput = initialProfile.niche,
            channelNicheInput = initialProfile.niche,
            peakSlots = initialSlots,
            schedulerDraft = SchedulerDraftState(
                format = StudioVideoFormat.SHORTS,
                selectedSlotId = initialSlots.firstOrNull()?.id.orEmpty(),
                selectedTimeMillis = initialSlots.firstOrNull()?.triggerAtMillis
                    ?: (System.currentTimeMillis() + 3_600_000L),
                selectedPeakReasonBn = initialSlots.firstOrNull()?.reasonBn.orEmpty()
            )
        )
    )
    val uiState: StateFlow<YouTubeStudioUiState> = _uiState.asStateFlow()

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    init {
        viewModelScope.launch {
            repository.settings.collect { latest ->
                aiEngine.updateRuntimeConfig(latest)
            }
        }
        // Hydrate SharedPreferences, AlarmManager, ConnectivityManager & catch-up scan off main thread
        // so MainActivity never stalls SurfaceSyncGroup during initial frame composition.
        viewModelScope.launch(Dispatchers.IO) {
            aiEngine.preloadPermanentKey(
                PermanentKeyStore.getGeminiApiKey(appContext),
                PermanentKeyStore.getDirectGeminiModel(appContext)
            )
            val loadedProfile = YouTubeChannelProfileStore.load(appContext)
            initialProfile = loadedProfile
            val online = YouTubeStudioScheduler.isNetworkOnline(appContext)
            _uiState.update { current ->
                current.copy(
                    profile = loadedProfile,
                    isOnline = online,
                    blueprintTopicInput = current.blueprintTopicInput.ifBlank { loadedProfile.niche },
                    channelNicheInput = current.channelNicheInput.ifBlank { loadedProfile.niche }
                )
            }
            YouTubeStudioScheduler.ensureChannel(appContext)
            if (loadedProfile.autoRadarEnabled) {
                YouTubeStudioScheduler.scheduleNextAutoRadar(appContext, loadedProfile)
            }
            registerNetworkMonitor()
            ensureWelcomeMessageIfEmpty()
            maybeAutoCatchUpScan()
        }
    }

    private fun registerNetworkMonitor() {
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            connectivityManager = cm
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !_uiState.value.isOnline
                    _uiState.update { it.copy(isOnline = true) }
                    if (wasOffline) {
                        viewModelScope.launch { maybeAutoCatchUpScan(forceIfPending = true) }
                    }
                }

                override fun onLost(network: Network) {
                    val stillOnline = YouTubeStudioScheduler.isNetworkOnline(appContext)
                    _uiState.update { it.copy(isOnline = stillOnline) }
                }

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    val wasOffline = !_uiState.value.isOnline
                    _uiState.update { it.copy(isOnline = validated) }
                    if (validated && wasOffline) {
                        viewModelScope.launch { maybeAutoCatchUpScan(forceIfPending = true) }
                    }
                }
            }
            networkCallback = cb
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
        }.onFailure {
            Log.w(TAG, "Network callback unavailable: ${it.message}")
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching {
            networkCallback?.let { connectivityManager?.unregisterNetworkCallback(it) }
        }
    }

    private suspend fun ensureWelcomeMessageIfEmpty() {
        val current = repository.ytViralMessages.first()
        if (current.isEmpty()) {
            repository.insertYouTubeViralMessage(
                YouTubeViralMessageEntity(
                    messageType = ViralMessageType.VIRAL_ALERT.name,
                    headline = "🚀 JARVIS YouTube Viral Studio চালু হয়েছে!",
                    summaryBn = "আপনার চ্যানেলের নিশ সেট করে 'এখনই ভাইরাল স্ক্যান' চাপুন—Jarvis লাইভ ইউটিউব চেক করে A-to-Z AI প্রম্পট, স্ক্রিপ্ট ও সেরা সিডিউল সময় পাঠাবে।",
                    bodyDetailBn = "এই ইনবক্সে Jarvis অটোমেটিক ভাইরাল ট্রেন্ড অ্যালার্ট পাঠাবে। ফোন অফলাইন থাকলেও আগে আসা সব মেসেজ ও প্রম্পট এখানে সেভ থাকবে, আর অনলাইনে আসলেই নতুন ট্রেন্ড অটো-সিঙ্ক হবে।",
                    topicQuery = initialProfile.niche,
                    isRead = false,
                    isFromAutoRadar = true
                )
            )
        }
    }

    private suspend fun maybeAutoCatchUpScan(forceIfPending: Boolean = false) {
        val profile = YouTubeChannelProfileStore.load(appContext)
        if (!profile.autoRadarEnabled) return
        if (!YouTubeStudioScheduler.isNetworkOnline(appContext)) {
            if (profile.lastScanMillis == 0L) {
                YouTubeChannelProfileStore.markPendingOfflineSync(appContext, true)
                _uiState.update { it.copy(profile = YouTubeChannelProfileStore.load(appContext)) }
            }
            return
        }
        val intervalMs = profile.scanIntervalHours.coerceIn(1, 24) * 3_600_000L
        val elapsed = System.currentTimeMillis() - profile.lastScanMillis
        val needsScan = (forceIfPending && profile.pendingOfflineSync) ||
            profile.lastScanMillis == 0L ||
            elapsed >= intervalMs
        if (needsScan && !_uiState.value.isScanningTrends) {
            scanLiveViralTrends(isAutoRadar = true, speakCallback = null)
        }
    }

    fun selectSubTab(tab: StudioSubTab) {
        _uiState.update { it.copy(selectedSubTab = tab) }
        if (tab == StudioSubTab.INBOX) {
            markAllMessagesRead()
        } else if (tab == StudioSubTab.SCHEDULER) {
            refreshPeakSlots(_uiState.value.schedulerDraft.format)
        }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(statusBanner = null) }
    }

    fun saveChannelProfile(
        channelName: String,
        niche: String,
        format: StudioVideoFormat,
        autoRadarEnabled: Boolean,
        scanIntervalHours: Int
    ) {
        val updated = _uiState.value.profile.copy(
            channelName = channelName.trim(),
            niche = niche.trim().ifBlank { "বাংলা AI গল্প ও ফ্যাক্টস" },
            format = format,
            autoRadarEnabled = autoRadarEnabled,
            scanIntervalHours = scanIntervalHours.coerceIn(1, 24)
        )
        YouTubeChannelProfileStore.save(appContext, updated)
        YouTubeStudioScheduler.scheduleNextAutoRadar(appContext, updated)
        _uiState.update {
            it.copy(
                profile = updated,
                blueprintTopicInput = updated.niche,
                channelNicheInput = updated.niche,
                statusBanner = if (updated.autoRadarEnabled) {
                    "চ্যানেল প্রোফাইল সেভ হয়েছে • প্রতি ${updated.scanIntervalHours} ঘণ্টায় অটো ভাইরাল রাডার চালু!"
                } else {
                    "চ্যানেল প্রোফাইল সেভ হয়েছে (অটো রাডার বন্ধ)।"
                }
            )
        }
    }

    fun scanLiveViralTrends(
        isAutoRadar: Boolean = false,
        speakCallback: ((String) -> Unit)? = null
    ) {
        if (_uiState.value.isScanningTrends) return
        val online = YouTubeStudioScheduler.isNetworkOnline(appContext)
        _uiState.update { it.copy(isOnline = online) }
        if (!online) {
            YouTubeChannelProfileStore.markPendingOfflineSync(appContext, true)
            _uiState.update {
                it.copy(
                    profile = YouTubeChannelProfileStore.load(appContext),
                    statusBanner = "ফোন এখন অফলাইন — সেভ করা সব মেসেজ নিচে আছে। নেট চালু হলেই Jarvis অটো-স্ক্যান করে মেসেজ পাঠাবে!"
                )
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isScanningTrends = true, statusBanner = null) }
            try {
                val settings = currentSettingsOrNull()
                val profile = _uiState.value.profile
                val result = studioEngine.scanLiveViralTrends(
                    profile = profile,
                    settings = settings,
                    isAutoRadar = isAutoRadar
                )
                repository.insertYouTubeViralMessage(result.inboxMessage)
                YouTubeChannelProfileStore.markScannedNow(appContext)
                val refreshedProfile = YouTubeChannelProfileStore.load(appContext)
                _uiState.update {
                    it.copy(
                        isScanningTrends = false,
                        profile = refreshedProfile,
                        trendingVideos = result.trendingVideos,
                        activeBlueprint = result.recommendedBlueprint,
                        statusBanner = "🔥 ${result.trendingVideos.size}টি লাইভ ভাইরাল ভিডিও স্ক্যান সম্পন্ন — নতুন মেসেজ ইনবক্সে পাঠানো হয়েছে!"
                    )
                }
                if (!isAutoRadar) {
                    speakCallback?.invoke(
                        result.recommendedBlueprint.voiceSummaryBn.ifBlank {
                            "স্যার, ইউটিউবের লাইভ ভাইরাল ট্রেন্ড স্ক্যান করে আপনার ইনবক্সে নতুন ভিডিও আইডিয়া ও এ-আই প্রম্পট পাঠিয়ে দিয়েছি।"
                        }
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Viral scan failed: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isScanningTrends = false,
                        statusBanner = "ভাইরাল স্ক্যান করতে সমস্যা হয়েছে: ${e.message ?: "নেটওয়ার্ক চেক করুন"}"
                    )
                }
            }
        }
    }

    fun updateBlueprintInput(topic: String, format: StudioVideoFormat? = null) {
        _uiState.update {
            it.copy(
                blueprintTopicInput = topic,
                blueprintFormat = format ?: it.blueprintFormat
            )
        }
    }

    fun generateAtoZBlueprint(
        topicOverride: String? = null,
        formatOverride: StudioVideoFormat? = null,
        speakCallback: ((String) -> Unit)? = null
    ) {
        if (_uiState.value.isGeneratingBlueprint) return
        val topic = (topicOverride ?: _uiState.value.blueprintTopicInput).trim()
            .ifBlank { _uiState.value.profile.niche }
        val format = formatOverride ?: _uiState.value.blueprintFormat

        _uiState.update {
            it.copy(
                selectedSubTab = StudioSubTab.AI_PROMPT,
                blueprintTopicInput = topic,
                blueprintFormat = format,
                isGeneratingBlueprint = true,
                statusBanner = null
            )
        }

        viewModelScope.launch {
            try {
                val settings = currentSettingsOrNull()
                val blueprint = studioEngine.generateAtoZBlueprint(
                    topic = topic,
                    format = format,
                    channelName = _uiState.value.profile.channelName,
                    settings = settings
                )
                repository.insertYouTubeViralMessage(
                    YouTubeViralMessageEntity(
                        messageType = ViralMessageType.BLUEPRINT.name,
                        headline = "🎬 A-to-Z AI প্রম্পট রেডি: ${blueprint.topicTitle.take(44)}",
                        summaryBn = blueprint.hook3SecBn.ifBlank { blueprint.whyViralBn },
                        bodyDetailBn = "AI প্রম্পট (${blueprint.aiVideoPrompts.size}টি দৃশ্য) • সেরা টাইটেল: ${blueprint.titles.firstOrNull().orEmpty()} • সময়: ${blueprint.bestTimeLabelBn}",
                        topicQuery = blueprint.topicTitle,
                        payloadJson = blueprint.toJson(),
                        isRead = true,
                        isFromAutoRadar = false
                    )
                )
                _uiState.update {
                    it.copy(
                        isGeneratingBlueprint = false,
                        activeBlueprint = blueprint,
                        statusBanner = "✨ A-to-Z AI ভিডিও প্রম্পট, বাংলা স্ক্রিপ্ট ও SEO প্যাক তৈরি হয়েছে!"
                    )
                }
                speakCallback?.invoke(
                    blueprint.voiceSummaryBn.ifBlank {
                        "স্যার, $topic-এর জন্য সম্পূর্ণ এ-আই ভিডিও প্রম্পট, বাংলা স্ক্রিপ্ট এবং ভাইরাল টাইটেল তৈরি করে দিয়েছি।"
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Blueprint generation failed", e)
                _uiState.update {
                    it.copy(
                        isGeneratingBlueprint = false,
                        statusBanner = "প্রম্পট তৈরি করা যায়নি: ${e.message}"
                    )
                }
            }
        }
    }

    fun openBlueprintFromInbox(message: YouTubeViralMessageEntity) {
        viewModelScope.launch {
            repository.markYouTubeMessageRead(message.id)
        }
        val payload = ViralBlueprintPayload.fromJson(message.payloadJson)
        if (payload != null) {
            _uiState.update {
                it.copy(
                    activeBlueprint = payload,
                    blueprintTopicInput = payload.topicTitle,
                    blueprintFormat = payload.format,
                    selectedSubTab = StudioSubTab.AI_PROMPT
                )
            }
        } else if (message.topicQuery.isNotBlank()) {
            generateAtoZBlueprint(topicOverride = message.topicQuery)
        }
    }

    fun onVideoPickedForCritic(uri: Uri) {
        // Persist read permission if available so scheduled publish works later too
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Selected_Video.mp4" } ?: "Selected_Video.mp4"
        _uiState.update {
            it.copy(
                pickedVideoUri = uri.toString(),
                pickedVideoName = name,
                activeVideoReport = null,
                activeVideoRemake = null,
                statusBanner = "ভিডিও সিলেক্ট হয়েছে: $name — এখন 'ভিডিও চেক করে ভুল-ঠিক ও গাইডলাইন দিন' চাপুন।"
            )
        }
    }

    fun updateVideoGoalNote(note: String) {
        _uiState.update { it.copy(videoGoalNote = note) }
    }

    fun analyzePickedVideo(speakCallback: ((String) -> Unit)? = null) {
        val uriStr = _uiState.value.pickedVideoUri
        if (uriStr.isBlank()) {
            _uiState.update { it.copy(statusBanner = "প্রথমে গ্যালারি থেকে আপনার বানানো ভিডিওটি সিলেক্ট করুন।") }
            return
        }
        if (_uiState.value.isReviewingVideo) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isReviewingVideo = true,
                    activeVideoRemake = null,
                    statusBanner = null
                )
            }
            try {
                val settings = currentSettingsOrNull()
                val report = studioEngine.reviewUserVideo(
                    context = appContext,
                    videoUri = Uri.parse(uriStr),
                    userGoalNote = _uiState.value.videoGoalNote,
                    settings = settings
                )
                repository.insertYouTubeViralMessage(
                    YouTubeViralMessageEntity(
                        messageType = ViralMessageType.VIDEO_REVIEW.name,
                        headline = "🎥 ভিডিও রিভিউ (${report.overallScore}/100): ${report.videoName.take(32)}",
                        summaryBn = report.viralPotentialLabelBn,
                        bodyDetailBn = buildString {
                            append("ভুল ও সংশোধন:\n")
                            report.mistakesWithTimestamps.forEach { append("• $it\n") }
                            append("\nকরণীয়:\n")
                            report.improvementSteps.forEach { append("• $it\n") }
                        },
                        topicQuery = report.suggestedTitles.firstOrNull().orEmpty(),
                        payloadJson = report.toJson(),
                        isRead = true
                    )
                )
                _uiState.update {
                    it.copy(
                        isReviewingVideo = false,
                        pickedVideoName = report.videoName,
                        activeVideoReport = report,
                        statusBanner = "✅ ভিডিও রিভিউ সম্পন্ন! স্কোর: ${report.overallScore}/100"
                    )
                }
                speakCallback?.invoke(
                    report.voiceSummaryBn.ifBlank {
                        "স্যার, আপনার ভিডিওটি চেক করেছি। স্কোর একশোতে ${report.overallScore}। স্ক্রিনে ভুল-ঠিক ও ভিউ বাড়ানোর পুরো গাইডলাইন দিয়ে দিয়েছি।"
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Video critic failed: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isReviewingVideo = false,
                        statusBanner = "ভিডিও রিভিউ করতে সমস্যা হয়েছে: ${e.message}"
                    )
                }
            }
        }
    }

    /**
     * Generates a brand-new high-viral remake script + external AI video prompts (Veo/Sora/Kling/Runway)
     * directly from the analyzed video report so the user can recreate ANY video for much higher views.
     */
    fun generateViralRemakePrompt(speakCallback: ((String) -> Unit)? = null) {
        if (_uiState.value.isGeneratingVideoRemake) return
        val existingReport = _uiState.value.activeVideoReport
        val pickedUri = _uiState.value.pickedVideoUri
        if (existingReport == null && pickedUri.isBlank()) {
            _uiState.update {
                it.copy(statusBanner = "প্রথমে গ্যালারি থেকে যেকোনো একটি ভিডিও সিলেক্ট ও রিভিউ করুন।")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isGeneratingVideoRemake = true,
                    statusBanner = "🚀 আপনার ভিডিওর ভুলগুলো ঠিক করে নতুন ভাইরাল স্ক্রিপ্ট ও AI প্রম্পট সাজানো হচ্ছে..."
                )
            }
            try {
                val settings = currentSettingsOrNull()
                val report = existingReport ?: studioEngine.reviewUserVideo(
                    context = appContext,
                    videoUri = Uri.parse(pickedUri),
                    userGoalNote = _uiState.value.videoGoalNote,
                    settings = settings
                ).also { freshlyReviewed ->
                    _uiState.update {
                        it.copy(
                            pickedVideoName = freshlyReviewed.videoName,
                            activeVideoReport = freshlyReviewed
                        )
                    }
                }

                val remake = studioEngine.generateViralRemakeFromVideo(
                    report = report,
                    userGoalNote = _uiState.value.videoGoalNote,
                    settings = settings
                )
                val format = if (remake.isVerticalShorts) StudioVideoFormat.SHORTS else StudioVideoFormat.LONG
                val topPeakSlot = studioEngine.recommendBestPeakSlots(format).firstOrNull()?.labelBn.orEmpty()
                val blueprintEquivalent = remake.toBlueprintPayload(topPeakSlot)

                repository.insertYouTubeViralMessage(
                    YouTubeViralMessageEntity(
                        messageType = ViralMessageType.BLUEPRINT.name,
                        headline = "🚀 ভাইরাল রিমেক প্রম্পট (${remake.originalScore}% → ${remake.projectedViralScore}%): ${remake.videoConceptTitleBn.take(34)}",
                        summaryBn = "${remake.estimatedViewBoostBn}। ${remake.whyMoreViewsBn}",
                        bodyDetailBn = remake.buildCopyAllText(),
                        topicQuery = remake.videoConceptTitleBn,
                        payloadJson = blueprintEquivalent.toJson(),
                        isRead = true
                    )
                )

                _uiState.update {
                    it.copy(
                        isGeneratingVideoRemake = false,
                        activeVideoRemake = remake,
                        statusBanner = "✨ নতুন ভাইরাল রিমেক স্ক্রিপ্ট ও প্রম্পট রেডি! লক্ষ্য স্কোর: ${remake.projectedViralScore}/100"
                    )
                }
                speakCallback?.invoke(
                    remake.voiceSummaryBn.ifBlank {
                        "স্যার, আপনার ভিডিওর ভুলগুলো ঠিক করে নতুন ভাইরাল স্ক্রিপ্ট এবং AI ভিডিও প্রম্পট সাজিয়ে দিয়েছি। কপি করে নতুন ভিডিও বানালেই ভিউ অনেক বাড়বে!"
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Viral remake generation failed: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isGeneratingVideoRemake = false,
                        statusBanner = "ভাইরাল প্রম্পট তৈরি করতে সমস্যা হয়েছে: ${e.message}"
                    )
                }
            }
        }
    }

    fun openRemakeInBlueprintTab(remake: VideoViralRemakePack) {
        val format = if (remake.isVerticalShorts) StudioVideoFormat.SHORTS else StudioVideoFormat.LONG
        val topPeakSlot = studioEngine.recommendBestPeakSlots(format).firstOrNull()?.labelBn.orEmpty()
        val blueprint = remake.toBlueprintPayload(topPeakSlot)
        _uiState.update {
            it.copy(
                activeBlueprint = blueprint,
                blueprintTopicInput = blueprint.topicTitle,
                blueprintFormat = blueprint.format,
                selectedSubTab = StudioSubTab.AI_PROMPT,
                statusBanner = "নতুন ভাইরাল রিমেক প্রম্পট AI প্রম্পট ট্যাবে খোলা হয়েছে!"
            )
        }
    }

    fun transferBlueprintToScheduler(blueprint: ViralBlueprintPayload) {
        val format = if (blueprint.format == StudioVideoFormat.LONG) StudioVideoFormat.LONG else StudioVideoFormat.SHORTS
        val slots = studioEngine.recommendBestPeakSlots(format)
        val topSlot = slots.firstOrNull()
        val tagsCsv = (blueprint.tags + blueprint.hashtags).distinct().joinToString(", ")
        _uiState.update {
            it.copy(
                selectedSubTab = StudioSubTab.SCHEDULER,
                peakSlots = slots,
                schedulerDraft = it.schedulerDraft.copy(
                    title = blueprint.titles.firstOrNull().orEmpty().ifBlank { blueprint.topicTitle },
                    description = buildString {
                        append(blueprint.seoDescription)
                        if (blueprint.hashtags.isNotEmpty() && !blueprint.seoDescription.contains("#")) {
                            append("\n\n")
                            append(blueprint.hashtags.joinToString(" "))
                        }
                    },
                    tagsCsv = tagsCsv,
                    format = format,
                    visibilityMode = "SCHEDULED",
                    selectedSlotId = topSlot?.id.orEmpty(),
                    selectedTimeMillis = topSlot?.triggerAtMillis ?: (System.currentTimeMillis() + 3_600_000L),
                    selectedPeakReasonBn = topSlot?.reasonBn.orEmpty()
                ),
                statusBanner = "SEO প্যাক সিডিউলারে যুক্ত হয়েছে — ভিডিও সিলেক্ট করে সেরা পিক-টাইমে Schedule করুন!"
            )
        }
    }

    fun transferVideoReportToScheduler(report: VideoCriticReport) {
        val format = if (report.isVerticalShorts) StudioVideoFormat.SHORTS else StudioVideoFormat.LONG
        val slots = studioEngine.recommendBestPeakSlots(format)
        val topSlot = slots.firstOrNull()
        _uiState.update {
            it.copy(
                selectedSubTab = StudioSubTab.SCHEDULER,
                peakSlots = slots,
                schedulerDraft = SchedulerDraftState(
                    videoUriString = report.videoUriString,
                    videoDisplayName = report.videoName,
                    title = report.suggestedTitles.firstOrNull().orEmpty().ifBlank { report.videoName },
                    description = report.seoDescription,
                    tagsCsv = report.tags.joinToString(", "),
                    format = format,
                    visibilityMode = "SCHEDULED",
                    selectedSlotId = topSlot?.id.orEmpty(),
                    selectedTimeMillis = topSlot?.triggerAtMillis ?: (System.currentTimeMillis() + 3_600_000L),
                    selectedPeakReasonBn = topSlot?.reasonBn.orEmpty()
                ),
                statusBanner = "ভিডিও ও SEO সিডিউলারে রেডি — আগে Unlisted/Schedule রেখে পিক-টাইমে পাবলিশ করুন!"
            )
        }
    }

    fun onVideoPickedForScheduler(uri: Uri) {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val name = uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { "Scheduled_Video.mp4" } ?: "Scheduled_Video.mp4"
        _uiState.update {
            it.copy(
                schedulerDraft = it.schedulerDraft.copy(
                    videoUriString = uri.toString(),
                    videoDisplayName = name
                )
            )
        }
    }

    fun updateSchedulerDraft(transform: (SchedulerDraftState) -> SchedulerDraftState) {
        val next = transform(_uiState.value.schedulerDraft)
        val formatChanged = next.format != _uiState.value.schedulerDraft.format
        val slots = if (formatChanged) studioEngine.recommendBestPeakSlots(next.format) else _uiState.value.peakSlots
        val resolvedDraft = if (formatChanged && slots.isNotEmpty()) {
            next.copy(
                selectedSlotId = slots.first().id,
                selectedTimeMillis = slots.first().triggerAtMillis,
                selectedPeakReasonBn = slots.first().reasonBn
            )
        } else {
            next
        }
        _uiState.update {
            it.copy(
                peakSlots = slots,
                schedulerDraft = resolvedDraft
            )
        }
    }

    fun selectPeakSlot(slot: PeakPublishSlot) {
        _uiState.update {
            it.copy(
                schedulerDraft = it.schedulerDraft.copy(
                    selectedSlotId = slot.id,
                    selectedTimeMillis = slot.triggerAtMillis,
                    selectedPeakReasonBn = slot.reasonBn
                )
            )
        }
    }

    private fun refreshPeakSlots(format: StudioVideoFormat) {
        val slots = studioEngine.recommendBestPeakSlots(format)
        _uiState.update { st ->
            val currentExists = slots.any { it.id == st.schedulerDraft.selectedSlotId }
            st.copy(
                peakSlots = slots,
                schedulerDraft = if (!currentExists && slots.isNotEmpty()) {
                    st.schedulerDraft.copy(
                        selectedSlotId = slots.first().id,
                        selectedTimeMillis = slots.first().triggerAtMillis,
                        selectedPeakReasonBn = slots.first().reasonBn
                    )
                } else {
                    st.schedulerDraft
                }
            )
        }
    }

    fun saveScheduledVideoPlan(speakCallback: ((String) -> Unit)? = null) {
        val draft = _uiState.value.schedulerDraft
        if (draft.title.isBlank()) {
            _uiState.update { it.copy(statusBanner = "অনুগ্রহ করে ভিডিওর টাইটেল লিখুন বা AI প্রম্পট থেকে নিন।") }
            return
        }
        viewModelScope.launch {
            val entity = YouTubeScheduledUploadEntity(
                videoUriString = draft.videoUriString,
                videoDisplayName = draft.videoDisplayName,
                title = draft.title.trim(),
                description = draft.description.trim(),
                tagsCsv = draft.tagsCsv.trim(),
                videoFormat = draft.format.name,
                visibilityMode = draft.visibilityMode,
                scheduledAtMillis = draft.selectedTimeMillis,
                peakTimeReasonBn = draft.selectedPeakReasonBn.ifBlank { "ভাইরাল প্রাইম-টাইম স্লট" },
                status = "SCHEDULED"
            )
            val id = repository.insertYouTubeScheduledUpload(entity)
            YouTubeStudioScheduler.schedulePublishReminder(
                context = appContext,
                uploadId = id,
                title = entity.title,
                peakReason = entity.peakTimeReasonBn,
                triggerAtMillis = entity.scheduledAtMillis
            )
            _uiState.update {
                it.copy(
                    statusBanner = "⏰ ভিডিও সিডিউল সেভ হয়েছে! ঠিক পিক-টাইমে Jarvis নোটিফিকেশন ও অ্যালার্ট দেবে।"
                )
            }
            speakCallback?.invoke("স্যার, আপনার ভিডিওটি সেরা পিক-টাইমে সিডিউল করে রেখেছি। সময় হলেই আপনাকে অ্যালার্ট দিয়ে দেব।")
        }
    }

    fun sendDraftToYouTubeUpload(
        upload: YouTubeScheduledUploadEntity? = null
    ) {
        val uri = upload?.videoUriString ?: _uiState.value.schedulerDraft.videoUriString
        val title = upload?.title ?: _uiState.value.schedulerDraft.title
        val desc = upload?.description ?: _uiState.value.schedulerDraft.description
        val tags = upload?.tagsCsv ?: _uiState.value.schedulerDraft.tagsCsv

        val ok = YouTubeDirectPublishHelper.launchYouTubeUploadShare(
            context = appContext,
            videoUriString = uri,
            title = title,
            description = desc,
            tagsCsv = tags
        )
        if (upload != null && ok) {
            viewModelScope.launch {
                repository.updateYouTubeUploadStatus(upload.id, "PUBLISHED")
            }
        }
        _uiState.update {
            it.copy(
                statusBanner = if (ok) {
                    "✅ SEO প্যাক ক্লিপবোর্ডে কপি হয়েছে এবং YouTube আপলোড খোলা হয়েছে! Visibility 'Schedule' বা 'Unlisted' দিন।"
                } else {
                    "YouTube অ্যাপ খুলতে পারেনি — SEO ক্লিপবোর্ডে কপি করা আছে।"
                }
            )
        }
    }

    fun deleteScheduledUpload(id: Long) {
        viewModelScope.launch {
            repository.deleteYouTubeScheduledUpload(id)
        }
    }

    fun updateChannelNicheInput(niche: String) {
        _uiState.update { it.copy(channelNicheInput = niche) }
    }

    fun generateChannelKit(
        nicheOverride: String? = null,
        speakCallback: ((String) -> Unit)? = null
    ) {
        if (_uiState.value.isGeneratingChannelKit) return
        val niche = (nicheOverride ?: _uiState.value.channelNicheInput).trim()
            .ifBlank { _uiState.value.profile.niche }
        _uiState.update {
            it.copy(
                selectedSubTab = StudioSubTab.CHANNEL_KIT,
                channelNicheInput = niche,
                isGeneratingChannelKit = true,
                statusBanner = null
            )
        }
        viewModelScope.launch {
            try {
                val settings = currentSettingsOrNull()
                val kit = studioEngine.generateChannelBrandingKit(niche, settings)
                repository.insertYouTubeViralMessage(
                    YouTubeViralMessageEntity(
                        messageType = ViralMessageType.CHANNEL_KIT.name,
                        headline = "🚀 নতুন চ্যানেল কিট: ${kit.channelNames.firstOrNull().orEmpty()}",
                        summaryBn = "হ্যান্ডেল: ${kit.handles.firstOrNull().orEmpty()} • SEO About ও লোগো-ব্যানার প্রম্পট রেডি!",
                        bodyDetailBn = kit.aboutSeoBn,
                        topicQuery = niche,
                        payloadJson = kit.toJson(),
                        isRead = true
                    )
                )
                _uiState.update {
                    it.copy(
                        isGeneratingChannelKit = false,
                        activeChannelKit = kit,
                        statusBanner = "🚀 চ্যানেলের নাম, @Handle, SEO About ও লোগো-ব্যানার প্রম্পট তৈরি হয়েছে!"
                    )
                }
                speakCallback?.invoke(
                    kit.voiceSummaryBn.ifBlank {
                        "স্যার, আপনার নতুন ইউটিউব চ্যানেলের জন্য সেরা নাম, হ্যান্ডেল এবং এস-ই-ও ডিসক্রিপশন তৈরি করে দিয়েছি।"
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "Channel kit generation failed", e)
                _uiState.update {
                    it.copy(
                        isGeneratingChannelKit = false,
                        statusBanner = "চ্যানেল কিট তৈরি করা যায়নি: ${e.message}"
                    )
                }
            }
        }
    }

    fun launchGuidedChannelCreation() {
        val kit = _uiState.value.activeChannelKit
        if (kit != null) {
            val copyText = buildString {
                append("Channel Name: ${kit.channelNames.firstOrNull().orEmpty()}\n")
                append("Handle: ${kit.handles.firstOrNull().orEmpty()}\n\n")
                append("About:\n${kit.aboutSeoBn}\n\n")
                append("Keywords: ${kit.channelKeywords.joinToString(", ")}")
            }
            YouTubeDirectPublishHelper.copyToClipboard(appContext, "JARVIS Channel Branding Kit", copyText)
        }
        val ok = YouTubeDirectPublishHelper.launchYouTubeChannelCreation(appContext)
        _uiState.update {
            it.copy(
                statusBanner = if (ok) {
                    "YouTube খোলা হয়েছে (নাম ও About ক্লিপবোর্ডে কপি আছে) — Profile → Create Channel এ পেস্ট করুন!"
                } else {
                    "YouTube খুলতে সমস্যা হয়েছে।"
                }
            )
        }
    }

    fun markMessageRead(id: Long) {
        viewModelScope.launch { repository.markYouTubeMessageRead(id) }
    }

    fun markAllMessagesRead() {
        viewModelScope.launch { repository.markAllYouTubeMessagesRead() }
    }

    fun deleteMessage(id: Long) {
        viewModelScope.launch { repository.deleteYouTubeViralMessage(id) }
    }

    private suspend fun currentSettingsOrNull(): AssistantSettings? =
        runCatching { repository.settings.first() }.getOrNull()
}
