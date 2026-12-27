package com.ho.lolive.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.ho.lolive.BuildConfig
import com.ho.lolive.core.common.AppResult
import com.ho.lolive.core.common.Logger
import com.ho.lolive.core.network.ConnectivityObserver
import com.ho.lolive.data.local.UpdatePreferences
import com.ho.lolive.domain.model.AppUpdateInfo
import com.ho.lolive.domain.model.LivePlatform
import com.ho.lolive.domain.usecase.CheckAppUpdateUseCase
import com.ho.lolive.domain.usecase.GetPlatformsUseCase
import com.ho.lolive.domain.usecase.ObserveRoomsUseCase
import com.ho.lolive.domain.usecase.RefreshRoomsUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val observeRoomsUseCase: ObserveRoomsUseCase,
    private val getPlatformsUseCase: GetPlatformsUseCase,
    private val refreshRoomsUseCase: RefreshRoomsUseCase,
    private val checkAppUpdateUseCase: CheckAppUpdateUseCase,
    private val updatePreferences: UpdatePreferences,
    connectivityObserver: ConnectivityObserver,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val queryState = MutableStateFlow("")
    private val selectedPlatformKey = MutableStateFlow<String?>(null)
    private var platformsLoadJob: Job? = null
    private var refreshGeneration = 0L
    private var refreshJob: Job? = null
    private var updateCheckJob: Job? = null

    val pagedRooms = combine(
        selectedPlatformKey,
        queryState.debounce(350).distinctUntilChanged(),
    ) { platformAddress, query ->
        platformAddress to query
    }
        .distinctUntilChanged()
        .flatMapLatest { (platformAddress, query) ->
            if (platformAddress.isNullOrBlank()) {
                flowOf(PagingData.empty())
            } else {
                observeRoomsUseCase(platformAddress, query)
            }
        }
        .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            connectivityObserver.observe().collect { connected ->
                val previousConnected = _uiState.value.networkConnected
                _uiState.update { it.copy(networkConnected = connected) }
                val reconnected = !previousConnected && connected
                if (!reconnected) return@collect

                val state = _uiState.value
                if (state.platforms.isEmpty()) {
                    loadPlatforms()
                } else {
                    // 网络恢复后补刷当前平台房间，避免断网失败后列表一直空着。
                    val selected = state.platforms.firstOrNull {
                        it.address == state.selectedPlatformAddress
                    }
                    if (selected != null) {
                        loadRoomsForPlatform(selected)
                    }
                }
            }
        }
        loadPlatforms()
        checkForUpdate(fromUser = false)
    }

    fun onQueryChanged(newQuery: String) {
        _uiState.update { it.copy(query = newQuery) }
        queryState.value = newQuery.trim()
    }

    fun onPlatformSelected(address: String) {
        val state = _uiState.value
        if (state.selectedPlatformAddress == address) return

        val selected = state.platforms.firstOrNull { it.address == address } ?: return
        selectedPlatformKey.value = selected.address
        _uiState.update { it.copy(selectedPlatformAddress = address, errorMessage = null) }
        loadRoomsForPlatform(selected)
    }

    fun refresh() {
        val state = _uiState.value
        val selected = state.platforms.firstOrNull { it.address == state.selectedPlatformAddress }
        if (selected != null) {
            loadRoomsForPlatform(selected)
        } else {
            loadPlatforms()
        }
    }

    fun refreshPlatforms() {
        loadPlatforms()
    }

    /** 菜单手动触发检查更新。 */
    fun checkUpdateManually() {
        checkForUpdate(fromUser = true)
    }

    /**
     * @param ignoreVersion true 表示用户选择稍后/关闭，记录后自动检查不再弹该版本；
     *                      false 表示去更新后仅关闭弹窗，下次启动仍可提醒。
     */
    fun dismissUpdateDialog(ignoreVersion: Boolean = false) {
        val current = _uiState.value.availableUpdate
        if (ignoreVersion && current != null) {
            updatePreferences.ignoreVersion(current)
        }
        _uiState.update { it.copy(availableUpdate = null) }
    }

    fun consumeUpdateCheckToast() {
        _uiState.update { it.copy(updateCheckToast = null) }
    }

    private fun loadPlatforms() {
        if (platformsLoadJob?.isActive == true) return

        platformsLoadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPlatforms = true, errorMessage = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    getPlatformsUseCase()
                }
                when (result) {
                    is AppResult.Success -> {
                        val onlinePlatforms = result.data.filter { it.onlineCount > 0 }
                        val platforms = onlinePlatforms.ifEmpty { result.data }
                        val preferredAddress = _uiState.value.selectedPlatformAddress
                        val selected = platforms.firstOrNull { it.address == preferredAddress }
                            ?: platforms.firstOrNull()

                        if (selected == null) {
                            refreshGeneration++
                            refreshJob?.cancel()
                        }
                        selectedPlatformKey.value = selected?.address
                        _uiState.update {
                            it.copy(
                                platforms = platforms,
                                selectedPlatformAddress = selected?.address,
                                isRefreshingRooms = selected != null && it.isRefreshingRooms,
                                isLoadingPlatforms = false,
                                errorMessage = null,
                            )
                        }

                        if (selected != null) {
                            loadRoomsForPlatform(selected)
                        }
                    }

                    is AppResult.Error -> {
                        _uiState.update {
                            it.copy(
                                isLoadingPlatforms = false,
                                errorMessage = result.message ?: "unknown error",
                            )
                        }
                    }

                    AppResult.Loading -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                _uiState.update { state ->
                    if (state.isLoadingPlatforms) state.copy(isLoadingPlatforms = false) else state
                }
            }
        }
    }

    private fun loadRoomsForPlatform(platform: LivePlatform) {
        // Cancel any in-flight refresh (e.g. for a different platform) so switching platforms is
        // never silently dropped by a stale in-progress request.
        val generation = ++refreshGeneration
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingRooms = true, errorMessage = null) }
            try {
                val result = withContext(Dispatchers.IO) {
                    refreshRoomsUseCase(platform)
                }
                when (result) {
                    is AppResult.Success -> Unit
                    is AppResult.Error -> {
                        _uiState.update {
                            it.copy(errorMessage = result.message ?: "unknown error")
                        }
                    }
                    AppResult.Loading -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                // 同一平台也可能连续刷新，旧请求不能关闭新请求的动画。
                if (generation == refreshGeneration) {
                    _uiState.update { it.copy(isRefreshingRooms = false) }
                }
            }
        }
    }

    private fun checkForUpdate(fromUser: Boolean) {
        if (updateCheckJob?.isActive == true) {
            if (!fromUser) return
            // 用户手动点检查时取消静默任务，立即重新查。
            updateCheckJob?.cancel()
        }

        updateCheckJob = viewModelScope.launch {
            if (fromUser) {
                _uiState.update {
                    it.copy(isCheckingUpdate = true, updateCheckToast = null)
                }
            }
            try {
                val result = withContext(Dispatchers.IO) {
                    checkAppUpdateUseCase(
                        currentVersionName = BuildConfig.VERSION_NAME,
                        currentVersionCode = BuildConfig.VERSION_CODE,
                    )
                }

                when (result) {
                    is AppResult.Success -> handleUpdateCheckSuccess(result.data, fromUser)
                    is AppResult.Error -> handleUpdateCheckError(result, fromUser)
                    AppResult.Loading -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } finally {
                if (fromUser) {
                    _uiState.update { it.copy(isCheckingUpdate = false) }
                }
            }
        }
    }

    private fun handleUpdateCheckSuccess(update: AppUpdateInfo?, fromUser: Boolean) {
        if (update == null) {
            if (fromUser) {
                _uiState.update {
                    it.copy(
                        availableUpdate = null,
                        updateCheckToast = UpdateCheckToast.ALREADY_LATEST,
                    )
                }
            }
            return
        }

        // 自动检查：用户已忽略的版本不再弹窗；手动检查仍提示。
        if (!fromUser && updatePreferences.isVersionIgnored(update)) {
            return
        }

        _uiState.update {
            it.copy(
                availableUpdate = update,
                updateCheckToast = null,
            )
        }
    }

    private fun handleUpdateCheckError(result: AppResult.Error, fromUser: Boolean) {
        Logger.e("checkForUpdate failed", result.throwable)
        if (fromUser) {
            _uiState.update {
                it.copy(updateCheckToast = UpdateCheckToast.CHECK_FAILED)
            }
        }
    }
}
