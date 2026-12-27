package com.ho.lolive.presentation.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.google.common.truth.Truth.assertThat
import com.ho.lolive.core.common.AppResult
import com.ho.lolive.core.network.ConnectivityObserver
import com.ho.lolive.domain.model.LiveRoomDetail
import com.ho.lolive.domain.repository.LiveRepository
import com.ho.lolive.domain.usecase.GetAdjacentRoomUseCase
import com.ho.lolive.domain.usecase.GetRoomDetailUseCase
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailViewModelTest {
    private val connection = MutableStateFlow(true)
    private val repository = mockk<LiveRepository>()
    private val room = LiveRoomDetail("a", "music", "https://example.com/live", emptyList(), null)
    private lateinit var model: DetailViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(StandardTestDispatcher())
        val observer = mockk<ConnectivityObserver>()
        every { observer.observe() } returns connection
        coEvery { repository.getRoomDetail("a", false) } returns AppResult.Success(room)
        coEvery { repository.getPreviousRoomId("a", "music") } returns null
        coEvery { repository.getNextRoomId("a", "music") } returns "b"
        model = DetailViewModel(
            SavedStateHandle(mapOf("roomId" to "a", "query" to "music")),
            GetRoomDetailUseCase(repository),
            GetAdjacentRoomUseCase(repository),
            observer,
        )
    }

    @After
    fun teardown() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun pauseSurvivesReconnect() = runTest {
        runCurrent()
        val token = model.uiState.value.retryToken
        model.togglePlayback()
        connection.value = false
        runCurrent()
        connection.value = true
        advanceUntilIdle()
        assertThat(model.uiState.value.wantsPlay).isFalse()
        assertThat(model.uiState.value.retryToken).isEqualTo(token)
    }

    @Test
    fun failedSwitchRetriesTargetWithFreshUrl() = runTest {
        coEvery { repository.getRoomDetail("b", false) } returns AppResult.Error(IllegalStateException())
        coEvery { repository.getRoomDetail("b", true) } returns AppResult.Success(room.copy(id = "b"))
        coEvery { repository.getPreviousRoomId("b", "music") } returns "a"
        coEvery { repository.getNextRoomId("b", "music") } returns null
        runCurrent()
        model.playNext()
        runCurrent()
        assertThat(model.uiState.value.room).isNull()
        model.manualRetry()
        runCurrent()
        assertThat(model.uiState.value.room?.id).isEqualTo("b")
    }

    @Test
    fun stablePlaybackResetsBudgetAndTerminalErrorPersists() = runTest {
        runCurrent()
        repeat(5) {
            model.onPlayerError("failed")
            advanceUntilIdle()
        }
        model.onPlayingChanged(true)
        advanceUntilIdle()
        model.onPlayingChanged(false)
        repeat(5) {
            model.onPlayerError("failed")
            advanceUntilIdle()
            assertThat(model.uiState.value.maxRetryReached).isFalse()
        }
        model.onPlayerError("failed")
        advanceUntilIdle()
        assertThat(model.uiState.value.maxRetryReached).isTrue()
        assertThat(model.uiState.value.playerErrorMessage).isEqualTo("failed")
    }
}
