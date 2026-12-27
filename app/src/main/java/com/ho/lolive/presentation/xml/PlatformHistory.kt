package com.ho.lolive.presentation.xml

import android.content.Context

/** 只保存稳定地址，名称、图标和数量始终使用本次接口数据。 */
internal class PlatformHistory(context: Context) {
    private val preferences = context.getSharedPreferences("platform_history", Context.MODE_PRIVATE)

    fun addresses(): List<String> = (0 until 6).mapNotNull { preferences.getString("recent_$it", null) }

    fun select(address: String) {
        val editor = preferences.edit()
        recentAddresses(addresses(), address).forEachIndexed { index, value ->
            editor.putString("recent_$index", value)
        }
        editor.apply()
    }
}

internal fun recentAddresses(previous: List<String>, address: String): List<String> =
    (listOf(address) + previous).distinct().take(6)
