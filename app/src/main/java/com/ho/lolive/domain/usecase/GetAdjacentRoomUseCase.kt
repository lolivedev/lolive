package com.ho.lolive.domain.usecase

import com.ho.lolive.domain.repository.LiveRepository
import javax.inject.Inject

class GetAdjacentRoomUseCase @Inject constructor(
    private val repository: LiveRepository,
) {
    suspend fun previous(roomId: String, query: String): String? = repository.getPreviousRoomId(roomId, query)
    suspend fun next(roomId: String, query: String): String? = repository.getNextRoomId(roomId, query)
}
