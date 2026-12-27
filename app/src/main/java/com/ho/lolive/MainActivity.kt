package com.ho.lolive

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.CombinedLoadStates
import androidx.paging.LoadState
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.ho.lolive.domain.model.AppUpdateInfo
import com.ho.lolive.domain.model.LivePlatform
import com.ho.lolive.presentation.home.HomeUiState
import com.ho.lolive.presentation.home.HomeViewModel
import com.ho.lolive.presentation.home.UpdateCheckToast
import com.ho.lolive.presentation.xml.InteractionRefreshRate
import com.ho.lolive.presentation.xml.PlatformSelectorBottomSheet
import com.ho.lolive.presentation.xml.RoomPagingAdapter
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val refreshRate by lazy { InteractionRefreshRate(window) }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) refreshRate.boost()
        return super.dispatchTouchEvent(event)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) refreshRate.boost() else refreshRate.release()
    }

    private val viewModel: HomeViewModel by viewModels()

    private lateinit var rootView: View
    private lateinit var header: View
    private var brandHeight = 0
    private lateinit var searchEdit: TextInputEditText
    private lateinit var platformMeta: TextView
    private lateinit var switchPlatformButton: TextView
    private lateinit var grid: GridLayoutManager
    private var searching = false
    private val closeSearch = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = setSearch(false)
    }
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var recyclerView: RecyclerView
    private lateinit var listLoading: View
    private lateinit var emptyState: View
    private lateinit var emptyText: TextView
    private lateinit var emptyActionButton: MaterialButton

    private var animatePlatformChange = false
    private var openingRoom = false
    private val roomAdapter = RoomPagingAdapter { roomId ->
        if (!openingRoom && lifecycle.currentState == Lifecycle.State.RESUMED) {
            openingRoom = true
            val intent = DetailActivity.createIntent(this, roomId, latestState.query.trim())
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                startActivity(intent)
            } else {
                val transition = android.app.ActivityOptions.makeCustomAnimation(this, R.anim.detail_enter, R.anim.home_exit)
                startActivity(intent, transition.toBundle())
            }
        }
    }

    private var renderedPlatform: LivePlatform? = null
    private var latestLoadStates: CombinedLoadStates? = null
    private var latestUpdateInfo: AppUpdateInfo? = null
    private var latestState: HomeUiState = HomeUiState()
    private var lastShownError: String? = null
    private var platformDialog: android.app.Dialog? = null
    private var updateDialogShowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        bindViews()
        searching = savedInstanceState?.getBoolean("searching") ?: viewModel.uiState.value.query.isNotBlank()
        setupHeader(savedInstanceState == null)
        setupInsets()
        setupList()
        setupActions()
        observeUi()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.mainRoot)
        header = findViewById(R.id.homeHeader)
        searchEdit = findViewById(R.id.searchEdit)
        platformMeta = findViewById(R.id.platformMeta)
        switchPlatformButton = findViewById(R.id.switchPlatformButton)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        recyclerView = findViewById(R.id.roomsRecycler)
        listLoading = findViewById(R.id.listLoading)
        emptyState = findViewById(R.id.emptyState)
        emptyText = findViewById(R.id.emptyText)
        emptyActionButton = findViewById(R.id.emptyActionButton)
    }

    override fun onResume() {
        super.onResume()
        openingRoom = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("searching", searching)
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        platformDialog?.dismiss()
        // 在下一次布局之前换列，避免 RecyclerView 在布局中吞掉 requestLayout。
        updateColumns(newConfig.screenWidthDp)
        layoutHeader()
        ViewCompat.requestApplyInsets(rootView)
    }

    private fun setupHeader(animate: Boolean) {
        val accent = getColor(R.color.home_accent)
        val brand = findViewById<TextView>(R.id.wordmark)
        brand.text = android.text.SpannableString(getString(R.string.app_name)).apply {
            setSpan(android.text.style.ForegroundColorSpan(accent), 2, length, 0)
        }
        if (animate) {
            val signal = findViewById<View>(R.id.brandSignal)
            signal.scaleY = 0.25f
            signal.animate().scaleY(1f).setDuration(250L).start()
        }
        val chevron = getDrawable(R.drawable.ic_lo_down)?.mutate()
        chevron?.setTint(accent)
        switchPlatformButton.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null)
        swipeRefresh.setColorSchemeColors(accent)
        swipeRefresh.setProgressBackgroundColorSchemeColor(getColor(R.color.home_card))
        // 折叠仅平移顶部容器。列表使用可滚出的顶部内边距，不在每帧改变布局高度。
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (brandHeight == 0) return
                if (!view.canScrollVertically(-1)) {
                    moveHeader(0f)
                } else if (dy != 0) {
                    moveHeader(header.translationY - dy)
                }
            }

            override fun onScrollStateChanged(view: RecyclerView, newState: Int) {
                if (brandHeight == 0) return
                header.animate().cancel()
                platformMeta.animate().cancel()
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    val hide = header.translationY < -brandHeight / 2f && view.canScrollVertically(-1)
                    header.animate().translationY(if (hide) -brandHeight.toFloat() else 0f).setDuration(160).start()
                    platformMeta.animate().alpha(if (hide) 0f else 1f).setDuration(120).start()
                }
            }
        })
        onBackPressedDispatcher.addCallback(this, closeSearch)
        layoutHeader()
    }

    private fun moveHeader(offset: Float) {
        val y = offset.coerceIn(-brandHeight.toFloat(), 0f)
        if (header.translationY == y) return
        header.translationY = y
        platformMeta.alpha = (1f + y * 2.5f / brandHeight).coerceIn(0f, 1f)
    }

    private fun layoutHeader() {
        val compact = resources.configuration.screenHeightDp < 480
        findViewById<View>(R.id.brandRow).isVisible = !compact && !searching
        findViewById<View>(R.id.platformRow).isVisible = !searching
        findViewById<View>(R.id.headerActions).isVisible = !searching
        findViewById<View>(R.id.roomSearchBox).isVisible = searching
        platformMeta.alpha = if (compact) 0f else 1f
        closeSearch.isEnabled = searching
        header.animate().cancel()
        platformMeta.animate().cancel()
        header.translationY = 0f
        brandHeight = if (compact || searching) 0 else resources.getDimensionPixelSize(R.dimen.brand_height)
        recyclerView.updatePadding(top = brandHeight + (4 * resources.displayMetrics.density).toInt())
        val actionHeight = resources.getDimensionPixelSize(R.dimen.action_height)
        val content = findViewById<View>(R.id.roomContent)
        val params = content.layoutParams as android.widget.FrameLayout.LayoutParams
        params.topMargin = actionHeight + if (searching) resources.getDimensionPixelSize(R.dimen.page_inset) else 0
        content.layoutParams = params
        swipeRefresh.setProgressViewEndTarget(true, brandHeight + (64 * resources.displayMetrics.density).toInt())
    }

    private fun setSearch(open: Boolean) {
        searching = open
        val ime = WindowInsetsControllerCompat(window, searchEdit)
        if (!open) {
            ime.hide(WindowInsetsCompat.Type.ime())
            searchEdit.text?.clear()
            searchEdit.clearFocus()
        }
        layoutHeader()
        if (open) {
            val box = findViewById<View>(R.id.roomSearchBox)
            box.alpha = 0f
            box.translationY = -8f * resources.displayMetrics.density
            box.animate().alpha(1f).translationY(0f).setDuration(180).start()
            searchEdit.requestFocus()
            ime.show(WindowInsetsCompat.Type.ime())
        }
    }

    private fun updateColumns(widthDp: Int) {
        if (widthDp <= 0) return
        val columns = columnsForWidth(widthDp)
        if (grid.spanCount == columns) return
        val first = grid.findFirstVisibleItemPosition()
        val offset = grid.findViewByPosition(first)?.let {
            (grid.getDecoratedTop(it) - recyclerView.paddingTop).toFloat() / it.height.coerceAtLeast(1)
        } ?: 0f
        val cardWidth = (widthDp - 20f) / columns - 12f
        val top = (offset.coerceIn(-1f, 0f) * cardWidth * resources.displayMetrics.density * 1.25f).toInt()
        grid.spanCount = columns
        if (first >= 0) grid.scrollToPositionWithOffset(first, top)
    }

    private fun setupInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            rootView.updatePadding(
                left = bars.left,
                top = bars.top,
                right = bars.right,
                bottom = maxOf(bars.bottom, keyboard.bottom),
            )
            insets
        }
    }

    private fun setupList() {
        grid = GridLayoutManager(this, columnsForWidth(resources.configuration.screenWidthDp))
        recyclerView.layoutManager = grid
        recyclerView.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) {
                recyclerView.post { updateColumns((recyclerView.width / resources.displayMetrics.density).toInt()) }
            }
        }
        recyclerView.setItemViewCacheSize(4)
        recyclerView.setHasFixedSize(true)
        recyclerView.itemAnimator = null
        refreshRate.track(recyclerView)
        recyclerView.adapter = roomAdapter
        roomAdapter.addOnPagesUpdatedListener {
            if (animatePlatformChange && roomAdapter.itemCount > 0) {
                animatePlatformChange = false
                recyclerView.scrollToPosition(0)
                recyclerView.animate().cancel()
                recyclerView.alpha = 0.65f
                recyclerView.animate().alpha(1f).setDuration(180L).start()
            }
        }
        roomAdapter.addLoadStateListener { states ->
            latestLoadStates = states
            renderListState()
        }
    }

    private fun setupActions() {
        findViewById<View>(R.id.openSearch).setOnClickListener { setSearch(true) }
        findViewById<View>(R.id.closeSearch).setOnClickListener { setSearch(false) }
        findViewById<View>(R.id.openMore).setOnClickListener { anchor ->
            val menu = PopupMenu(this, anchor)
            menu.inflate(R.menu.main_actions)
            menu.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    R.id.action_refresh -> {
                        viewModel.refreshPlatforms()
                        true
                    }
                    R.id.action_appearance -> {
                        showThemePicker()
                        true
                    }
                    R.id.action_check_update -> {
                        if (viewModel.uiState.value.isCheckingUpdate) {
                            Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
                        } else {
                            viewModel.checkUpdateManually()
                        }
                        true
                    }
                    else -> false
                }
            }
            menu.show()
        }

        switchPlatformButton.setOnClickListener {
            showPlatformSelector()
        }
        emptyActionButton.setOnClickListener {
            if (searching && searchEdit.text?.isNotBlank() == true && latestState.errorMessage == null) {
                searchEdit.text?.clear()
            } else {
                onRefreshRequested()
            }
        }
        swipeRefresh.setOnRefreshListener {
            onRefreshRequested()
        }
        searchEdit.doAfterTextChanged { editable ->
            viewModel.onQueryChanged(editable?.toString().orEmpty())
        }
    }

    private fun observeUi() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.pagedRooms.collectLatest { pagingData ->
                        roomAdapter.submitData(pagingData)
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        if (latestState.platforms != state.platforms) platformDialog?.dismiss()
                        latestState = state
                        renderHomeState(state)
                    }
                }
            }
        }
    }

    private fun onRefreshRequested() {
        viewModel.refresh()
    }

    private fun renderHomeState(state: HomeUiState) {

        val selectedPlatform = state.platforms.firstOrNull { it.address == state.selectedPlatformAddress }
        if (selectedPlatform != renderedPlatform) {
            switchPlatformButton.text = selectedPlatform?.title ?: getString(R.string.select_platform)
            platformMeta.text = selectedPlatform?.let { getString(R.string.live_count, it.onlineCount) }.orEmpty()
            renderedPlatform = selectedPlatform
        }

        val errorMessage = state.errorMessage?.takeIf { it.isNotBlank() }
        if (errorMessage != null && errorMessage != lastShownError) {
            lastShownError = errorMessage
            Toast.makeText(this, R.string.load_error, Toast.LENGTH_SHORT).show()
        } else if (errorMessage == null) {
            lastShownError = null
        }

        state.updateCheckToast?.let { toast ->
            val messageRes = when (toast) {
                UpdateCheckToast.ALREADY_LATEST -> R.string.update_already_latest
                UpdateCheckToast.CHECK_FAILED -> R.string.update_check_failed
            }
            Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
            viewModel.consumeUpdateCheckToast()
        }

        if (state.availableUpdate != latestUpdateInfo) {
            latestUpdateInfo = state.availableUpdate
            state.availableUpdate?.let { update ->
                showUpdateDialog(update)
            }
        }

        renderListState()
    }

    private fun renderListState() {
        val state = latestState
        val refreshState = latestLoadStates?.refresh
        val isLoading = state.isLoadingPlatforms || state.isRefreshingRooms || refreshState is LoadState.Loading
        val adapterEmpty = roomAdapter.itemCount == 0

        swipeRefresh.isRefreshing = !adapterEmpty && (state.isRefreshingRooms || state.isLoadingPlatforms)
        listLoading.isVisible = isLoading && adapterEmpty

        val refreshError = (refreshState as? LoadState.Error)?.error?.localizedMessage
        val stateError = state.errorMessage?.takeIf { it.isNotBlank() }
        val emptyMessage = when {
            !refreshError.isNullOrBlank() || !stateError.isNullOrBlank() -> getString(R.string.load_error)
            state.platforms.isEmpty() -> getString(R.string.empty_platforms)
            state.query.isNotBlank() -> getString(R.string.no_matches)
            else -> getString(R.string.empty_text)
        }

        val showEmpty = !isLoading && adapterEmpty
        emptyState.isVisible = showEmpty
        emptyText.text = emptyMessage
        emptyActionButton.text = if (!stateError.isNullOrBlank() || !refreshError.isNullOrBlank()) {
            getString(R.string.retry)
        } else if (state.query.isNotBlank()) {
            getString(R.string.clear_search)
        } else {
            getString(R.string.refresh)
        }
    }

    private fun showPlatformSelector() {
        val state = viewModel.uiState.value
        if (state.platforms.isEmpty()) {
            Toast.makeText(this, R.string.empty_platforms, Toast.LENGTH_SHORT).show()
            return
        }
        platformDialog = PlatformSelectorBottomSheet.show(
            context = this,
            allPlatforms = state.platforms,
            selectedAddress = state.selectedPlatformAddress,
        ) { address ->
            if (address != latestState.selectedPlatformAddress) {
                animatePlatformChange = true
                viewModel.onPlatformSelected(address)
            }
        }
    }

    private fun showThemePicker() {
        val modes = listOf(
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
            AppCompatDelegate.MODE_NIGHT_NO,
            AppCompatDelegate.MODE_NIGHT_YES,
        )
        val names = arrayOf(
            getString(R.string.system_theme),
            getString(R.string.light_theme),
            getString(R.string.dark_theme),
        )
        val current = modes.indexOf(AppCompatDelegate.getDefaultNightMode()).coerceAtLeast(0)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.appearance)
            .setSingleChoiceItems(names, current) { dialog, index ->
                dialog.dismiss()
                getSharedPreferences("appearance", MODE_PRIVATE).edit().putInt("mode", modes[index]).apply()
                AppCompatDelegate.setDefaultNightMode(modes[index])
            }
            .show()
    }

    private fun showUpdateDialog(update: AppUpdateInfo) {
        if (updateDialogShowing) return
        updateDialogShowing = true
        MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.update_available_title))
            .setMessage(getString(R.string.update_available_message, update.versionName))
            .setPositiveButton(getString(R.string.update_now)) { _, _ ->
                // 去更新：只关弹窗，不忽略版本，下次启动仍可提醒。
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releaseUrl)))
                viewModel.dismissUpdateDialog(ignoreVersion = false)
            }
            .setNegativeButton(getString(R.string.update_later)) { _, _ ->
                // 稍后：忽略该版本，避免自动检查反复弹窗。
                viewModel.dismissUpdateDialog(ignoreVersion = true)
            }
            .setOnCancelListener {
                // 点遮罩/返回：与稍后一致，忽略该版本。
                viewModel.dismissUpdateDialog(ignoreVersion = true)
            }
            .setOnDismissListener {
                updateDialogShowing = false
            }
            .setCancelable(true)
            .show()
    }

    override fun onDestroy() {
        platformDialog?.dismiss()
        recyclerView.adapter = null
        super.onDestroy()
    }
}

internal fun columnsForWidth(widthDp: Int): Int = (widthDp / 185).coerceIn(2, 6)
