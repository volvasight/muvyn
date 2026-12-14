package com.volvasight.muvyn.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import com.volvasight.muvyn.data.shouldWarn
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LosslessWarningTest {
    @get:Rule val compose = createComposeRule()

    private var lossless = 0
    private var normal = 0
    private var cancel = 0

    private fun show() = compose.setContent {
        LosslessWarning(7, 200, 30, { lossless++ }, { normal++ }, { cancel++ })
    }

    @Test fun showsTheWarningAndBothSizes() {
        show()
        compose.onNodeWithText("Lossless is on").assertExists()
        compose.onNodeWithText("These 7 songs will save as large lossless files.").assertExists()
        compose.onNodeWithText("about 200 MB").assertExists()
        compose.onNodeWithText("about 30 MB").assertExists()
    }

    @Test fun eachButtonCallsOnlyItsOwnCallbackOnce() {
        show()
        compose.onNodeWithText("Save in Lossless").performClick()
        assertEquals(listOf(1, 0, 0), listOf(lossless, normal, cancel))
        compose.onNodeWithText("Save in normal quality").performClick()
        assertEquals(listOf(1, 1, 0), listOf(lossless, normal, cancel))
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf(1, 1, 1), listOf(lossless, normal, cancel))
    }

    @Test fun warnsOnlyWhenLosslessIsOnAndSomethingIsToSave() {
        assertTrue(shouldWarn(true, 3))
        assertFalse(shouldWarn(false, 3))
        assertFalse(shouldWarn(true, 0))
        assertFalse(shouldWarn(false, 0))
    }
}
