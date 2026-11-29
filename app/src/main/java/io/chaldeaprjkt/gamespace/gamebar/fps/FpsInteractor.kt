/*
 * Copyright (C) 2025-2026 AxionOS
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.chaldeaprjkt.gamespace.gamebar.fps

import android.app.ActivityTaskManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.window.TaskFpsCallback
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class)
@Singleton
class FpsInteractor @Inject constructor(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val taskManager = ActivityTaskManager.getService()

    private val coroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _fpsHistory = MutableStateFlow<List<Float>>(emptyList())
    val fpsHistory: StateFlow<List<Float>> get() = _fpsHistory

    private val _currentFps = MutableStateFlow(0f)
    val currentFps: StateFlow<Float> get() = _currentFps

    private val _dynamicMaxFps = MutableStateFlow(60f)
    val dynamicMaxFps: StateFlow<Float> get() = _dynamicMaxFps

    val maxRefreshRate: Float by lazy {
        displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.mode?.refreshRate ?: 60f
    }

    private val historySize = 100
    private val bufferLock = Any()
    private val buffer = ArrayDeque<Float>(historySize)

    private val fpsFlow = MutableSharedFlow<Float>(extraBufferCapacity = 64)
    private var registered = false
    private var trackedTaskId: Int? = null
    private var collectJob: Job? = null

    private val fpsCallback = object : TaskFpsCallback() {
        override fun onFpsReported(fps: Float) {
            if (fps.isFinite() && fps >= 0f) {
                _currentFps.value = fps
                fpsFlow.tryEmit(fps)
            }
        }
    }

    fun resolveTaskId(packageName: String? = null): Int? {
        if (!packageName.isNullOrBlank()) {
            val rootTasks = runCatching { taskManager?.allRootTaskInfos }.getOrNull().orEmpty()
            val matched = rootTasks.firstOrNull { info ->
                info.topActivity?.packageName == packageName ||
                    info.baseActivity?.packageName == packageName
            }
            if (matched != null) return matched.taskId
        }
        return runCatching { taskManager?.focusedRootTaskInfo?.taskId }.getOrNull()
    }

    fun start(packageName: String? = null) {
        val taskId = resolveTaskId(packageName) ?: return
        if (registered && trackedTaskId == taskId) return
        if (registered) {
            dispose()
        }

        clearHistoryState()

        collectJob?.cancel()
        collectJob = coroutineScope.launch {
            fpsFlow
                .sample(1000)
                .map { fps ->
                    synchronized(bufferLock) {
                        val smoothed = (buffer.lastOrNull() ?: fps) * 0.75f + fps * 0.25f
                        if (buffer.size >= historySize) buffer.removeFirst()
                        buffer.addLast(smoothed)
                        val snapshot = buffer.toList()
                        val dynamicMax = snapshot.maxOrNull()?.coerceAtLeast(15f) ?: 60f
                        snapshot to dynamicMax
                    }
                }
                .flowOn(Dispatchers.Default)
                .collect { (snapshot, dynamicMax) ->
                    _fpsHistory.value = snapshot
                    _dynamicMaxFps.value = dynamicMax
                }
        }

        runCatching {
            wm.registerTaskFpsCallback(taskId, Runnable::run, fpsCallback)
            trackedTaskId = taskId
            registered = true
        }.onFailure { e ->
            Log.w(TAG, "Failed to register TaskFpsCallback for taskId=$taskId", e)
            collectJob?.cancel()
            collectJob = null
        }
    }

    fun dispose() {
        collectJob?.cancel()
        collectJob = null
        if (registered) {
            registered = false
            trackedTaskId = null
            runCatching {
                wm.unregisterTaskFpsCallback(fpsCallback)
            }.onFailure { e ->
                Log.w(TAG, "Failed to unregister TaskFpsCallback", e)
            }
        }
        clearHistoryState()
    }

    private fun clearHistoryState() {
        synchronized(bufferLock) {
            buffer.clear()
        }
        _fpsHistory.value = emptyList()
        _currentFps.value = 0f
        _dynamicMaxFps.value = 60f
    }

    companion object {
        private const val TAG = "FpsInteractor"
    }
}
