package com.raikaai.app.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatConstantsAndThemeTest {
    @Test
    fun themeModeIsStrictlyLightOrDark() {
        assertEquals(ChatConstants.THEME_DARK, ChatConstants.normalizeThemeMode("dark"))
        assertEquals(ChatConstants.THEME_DARK, ChatConstants.normalizeThemeMode("DARK"))
        assertEquals(ChatConstants.THEME_LIGHT, ChatConstants.normalizeThemeMode("light"))
        assertEquals(ChatConstants.THEME_LIGHT, ChatConstants.normalizeThemeMode("system"))
        assertEquals(ChatConstants.THEME_LIGHT, ChatConstants.normalizeThemeMode(null))
        assertEquals(ChatConstants.THEME_LIGHT, ChatConstants.normalizeThemeMode("oled_rainbow"))
    }

    @Test
    fun backendNormalizesNpuGpuCpu() {
        assertEquals(ChatConstants.BACKEND_NPU, ChatConstants.normalizeBackend("npu"))
        assertEquals(ChatConstants.BACKEND_NPU, ChatConstants.normalizeBackend("NPU"))
        assertEquals(ChatConstants.BACKEND_CPU, ChatConstants.normalizeBackend("cpu"))
        assertEquals(ChatConstants.BACKEND_GPU, ChatConstants.normalizeBackend("gpu"))
        assertEquals(ChatConstants.BACKEND_GPU, ChatConstants.normalizeBackend(null))
        assertEquals(ChatConstants.BACKEND_GPU, ChatConstants.normalizeBackend("unknown"))
    }
}
