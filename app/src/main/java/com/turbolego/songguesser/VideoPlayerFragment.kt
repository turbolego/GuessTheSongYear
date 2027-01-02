package com.turbolego.songguesser

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.options.IFramePlayerOptions
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView
import com.turbolego.songguesser.databinding.FragmentVideoPlayerBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.random.Random

class VideoPlayerFragment : Fragment() {

    // ── Binding ───────────────────────────────────────────────────────────

    private var _binding: FragmentVideoPlayerBinding? = null
    private val binding get() = _binding!!

    // ── Game state ─────────────────────────────────────────────────────────

    private var currentDifficulty: Difficulty = Difficulty.MEDIUM
    private var score = 0
    private var streak = 0
    private var pickerPreviousText = ""
    private var currentVideoYear: Int = 0
    private var currentVideoTitle: String = ""
    private var hasGuessedThisRound = false

    // Duplicate tracking (same session)
    private var playedVideoIds = mutableSetOf<String>()
    private var duplicateSkipCount = 0
    private var currentVideoId: String? = null

    // Debug builds only: lets instrumentation tests load a specific video so
    // scoring/hint assertions are deterministic. Ignored in release builds.
    private var forcedVideoId: String? = null

    // Debug builds only: ordered list of forced videos (comma-separated ids).
    private val forcedQueue = java.util.ArrayDeque<String>()

    // Debug/test-only: when set, a player error no longer auto-advances. Used by
    // instrumentation so a transient YouTube error can't reset the round mid-test.
    private var suppressPlayerAutoAdvance = false

    // Permanently blocked videos (embed-disabled / deleted / unavailable)
    private var blockedVideoIds = mutableSetOf<String>()
    private val upcomingSongs = SongQueue<VideoProvider.VideoEntry> { it.id }

    companion object {
        private const val TAG = "VideoPlayer"
        private const val UPCOMING_SONG_TARGET = 5
        const val EXTRA_FORCE_VIDEO_ID = "force_video_id"
        const val EXTRA_FORCE_VIDEO_IDS = "force_video_ids"
        const val EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE = "extra_suppress_player_auto_advance"
        const val YEAR_MIN = 1960
        const val YEAR_MAX = 2025

        @Volatile var activeFragment: VideoPlayerFragment? = null

        fun newInstance(playerNames: List<String>): VideoPlayerFragment {
            val frag = VideoPlayerFragment()
            frag.arguments = Bundle().apply {
                putStringArrayList("playerNames", ArrayList(playerNames))
            }
            return frag
        }
    }

    // Countdown / timer
    private var countdownJob: Job? = null
    private var guessJob: Job? = null

    // YouTube Player (official IFrame API — no API key needed)
    private var youtubePlayer: YouTubePlayer? = null
    private var pendingVideoId: String? = null

    // Multiplayer
    private var isMultiplayer = false
    private var gameMode: GameMode = GameMode.CLASSIC
    var playerNames: List<String> = emptyList() // internal for JoinGameFragment callback
    @JvmField var multiplayerAdapter: MultiplayerGuessAdapter? = null
    private var isNetworkClient = false

    // ── Factory ────────────────────────────────────────────────────────────

    // ── Lifecycle ──────────────────────────────────────────────────────────

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentVideoPlayerBinding.inflate(inflater, container, false)
        activeFragment = this
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Load video database from assets (zero API keys)
        context?.let { VideoProvider.load(it) }

        // Set up YouTube Player (official IFrame API — fully Play Store compliant)
        val youTubePlayerView: YouTubePlayerView = binding.youtubePlayerView
        youTubePlayerView.enableAutomaticInitialization = false
        lifecycle.addObserver(youTubePlayerView)

        // Apply referrer headers to the internal WebView — YouTube now requires
        // a valid Referer header and Referrer-Policy for embedded playback.
        // Without this, error 152-4 occurs for ALL videos in newer WebView builds.
        findWebView(youTubePlayerView)?.settings?.apply {
            userAgentString = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
        }

        val playerOptions = IFramePlayerOptions.Builder(requireContext())
            .controls(1)
            .rel(0)
            .build()

        youTubePlayerView.initialize(
            object : AbstractYouTubePlayerListener() {
                override fun onReady(ytPlayer: YouTubePlayer) {
                    youtubePlayer = ytPlayer
                    if (pendingVideoId != null) {
                        ytPlayer.cueVideo(pendingVideoId!!, 0f)
                        pendingVideoId = null
                    }
                }

                override fun onError(ytPlayer: YouTubePlayer, error: PlayerConstants.PlayerError) {
                    if (view == null || _binding == null) return
                    val videoId = currentVideoId
                    // Once the user has answered, keep the result/score on screen:
                    // a transient player error must not discard the round or
                    // auto-advance past it. The user can still tap Next.
                    if (videoId != null && !hasGuessedThisRound && !suppressPlayerAutoAdvance) {
                        discardAndReplace(videoId)
                    }
                }
            },
            true,
            playerOptions
        )

        // Parse arguments
        arguments?.let { args ->
            val names = args.getStringArrayList("playerNames")
            if (!names.isNullOrEmpty()) {
                playerNames = names
                isMultiplayer = true
            }
        }

        gameMode = GamePreferences.gameMode(requireContext())

        setupListeners()
        if (isMultiplayer) setupMultiplayerUI()
        if (!isMultiplayer) updateScoreDisplay()

        // Don't load a video if this is a network client — the host sends the video
        if (!isNetworkClient) {
            // Debug builds only: test seam for deterministic video selection.
            // Validate up front so a typo fails fast instead of falling through to a random video.
            if (isDebuggable()) {
                val intent = requireActivity().intent
                val listIds = intent.getStringExtra(EXTRA_FORCE_VIDEO_IDS)
                    ?.split(",")?.filter { it.isNotBlank() }.orEmpty()
                val singleId = intent.getStringExtra(EXTRA_FORCE_VIDEO_ID)
                suppressPlayerAutoAdvance =
                    intent.getBooleanExtra(EXTRA_SUPPRESS_PLAYER_AUTO_ADVANCE, false)
                val effective = if (listIds.isNotEmpty()) listIds else listOfNotNull(singleId)
                val available = VideoProvider.getAllEntries().map { it.id }.toSet()
                val invalid = effective.filter { it !in available }
                require(invalid.isEmpty()) {
                    "Unknown forced video id(s) for the test seam: ${invalid.joinToString()}"
                }
                if (listIds.isNotEmpty()) {
                    forcedQueue.addAll(listIds)
                } else {
                    forcedVideoId = singleId
                }
            }
            // Start the game
            loadNextVideo()
        }
    }

    override fun onResume() {
        super.onResume()
        // YouTubePlayerView lifecycle managed by lifecycle.addObserver — do not force play()
    }

    override fun onPause() {
        super.onPause()
        // Do NOT call pause() — IFrame Player API handles background policy automatically
        // This is required for Play Store compliance (no background audio)
    }

    override fun onDestroyView() {
        countdownJob?.cancel()
        guessJob?.cancel()
        binding.vfxOverlay.clear()
        _binding = null
        super.onDestroyView()
        activeFragment = null
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // VIDEO LOADING — from VideoProvider (zero-API-key asset file)
    // ═══════════════════════════════════════════════════════════════════════════

    private fun isDebuggable(): Boolean =
        requireContext().applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    private fun loadNextVideo() {
        countdownJob?.cancel()
        guessJob?.cancel()

        refillUpcomingSongs()
        val entry = when {
            forcedQueue.isNotEmpty() -> VideoProvider.getEntryById(forcedQueue.removeFirst())
            forcedVideoId != null -> VideoProvider.getEntryById(forcedVideoId!!).also { forcedVideoId = null }
            else -> upcomingSongs.poll()
        }
        val target = entry ?: run {
            // All videos played — reset the pool
            playedVideoIds.clear()
            upcomingSongs.clear()
            refillUpcomingSongs()
            val retry = upcomingSongs.poll()
            if (retry == null) {
                Toast.makeText(requireContext(), R.string.error_no_videos_left, Toast.LENGTH_SHORT).show()
                return
            }
            playVideo(retry.id, retry.year, retry.title)
            return
        }

        playVideo(entry.id, entry.year, entry.title)
        // Keep the replacement ready before the current round can finish.
        refillUpcomingSongs()
    }

    private fun refillUpcomingSongs() {
        var attempts = 0
        while (upcomingSongs.size < UPCOMING_SONG_TARGET && attempts++ < 250) {
            val entry = VideoProvider.getRandomVideoEntry(requireContext()) ?: break
            val unavailable = entry.id in playedVideoIds ||
                entry.id in blockedVideoIds ||
                entry.id == currentVideoId ||
                PlayHistory.contains(requireContext(), entry.id)
            if (!unavailable && !upcomingSongs.containsId(entry.id)) {
                upcomingSongs.add(entry)
            } else if (entry.id in playedVideoIds || PlayHistory.contains(requireContext(), entry.id)) {
                duplicateSkipCount++
                PlayHistory.recordDuplicateCandidate(requireContext())
            }
        }
    }

    private fun discardAndReplace(videoId: String) {
        if (view == null || _binding == null) return
        if (videoId != currentVideoId || videoId in blockedVideoIds) return
        blockedVideoIds.add(videoId)
        upcomingSongs.removeById(videoId)
        countdownJob?.cancel()
        guessJob?.cancel()
        // No error/fallback state is rendered. Advance immediately and refill.
        loadNextVideo()
    }

    private fun playVideo(videoId: String, year: Int = 0, title: String = "") {
        // The view can be destroyed (fragment replace/config change) while a
        // player error is in flight; never touch binding in that case.
        val b = _binding ?: return
        val hadVideo = (currentVideoId ?: "").isNotEmpty()
        currentVideoId = videoId
        currentVideoYear = year
        currentVideoTitle = title
        playedVideoIds.add(videoId)
        PlayHistory.record(requireContext(), videoId)
        hasGuessedThisRound = false

        // Reset UI
        b.editTextGuess.text.clear()
        b.editTextGuess.isEnabled = false
        b.buttonGuess.isEnabled = false
        b.textViewFeedback.visibility = View.GONE
        b.buttonNextVideo.visibility = View.GONE
        b.textViewHint.visibility = View.GONE
        b.progressBar.visibility = View.GONE
        b.textViewSongTitle.text = "???"
        b.textViewArtist.text = "???"
        b.textViewCountdown.visibility = View.GONE
        b.numberPickerYear.visibility = View.GONE

        // Reset multiplayer adapter for new round
        multiplayerAdapter?.resetForNewRound()

        // If we're hosting a network game, broadcast the video to clients
        if (isMultiplayer && HostGameService.instance != null) {
            HostGameService.instance?.broadcastVideo(videoId, year, "???")
        }

        // Queue video in YouTube Player (official IFrame API)
        if (youtubePlayer != null) {
            youtubePlayer?.cueVideo(videoId, 0f)
        } else {
            pendingVideoId = videoId
        }

        // Start countdown
        beginCountdown()
        if (hadVideo) b.vfxOverlay.playTransition()
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // UI SETUP
    // ═══════════════════════════════════════════════════════════════════════════

    private fun setupListeners() {
        // Guess input
        binding.editTextGuess.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                binding.buttonGuess.isEnabled = !s.isNullOrBlank()
            }
        })
        binding.editTextGuess.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitGuess()
                true
            } else false
        }
        binding.buttonGuess.setOnClickListener { view ->
            view.squash()
            submitGuess()
        }

        // Year picker — toggle NumberPicker visibility
        binding.buttonYearPicker.setOnClickListener {
            view ->
            view.squash()
            toggleYearPicker()
        }
        binding.buttonCancelPicker.setOnClickListener {
            view ->
            view.squash()
            cancelYearPicker()
        }

        // Next video button
        binding.buttonNextVideo.setOnClickListener {
            if (isMultiplayer && gameMode == GameMode.ARCADE) {
                MultiPlayerManager.nextTurn()
            }
            loadNextVideo()
        }

        // Reveal answers (multiplayer)
        binding.buttonRevealAnswers.setOnClickListener { revealMultiplayerAnswers() }

    }

    // ═══════════════════════════════════════════════════════════════════════════
    // COUNTDOWN & GUESS TIMER
    // ═══════════════════════════════════════════════════════════════════════════

    private fun beginCountdown() {
        val countdownSteps = listOf(3, 2, 1)
        countdownJob = lifecycleScope.launch {
            for (step in countdownSteps) {
                binding.textViewCountdown.text = step.toString()
                binding.textViewCountdown.visibility = View.VISIBLE
                binding.textViewCountdown.scaleX = 1.5f
                binding.textViewCountdown.scaleY = 1.5f
                binding.textViewCountdown.animate().cancel()
                binding.textViewCountdown.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
                delay(1_000L)
            }
            binding.textViewCountdown.visibility = View.GONE

            // Auto-play the cued video after the countdown finishes
            youtubePlayer?.play()

            beginGuessTimer()
        }
    }

    private fun beginGuessTimer() {
        guessJob?.cancel()
        binding.textViewCountdown.visibility = View.GONE
        if (isMultiplayer && gameMode == GameMode.CLASSIC) {
            // In classic multiplayer, every player receives a picker in the list.
            binding.editTextGuess.visibility = View.GONE
            binding.buttonGuess.visibility = View.GONE
            binding.buttonRevealAnswers.visibility = View.VISIBLE
            return
        }
        if (isMultiplayer && gameMode == GameMode.ARCADE) {
            val player = MultiPlayerManager.getCurrentPlayer()
            binding.textViewArcadeTurn.text = getString(R.string.turn_of, player?.name ?: "?")
            binding.textViewArcadeTurn.visibility = View.VISIBLE
        }
        binding.editTextGuess.visibility = View.VISIBLE
        binding.editTextGuess.isEnabled = true
        binding.buttonGuess.visibility = View.VISIBLE
        binding.buttonYearPicker.visibility = View.VISIBLE
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // GUESS LOGIC
    // ═══════════════════════════════════════════════════════════════════════════

    private fun submitGuess() {
        if (hasGuessedThisRound) return
        val videoYear = currentVideoYear

        guessJob?.cancel()
        binding.textViewCountdown.visibility = View.GONE

        val input = binding.editTextGuess.text.toString()
        if (input.isBlank()) {
            showAnswer(videoYear, null)
            binding.vfxOverlay.playResult(false, false, 0)
            return
        }

        val guessedYear = input.toIntOrNull() ?: run {
            Toast.makeText(requireContext(), R.string.error_invalid_year, Toast.LENGTH_SHORT).show()
            beginGuessTimer()
            return
        }

        if (guessedYear < YEAR_MIN || guessedYear > YEAR_MAX) {
            Toast.makeText(requireContext(), R.string.error_invalid_year, Toast.LENGTH_SHORT).show()
            beginGuessTimer()
            return
        }

        hasGuessedThisRound = true

        val result = ScoreManager.evaluateGuess(guessedYear, videoYear, currentDifficulty)
        if (isMultiplayer && gameMode == GameMode.ARCADE) {
            val player = MultiPlayerManager.getCurrentPlayer()
            if (player != null) {
                MultiPlayerManager.recordGuess(player.name, guessedYear, videoYear, currentDifficulty)
                PlayerStatistics.recordGuess(
                    requireContext(), player.name, guessedYear, videoYear, result.pointsEarned
                )
            }
        } else {
            score += result.pointsEarned
            streak = if (result.countsForStreak) streak + 1 else 0
            PlayerStatistics.recordGuess(
                requireContext(), getString(R.string.app_name), guessedYear, videoYear, result.pointsEarned
            )
        }

        showAnswer(videoYear, result)
        binding.vfxOverlay.playResult(result.isCorrect, result.isPartial, result.pointsEarned)
    }

    private fun showAnswer(actualYear: Int, result: ScoreManager.GuessResult?) {
        binding.textViewSongTitle.text = currentVideoTitle.ifEmpty { "???" }
        binding.textViewArtist.text = actualYear.toString()
        binding.editTextGuess.isEnabled = false
        binding.buttonGuess.isEnabled = false

        val msg = if (result != null) {
            getString(result.messageResId, *result.messageArgs.toTypedArray())
        } else {
            getString(R.string.wrong, actualYear)
        }
        binding.textViewFeedback.text = msg
        binding.textViewFeedback.visibility = View.VISIBLE
        binding.textViewFeedback.alpha = 0f
        binding.textViewFeedback.scaleX = 0.9f
        binding.textViewFeedback.scaleY = 0.9f
        binding.textViewFeedback.animate().cancel()
        binding.textViewFeedback.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start()

        if (!isMultiplayer) {
            updateScoreDisplay()
            binding.buttonNextVideo.visibility = View.VISIBLE
        } else if (gameMode == GameMode.ARCADE) {
            binding.buttonRevealAnswers.visibility = View.GONE
            binding.buttonNextVideo.visibility = View.VISIBLE
            val player = MultiPlayerManager.getCurrentPlayer()
            if (player != null) {
                binding.textViewArcadeTurn.text = getString(R.string.arcade_score_summary, player.name, player.score)
                binding.textViewArcadeTurn.visibility = View.VISIBLE
            }
        } else {
            binding.buttonRevealAnswers.visibility = View.VISIBLE
        }

        showHint(actualYear)
    }

    private fun showHint(actualYear: Int) {
        val decade = (actualYear / 10) * 10
        binding.textViewHint.text = getString(R.string.hint_decade, decade)
        binding.textViewHint.visibility = View.VISIBLE
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // YEAR PICKER (NumberPicker) — replaces EditText typing with a scroll wheel
    // ═══════════════════════════════════════════════════════════════════════════

    private var isYearPickerSetup = false

    private fun setupYearPicker() {
        if (isYearPickerSetup) return
        isYearPickerSetup = true

        binding.numberPickerYear.apply {
            minValue = YEAR_MIN
            maxValue = YEAR_MAX
            value = YEAR_MAX // default to latest year
            wrapSelectorWheel = false

            setTextColor(android.graphics.Color.parseColor("#e6edf3"))
            setTextSize(22f)
        }

        binding.numberPickerYear.setOnValueChangedListener { _, _oldVal, newVal ->
            binding.editTextGuess.setText(newVal.toString())
        }
    }

    private fun toggleYearPicker() {
        if (!isYearPickerSetup) setupYearPicker()

        val isVisible = binding.numberPickerYear.visibility == View.VISIBLE
        if (isVisible) {
            // Close/commit: the selected wheel year becomes the guess
            val year = binding.numberPickerYear.value.coerceIn(YEAR_MIN, YEAR_MAX)
            binding.editTextGuess.setText(year.toString())
            binding.numberPickerYear.visibility = View.GONE
            binding.editTextGuess.visibility = View.VISIBLE
            binding.buttonGuess.visibility = View.VISIBLE
            binding.buttonCancelPicker.visibility = View.GONE
        } else {
            // Open: preserve a partial/invalid draft (no silent overwrite); seed a valid/empty one
            pickerPreviousText = binding.editTextGuess.text.toString()
            val draft = binding.editTextGuess.text.toString()
            val currentYear = draft.toIntOrNull()
            val validDraft = currentYear != null && currentYear in YEAR_MIN..YEAR_MAX
            val startYear = if (validDraft) {
                currentYear
            } else {
                java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                    .coerceIn(YEAR_MIN, YEAR_MAX)
            }
            if (binding.numberPickerYear.value != startYear) {
                binding.numberPickerYear.value = startYear
            }
            if (draft.isEmpty() || validDraft) {
                binding.editTextGuess.setText(startYear.toString())
            }
            binding.numberPickerYear.visibility = View.VISIBLE
            binding.editTextGuess.visibility = View.GONE
            binding.buttonGuess.visibility = View.GONE
            binding.buttonCancelPicker.visibility = View.VISIBLE
        }
    }

    private fun cancelYearPicker() {
        // Discard the wheel selection and restore the user's draft untouched
        binding.editTextGuess.setText(pickerPreviousText)
        binding.numberPickerYear.visibility = View.GONE
        binding.editTextGuess.visibility = View.VISIBLE
        binding.buttonGuess.visibility = View.VISIBLE
        binding.buttonCancelPicker.visibility = View.GONE
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // SCORING
    // ═══════════════════════════════════════════════════════════════════════════

    private fun updateScoreDisplay() {
        binding.textViewScore.text = getString(R.string.score_label, score)
        binding.textViewStreak.text = getString(R.string.streak_label, streak)
    }

    fun setDifficulty(difficulty: Difficulty) {
        currentDifficulty = difficulty
    }

    fun getStats(): String =
        "Poeng: $score | Streak: $streak | Spilt: ${playedVideoIds.size}"

    fun resetScore() {
        score = 0
        streak = 0
        playedVideoIds.clear()
        upcomingSongs.clear()
        duplicateSkipCount = 0
        updateScoreDisplay()
    }

    fun getDuplicateCount(): Int = PlayHistory.duplicateCount(requireContext())
    fun resetDuplicateTracker() {
        duplicateSkipCount = 0
        PlayHistory.clear(requireContext())
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // MULTIPLAYER
    // ═══════════════════════════════════════════════════════════════════════════

    private fun setupMultiplayerUI() {
        binding.textViewScore.visibility = View.GONE
        binding.textViewStreak.visibility = View.GONE
        binding.buttonYearPicker.visibility = View.GONE
        binding.numberPickerYear.visibility = View.GONE

        if (gameMode == GameMode.ARCADE) {
            binding.recyclerViewPlayers.visibility = View.GONE
            binding.textViewArcadeTurn.text = getString(R.string.turn_of, MultiPlayerManager.getCurrentPlayerName())
            binding.textViewArcadeTurn.visibility = View.VISIBLE
        } else {
            binding.editTextGuess.visibility = View.GONE
            binding.buttonGuess.visibility = View.GONE
            multiplayerAdapter = MultiplayerGuessAdapter(playerNames)
            binding.recyclerViewPlayers.apply {
                layoutManager = LinearLayoutManager(requireContext())
                adapter = multiplayerAdapter
                visibility = View.VISIBLE
            }
        }
    }

    fun revealMultiplayerAnswers() {
        val values = multiplayerAdapter?.getCurrentPickerValues() ?: return
        val videoYear = currentVideoYear
        for ((index, playerName) in playerNames.withIndex()) {
            val guessedYear = values.firstOrNull { it.first == playerName }?.second ?: 1992
            MultiPlayerManager.recordGuess(playerName, guessedYear, videoYear, currentDifficulty)
            val player = MultiPlayerManager.allPlayers.find { it.name == playerName }
            player?.guessResult?.let { result ->
                PlayerStatistics.recordGuess(
                    requireContext(), playerName, guessedYear, videoYear, result.pointsEarned
                )
            }
            val resultText = player?.guessResult?.let { r ->
                getString(R.string.score_earned, r.pointsEarned)
            } ?: ""
            multiplayerAdapter?.setPlayerResult(index, resultText)
        }
        multiplayerAdapter?.revealAnswers()
        binding.buttonRevealAnswers.visibility = View.GONE
        binding.buttonNextVideo.visibility = View.VISIBLE
    }

    // ═══════════════════════════════════════════════════════════════════════════
    // NETWORK CLIENT SUPPORT
    // ═══════════════════════════════════════════════════════════════════════════

    fun setAsNetworkClient() {
        isNetworkClient = true
    }

    fun receiveVideoFromHost(videoId: String, year: Int) {
        currentVideoYear = year
        if (youtubePlayer != null) {
            youtubePlayer?.cueVideo(videoId, 0f)
        } else {
            pendingVideoId = videoId
        }
        binding.textViewSongTitle.text = "???"
        binding.textViewArtist.text = getString(R.string.year_unknown)
        binding.progressBar.visibility = View.GONE
        beginCountdown()
    }

    /**
     * Recursively find the WebView inside the YouTubePlayerView hierarchy.
     * The library's view tree is: YouTubePlayerView → SixteenByNineFrameLayout →
     * LegacyYouTubePlayerView → WebView. We need the WebView to set HTTP headers
     * (Referer, Referrer-Policy) required by YouTube's new embed security policy.
     */
    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findWebView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
