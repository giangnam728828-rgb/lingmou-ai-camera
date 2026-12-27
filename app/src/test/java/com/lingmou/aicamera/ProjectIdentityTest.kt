package com.lingmou.aicamera

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectIdentityTest {
    @Test
    fun applicationIdIsIndependent() {
        assertEquals("com.lingmou.aicamera", BuildConfig.APPLICATION_ID)
    }
}
