package com.ho.lolive

import com.google.common.truth.Truth.assertThat
import com.ho.lolive.presentation.xml.recentAddresses
import org.junit.Test

class HomeDesignTest {
    @Test
    fun gridRespondsToUsableWidth() {
        assertThat(listOf(320, 393, 600, 820, 960, 1440).map(::columnsForWidth))
            .containsExactly(2, 2, 3, 4, 5, 6).inOrder()
    }

    @Test
    fun recentSelectionMovesToFrontWithoutDuplicates() {
        assertThat(recentAddresses(listOf("a", "b", "c"), "b"))
            .containsExactly("b", "a", "c").inOrder()
    }

    @Test
    fun recentSelectionDropsOnlyOldestAddress() {
        assertThat(recentAddresses(listOf("a", "b", "c", "d", "e", "f"), "g"))
            .containsExactly("g", "a", "b", "c", "d", "e").inOrder()
    }
}
