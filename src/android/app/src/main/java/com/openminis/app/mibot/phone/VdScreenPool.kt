package com.openminis.app.mibot.phone

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.*

/**
 * [fork/vd-pool] 虚拟屏池管理 — 独立模块
 */
class VdScreenPool(private val context: Context) {
    private val _screens = MutableStateFlow<Map<Int, VdScreen>>(emptyMap())
    val screens: StateFlow<Map<Int, VdScreen>> = _screens.asStateFlow()

    private val poolLock = ReentrantLock()
    private var nextDisplayId = 100
    private val MAX_SCREENS = 5

    suspend fun createScreen(): Int = poolLock.withLock {
        if (_screens.value.size >= MAX_SCREENS) throw IllegalStateException("虚拟屏池已满")
        val id = nextDisplayId++
        val screen = VdScreen(context, id)
        _screens.value = _screens.value + (id to screen)
        id
    }

    suspend fun closeScreen(displayId: Int) = poolLock.withLock {
        val screen = _screens.value[displayId] ?: return@withLock
        screen.release()
        _screens.value = _screens.value - displayId
    }

    suspend fun selectScreen(displayId: Int) = poolLock.withLock {
        val screen = _screens.value[displayId] ?: throw IllegalArgumentException("屏不存在")
        screen.activate()
    }

    suspend fun screenshotOf(displayId: Int, maxSide: Int = 1280): ByteArray? = withContext(Dispatchers.Default) {
        val screen = _screens.value[displayId] ?: return@withContext null
        screen.captureBitmap(maxSide)
    }

    suspend fun launchOn(displayId: Int, packageName: String): String = withContext(Dispatchers.IO) {
        val screen = _screens.value[displayId] ?: return@withContext "screen not found"
        screen.startApp(packageName)
    }

    fun activeScreen(): Int? = _screens.value.values.find { it.isActive }?.displayId
}
