package com.ho.lolive.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.ho.lolive.data.local.entity.LiveRoomEntity

@Dao
interface LiveRoomDao {
    @Query(
        """
        SELECT * FROM live_rooms
        WHERE platformAddress = :platformAddress
          AND (
            :query = ''
            OR title LIKE '%' || :query || '%' ESCAPE '\'
          )
        ORDER BY updatedAt DESC
        """,
    )
    fun pagingSource(platformAddress: String, query: String): PagingSource<Int, LiveRoomEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rooms: List<LiveRoomEntity>)

    @Query("DELETE FROM live_rooms WHERE platformAddress = :platformAddress")
    suspend fun clearByPlatform(platformAddress: String)

    @Transaction
    suspend fun replacePlatformRooms(platformAddress: String, rooms: List<LiveRoomEntity>) {
        clearByPlatform(platformAddress)
        insertAll(rooms)
    }

    @Query("SELECT * FROM live_rooms WHERE id = :id LIMIT 1")
    suspend fun findById(id: String): LiveRoomEntity?

    @Query(
        """
        SELECT id FROM live_rooms
        WHERE platformAddress = :platformAddress
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\') AND updatedAt > :currentUpdatedAt
        ORDER BY updatedAt ASC, title COLLATE NOCASE ASC
        LIMIT 1
        """,
    )
    suspend fun findPreviousRoomId(platformAddress: String, currentUpdatedAt: Long, query: String): String?

    @Query(
        """
        SELECT id FROM live_rooms
        WHERE platformAddress = :platformAddress
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\') AND updatedAt < :currentUpdatedAt
        ORDER BY updatedAt DESC, title COLLATE NOCASE ASC
        LIMIT 1
        """,
    )
    suspend fun findNextRoomId(platformAddress: String, currentUpdatedAt: Long, query: String): String?

    @Query(
        """
        SELECT id FROM live_rooms
        WHERE platformAddress = :platformAddress
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY updatedAt ASC, title COLLATE NOCASE ASC
        LIMIT 1
        """,
    )
    suspend fun findOldestRoomId(platformAddress: String, query: String): String?

    @Query(
        """
        SELECT id FROM live_rooms
        WHERE platformAddress = :platformAddress
          AND (:query = '' OR title LIKE '%' || :query || '%' ESCAPE '\')
        ORDER BY updatedAt DESC, title COLLATE NOCASE ASC
        LIMIT 1
        """,
    )
    suspend fun findNewestRoomId(platformAddress: String, query: String): String?
}
