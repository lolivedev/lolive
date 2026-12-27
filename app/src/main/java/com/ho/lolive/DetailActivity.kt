package com.ho.lolive

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaItem.DrmConfiguration
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.ho.lolive.domain.model.LiveRoomDetail
import com.ho.lolive.presentation.detail.DetailUiState
import com.ho.lolive.presentation.detail.DetailViewModel
import com.ho.lolive.presentation.detail.FullScreenMode
import com.ho.lolive.presentation.xml.InteractionRefreshRate
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@AndroidEntryPoint
class DetailActivity : ComponentActivity() {
    private enum class GestureMode {
        HORIZONTAL_SWITCH,
        VERTICAL_ADJUST,
    }

    private enum class VerticalAdjustSide {
        LEFT_BRIGHTNESS,
        RIGHT_VOLUME,
    }

    private val refreshRate by lazy { InteractionRefreshRate(window) }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) refreshRate.boost()
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshRate.boost() else refreshRate.release()
    }

    private val viewModel: DetailViewModel by viewModels()

    private lateinit var rootView: View
    private lateinit var playerView: PlayerView
    private lateinit var playerTopBar: View
    private lateinit var controlDock: View
    private lateinit var loadingView: View
    private lateinit var playerErrorText: TextView
    private lateinit var networkStatusText: TextView
    private lateinit var gestureHintText: TextView
    private lateinit var backButton: ImageButton
    private lateinit var playerPlatform: TextView
    private lateinit var playerTitleText: TextView
    private lateinit var previousButton: ImageButton
    private lateinit var nextButton: ImageButton
    private lateinit var pauseButton: ImageButton
    private lateinit var retryButton: ImageButton
    private lateinit var fullscreenButton: ImageButton

    private lateinit var player: ExoPlayer
    private lateinit var playerListener: Player.Listener
    private lateinit var audioManager: AudioManager

    private var appliedFullscreen: FullScreenMode? = null
    private var latestUiState: DetailUiState = DetailUiState()
    private var isPlayerBuffering = false
    private var lastAppliedRoomId: String? = null
    private var lastAppliedRetryToken = -1
    private var maxStreamVolume = 1
    private var touchSlop = 0
    private var horizontalSwitchThresholdPx = 0f
    private var activeGestureMode: GestureMode? = null
    private var verticalAdjustSide: VerticalAdjustSide = VerticalAdjustSide.RIGHT_VOLUME
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var gestureStartVolume = 0
    private var lastAppliedStreamVolume = 0
    private var currentBrightness = 0.5f
    private var gestureStartBrightness = 0.5f
    private var switchedInCurrentGesture = false
    private var movedBeyondSlopInCurrentGesture = false
    private var controlsVisible = true
    private val controlsFadeDurationMs = 180L
    private val hideGestureHintRunnable = Runnable { gestureHintText.isVisible = false }
    private val hideControlsRunnable = Runnable { setControlsVisible(false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.dark(android.graphics.Color.BLACK),
        )
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.detail_enter, R.anim.home_exit)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.home_enter, R.anim.detail_exit)
        }
        setContentView(R.layout.activity_detail)

        bindViews()
        setupInsets()
        setupPlayer()
        setupGestureControls()
        setupActions()
        observeState()

    }

    @Suppress("DEPRECATION")
    override fun finish() {
        super.finish()
        if (android.os.Build.VERSION.SDK_INT < 34) {
            overridePendingTransition(R.anim.home_enter, R.anim.detail_exit)
        }
    }

    private fun bindViews() {
        rootView = findViewById(R.id.detailRoot)
        playerView = findViewById(R.id.playerView)
        playerTopBar = findViewById(R.id.playerTopBar)
        controlDock = findViewById(R.id.controlDock)
        loadingView = findViewById(R.id.detailLoadingView)
        playerErrorText = findViewById(R.id.playerErrorText)
        networkStatusText = findViewById(R.id.networkStatusText)
        gestureHintText = findViewById(R.id.gestureHintText)
        backButton = findViewById(R.id.playerBackButton)
        playerPlatform = findViewById(R.id.playerPlatform)
        playerTitleText = findViewById(R.id.playerTitleText)
        previousButton = findViewById(R.id.prevButton)
        nextButton = findViewById(R.id.nextButton)
        pauseButton = findViewById(R.id.pauseButton)
        retryButton = findViewById(R.id.retryButton)
        fullscreenButton = findViewById(R.id.fullscreenButton)
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            rootView.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = bars.bottom,
            )
            insets
        }
    }

    private fun setupPlayer() {
        player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_OFF
            playWhenReady = false
        }
        playerListener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isPlayerBuffering = playbackState == Player.STATE_BUFFERING
                renderLoadingState()
            }

            override fun onPlayerError(error: PlaybackException) {
                val state = viewModel.uiState.value
                if (state.room != null && state.room.id == lastAppliedRoomId && state.retryToken == lastAppliedRetryToken) {
                    viewModel.onPlayerError(getString(R.string.play_failed))
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                viewModel.onPlayingChanged(isPlaying)
                if (isPlaying) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    showControlsTemporarily()
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    rootView.removeCallbacks(hideControlsRunnable)
                }
            }
        }
        player.addListener(playerListener)
        playerView.player = player
        updatePauseButton(true)
    }

    private fun setupGestureControls() {
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        maxStreamVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        horizontalSwitchThresholdPx = resources.displayMetrics.density * 64f
        val initialBrightness = window.attributes.screenBrightness
        currentBrightness = if (initialBrightness in 0f..1f) initialBrightness else {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                .coerceIn(0, 255) / 255f
        }

        playerView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeGestureMode = null
                    switchedInCurrentGesture = false
                    movedBeyondSlopInCurrentGesture = false
                    gestureStartX = event.x
                    gestureStartY = event.y
                    gestureStartVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    lastAppliedStreamVolume = gestureStartVolume
                    verticalAdjustSide = if (event.x < playerView.width / 2f) {
                        VerticalAdjustSide.LEFT_BRIGHTNESS
                    } else {
                        VerticalAdjustSide.RIGHT_VOLUME
                    }
                    gestureStartBrightness = currentBrightness
                }

                MotionEvent.ACTION_MOVE -> {
                    val deltaX = event.x - gestureStartX
                    val deltaY = event.y - gestureStartY

                    if (abs(deltaX) >= touchSlop || abs(deltaY) >= touchSlop) {
                        movedBeyondSlopInCurrentGesture = true
                    }

                    if (activeGestureMode == null) {
                        if (abs(deltaX) < touchSlop && abs(deltaY) < touchSlop) {
                            return@setOnTouchListener false
                        }
                        activeGestureMode = if (abs(deltaX) > abs(deltaY)) {
                            GestureMode.HORIZONTAL_SWITCH
                        } else {
                            GestureMode.VERTICAL_ADJUST
                        }
                    }

                    when (activeGestureMode) {
                        GestureMode.HORIZONTAL_SWITCH -> {
                            if (!switchedInCurrentGesture) {
                                when {
                                    deltaX <= -horizontalSwitchThresholdPx -> {
                                        if (viewModel.uiState.value.nextRoomId == null) return@setOnTouchListener true
                                        switchRoom(next = true)
                                        showGestureHint(getString(R.string.next_room))
                                        switchedInCurrentGesture = true
                                    }

                                    deltaX >= horizontalSwitchThresholdPx -> {
                                        if (viewModel.uiState.value.previousRoomId == null) return@setOnTouchListener true
                                        switchRoom(next = false)
                                        showGestureHint(getString(R.string.prev_room))
                                        switchedInCurrentGesture = true
                                    }
                                }
                            }
                        }

                        GestureMode.VERTICAL_ADJUST -> {
                            val ratio = (gestureStartY - event.y) / playerView.height.coerceAtLeast(1)
                            when (verticalAdjustSide) {
                                VerticalAdjustSide.LEFT_BRIGHTNESS -> {
                                    val targetBrightness = (gestureStartBrightness + ratio).coerceIn(0.05f, 1f)
                                    if (targetBrightness != currentBrightness) {
                                        currentBrightness = targetBrightness
                                        window.attributes = window.attributes.apply {
                                            screenBrightness = currentBrightness
                                        }
                                    }
                                    val brightnessPercent = (currentBrightness * 100f).roundToInt()
                                    showGestureHint(getString(R.string.brightness_percent, brightnessPercent), R.drawable.ic_lo_sun)
                                }

                                VerticalAdjustSide.RIGHT_VOLUME -> {
                                    val targetVolume = (gestureStartVolume + ratio * maxStreamVolume)
                                        .roundToInt()
                                        .coerceIn(0, maxStreamVolume)
                                    // Avoid a per-move IPC to read the current volume; track it locally.
                                    if (targetVolume != lastAppliedStreamVolume) {
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
                                        lastAppliedStreamVolume = targetVolume
                                    }
                                    val volumePercent = (targetVolume * 100f / maxStreamVolume).roundToInt()
                                    showGestureHint(getString(R.string.volume_percent, volumePercent), R.drawable.ic_lo_sound)
                                }
                            }
                        }

                        null -> Unit
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (!movedBeyondSlopInCurrentGesture && !switchedInCurrentGesture) {
                            toggleControls()
                        } else {
                            showControlsTemporarily()
                        }
                    }
                    activeGestureMode = null
                    switchedInCurrentGesture = false
                    movedBeyondSlopInCurrentGesture = false
                }
            }
            true
        }
    }

    private fun showGestureHint(message: String, icon: Int = 0) {
        if (gestureHintText.tag != icon) {
            gestureHintText.tag = icon
            gestureHintText.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
        }
        if (!gestureHintText.isVisible) {
            gestureHintText.alpha = 0f
            gestureHintText.animate().alpha(1f).setDuration(120L).start()
        }
        gestureHintText.text = message
        gestureHintText.isVisible = true
        gestureHintText.removeCallbacks(hideGestureHintRunnable)
        gestureHintText.postDelayed(hideGestureHintRunnable, 900)
    }

    private fun switchRoom(next: Boolean) {
        val state = viewModel.uiState.value
        if ((if (next) state.nextRoomId else state.previousRoomId) == null) return
        if (next) viewModel.playNext() else viewModel.playPrevious()
        // 只移动标题，不对 SurfaceView 做透明度或缩放变换。
        playerTitleText.animate().cancel()
        playerTitleText.translationX = (if (next) 24f else -24f) * resources.displayMetrics.density
        playerTitleText.alpha = 0f
        playerTitleText.animate().translationX(0f).alpha(1f).setDuration(200L).start()
    }

    private fun setupActions() {
        onBackPressedDispatcher.addCallback(this) {
            if (viewModel.uiState.value.fullScreenMode == FullScreenMode.NONE) finish() else viewModel.exitFullscreen()
        }
        backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        previousButton.setOnClickListener {
            switchRoom(next = false)
            showControlsTemporarily()
        }
        nextButton.setOnClickListener {
            switchRoom(next = true)
            showControlsTemporarily()
        }
        pauseButton.setOnClickListener {
            viewModel.togglePlayback()
            showControlsTemporarily()
        }
        playerErrorText.setOnClickListener { retryButton.performClick() }
        retryButton.setOnClickListener {
            retryButton.animate().cancel()
            retryButton.rotation = 0f
            retryButton.animate().rotation(360f).setDuration(380L).start()
            viewModel.manualRetry()
            showControlsTemporarily()
        }
        fullscreenButton.setOnClickListener {
            if (latestUiState.fullScreenMode == FullScreenMode.NONE) {
                if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    viewModel.setLandscapeFullscreen()
                } else {
                    viewModel.setPortraitFullscreen()
                }
            } else {
                viewModel.exitFullscreen()
            }
            showControlsTemporarily()
        }
        showControlsTemporarily()
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    latestUiState = state
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: DetailUiState) {
        if (appliedFullscreen != state.fullScreenMode) {
            appliedFullscreen = state.fullScreenMode
            applyFullscreen(state.fullScreenMode)
            val enterFullscreen = state.fullScreenMode == FullScreenMode.NONE
            fullscreenButton.setImageResource(if (enterFullscreen) R.drawable.ic_lo_expand else R.drawable.ic_lo_collapse)
            fullscreenButton.contentDescription = getString(if (enterFullscreen) R.string.fullscreen else R.string.exit_fullscreen)
        }

        networkStatusText.isVisible = !state.networkConnected
        if (!state.networkConnected) {
            networkStatusText.text = getString(R.string.network_lost)
        }

        val room = state.room
        playerPlatform.text = room?.platformTitle
        playerPlatform.isVisible = !room?.platformTitle.isNullOrBlank()
        retryButton.isEnabled = !state.loading
        if (room == null) {
            if (lastAppliedRoomId != null) {
                lastAppliedRoomId = null
                player.stop()
                player.clearMediaItems()
            }
            if (state.loading) {
                playerTitleText.text = getString(R.string.switching)
                playerErrorText.isVisible = false
            } else {
                playerTitleText.text = null
                playerErrorText.isVisible = true
                playerErrorText.text = getString(R.string.play_failed)
                showControlsTemporarily()
            }
            pauseButton.isEnabled = false
            updatePauseButton(false)
        } else {
            playerTitleText.text = room.title
            if (state.playerErrorMessage == null) {
                playerErrorText.isVisible = false
            }
            maybeApplyMedia(room, state.retryToken)
            player.playWhenReady = state.wantsPlay
            updatePauseButton(state.wantsPlay)
            pauseButton.isEnabled = !state.maxRetryReached
            if (!state.wantsPlay) showControlsTemporarily()
        }

        previousButton.isEnabled = state.previousRoomId != null
        nextButton.isEnabled = state.nextRoomId != null

        if (state.playerErrorMessage != null) {
            val displayMessage = if (state.maxRetryReached) {
                getString(R.string.max_retry_reached, state.playerErrorMessage)
            } else {
                state.playerErrorMessage
            }
            showControlsTemporarily()
            playerErrorText.isVisible = true
            playerErrorText.text = displayMessage
        }

        listOf(previousButton, nextButton, pauseButton, retryButton).forEach {
            it.alpha = if (it.isEnabled) 1f else 0.4f
        }
        renderLoadingState()
    }

    private fun renderLoadingState() {
        loadingView.isVisible = latestUiState.loading || isPlayerBuffering
    }

    private fun maybeApplyMedia(room: LiveRoomDetail, retryToken: Int) {
        val shouldReload = room.id != lastAppliedRoomId || retryToken != lastAppliedRetryToken
        if (!shouldReload) return

        lastAppliedRoomId = room.id
        lastAppliedRetryToken = retryToken

        val mediaItemBuilder = MediaItem.Builder().setUri(room.streamUrl)
        room.drmLicenseUrl?.let { drmLicense ->
            mediaItemBuilder.setDrmConfiguration(
                DrmConfiguration.Builder(C.WIDEVINE_UUID)
                    .setLicenseUri(drmLicense)
                    .build(),
            )
        }

        player.setMediaItem(mediaItemBuilder.build())
        player.prepare()
    }

    private fun updatePauseButton(playing: Boolean) {
        val icon = if (playing) R.drawable.ic_lo_pause else R.drawable.ic_lo_play
        if (pauseButton.tag == icon) return
        pauseButton.tag = icon
        pauseButton.animate().cancel()
        pauseButton.rotation = if (playing) -12f else 12f
        pauseButton.animate().rotation(0f).setDuration(160L).start()
        pauseButton.setImageResource(icon)
        pauseButton.contentDescription = getString(if (playing) R.string.pause else R.string.play)
    }

    private fun applyFullscreen(mode: FullScreenMode) {
        requestedOrientation = when (mode) {
            FullScreenMode.NONE -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            FullScreenMode.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            FullScreenMode.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        if (mode == FullScreenMode.NONE) {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun toggleControls() {
        if (!player.isPlaying) {
            showControlsTemporarily()
            return
        }
        setControlsVisible(!controlsVisible)
        if (controlsVisible) {
            scheduleControlsAutoHide()
        } else {
            rootView.removeCallbacks(hideControlsRunnable)
        }
    }

    private fun showControlsTemporarily() {
        setControlsVisible(true)
        scheduleControlsAutoHide()
    }

    private fun scheduleControlsAutoHide() {
        rootView.removeCallbacks(hideControlsRunnable)
        if (player.isPlaying) rootView.postDelayed(hideControlsRunnable, 3500L)
    }

    private fun setControlsVisible(visible: Boolean) {
        if (controlsVisible == visible) return
        controlsVisible = visible
        animateControlVisibility(playerTopBar, visible)
        animateControlVisibility(controlDock, visible)
    }

    private fun animateControlVisibility(view: View, visible: Boolean) {
        val offset = (if (view === playerTopBar) -10f else 10f) * resources.displayMetrics.density
        view.animate().cancel()
        if (visible) {
            if (!view.isVisible) {
                view.translationY = offset
                view.alpha = 0f
                view.isVisible = true
            }
            view.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(controlsFadeDurationMs)
                .start()
            return
        }

        if (!view.isVisible) return
        view.animate()
            .translationY(offset)
            .alpha(0f)
            .setDuration(controlsFadeDurationMs)
            .withEndAction {
                if (!controlsVisible) {
                    view.isVisible = false
                }
            }
            .start()
    }

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        gestureHintText.removeCallbacks(hideGestureHintRunnable)
        rootView.removeCallbacks(hideControlsRunnable)
        playerView.player = null
        player.removeListener(playerListener)
        player.release()
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        WindowCompat.getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
        // Restore system brightness that may have been changed by the brightness gesture.
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onDestroy()
    }

    companion object {
        private const val ROOM_ID_KEY = "roomId"

        fun createIntent(context: Context, roomId: String, query: String): Intent {
            return Intent(context, DetailActivity::class.java)
                .putExtra(ROOM_ID_KEY, roomId)
                .putExtra("query", query)
        }
    }
}
