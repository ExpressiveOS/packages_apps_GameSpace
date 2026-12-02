/*
 * Copyright (C) 2020 The exTHmUI Open Source Project
 * Copyright (C) 2021 AOSP-Krypton Project
 * Copyright (C) 2022 Nameless-AOSP Project
 * Copyright (C) 2023 the risingOS android Project
 * Copyright (C) 2022-2024 crDroid Android Project
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.chaldeaprjkt.gamespace.gamebar

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.RemoteException
import android.os.UserHandle
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import androidx.core.animation.addListener
import androidx.core.graphics.ColorUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ServiceScoped
import io.chaldeaprjkt.gamespace.R
import io.chaldeaprjkt.gamespace.data.AppSettings
import io.chaldeaprjkt.gamespace.utils.dp
import java.util.LinkedList
import javax.inject.Inject

interface DanmakuServiceInterface {
    val danmakuNotificationMode: Boolean
    fun showNotificationAsOverlay(danmakuText: String)
    fun getApplabel(packageName: String): String
}

@ServiceScoped
class DanmakuService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appSettings: AppSettings
) : DanmakuServiceInterface {

    private var notificationListener: DanmakuServiceListener? = null

    private val notificationOverlay = TextView(context).apply {
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(16.dp, 9.dp, 16.dp, 9.dp)
        isFocusable = false
        isClickable = false
    }

    private val windowManager: WindowManager = context.getSystemService(WindowManager::class.java)!!

    private val handler = Handler(Looper.getMainLooper())

    private val notificationStack = LinkedList<String>()

    private var layoutParams: LayoutParams = LayoutParams().apply {
        width = LayoutParams.WRAP_CONTENT
        height = LayoutParams.WRAP_CONTENT
        flags = flags or LayoutParams.FLAG_NOT_FOCUSABLE or
                LayoutParams.FLAG_NOT_TOUCHABLE or
                LayoutParams.FLAG_HARDWARE_ACCELERATED
        type = LayoutParams.TYPE_SECURE_SYSTEM_OVERLAY
        format = PixelFormat.TRANSLUCENT
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

    private var isPortrait: Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    private var verticalOffsetLandscape = 0
    private var verticalOffsetPortrait = 0
    private var topCutoutInset = 0

    private var overlayAlphaAnimator: ValueAnimator? = null
    private var overlayPositionAnimator: ValueAnimator? = null

    fun init() {
        unregisterListener()
        notificationListener = DanmakuServiceListener().also {
            it.danmakuServiceInterface = this
        }
        updateParams()
        registerListener()
    }

    fun updateConfiguration(newConfig: Configuration) {
        isPortrait = newConfig.orientation == Configuration.ORIENTATION_PORTRAIT
        overlayAlphaAnimator?.end()
        overlayPositionAnimator?.end()
        updateParams()
        updateViewLayoutSafely(layoutParams)
    }

    fun destroy() {
        unregisterListener()
        handler.removeCallbacksAndMessages(null)
        notificationStack.clear()
        overlayAlphaAnimator?.cancel()
        overlayAlphaAnimator = null
        overlayPositionAnimator?.cancel()
        overlayPositionAnimator = null
        removeViewSafely()
    }

    private fun registerListener() {
        val listener = notificationListener ?: return
        val componentName = ComponentName(context, DanmakuServiceListener::class.java)
        try {
            listener.registerAsSystemService(
                context,
                componentName,
                UserHandle.USER_CURRENT
            )
        } catch (e: RemoteException) {
            Log.e(TAG, "RemoteException while registering danmaku service", e)
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException while registering danmaku service", e)
        }
    }

    private fun unregisterListener() {
        val listener = notificationListener ?: return
        listener.danmakuServiceInterface = null
        notificationListener = null
        try {
            listener.unregisterAsSystemService()
        } catch (e: RemoteException) {
            Log.e(TAG, "RemoteException while unregistering danmaku service", e)
        }
    }

    private fun applyOverlayStyle() {
        val surfaceColor = context.getColor(android.R.color.system_surface_container_high_dark)
        val onSurfaceColor = context.getColor(android.R.color.system_on_surface_dark)
        val outlineColor = context.getColor(android.R.color.system_outline_variant_dark)
        notificationOverlay.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(ColorUtils.setAlphaComponent(surfaceColor, (0.92f * 255).toInt()))
            setStroke(
                1.dp.coerceAtLeast(1),
                ColorUtils.setAlphaComponent(outlineColor, (0.55f * 255).toInt())
            )
        }
        notificationOverlay.setTextColor(onSurfaceColor)
    }

    private fun updateParams() {
        with(context.resources) {
            verticalOffsetLandscape =
                getDimensionPixelSize(R.dimen.notification_vertical_offset_landscape)
            verticalOffsetPortrait =
                getDimensionPixelSize(R.dimen.notification_vertical_offset_portrait)
        }
        val metrics = windowManager.currentWindowMetrics
        val cutout = metrics.windowInsets.displayCutout
        topCutoutInset = cutout?.safeInsetTop ?: 0
        val sideCutout = maxOf(cutout?.safeInsetLeft ?: 0, cutout?.safeInsetRight ?: 0)
        val safeWidth = (metrics.bounds.width() - sideCutout * 2 - 24.dp).coerceAtLeast(160.dp)

        layoutParams.y = getOffsetForPosition()
        layoutParams.width = LayoutParams.WRAP_CONTENT
        notificationOverlay.maxWidth = (NOTIFICATION_MAX_WIDTH * safeWidth) / 100
        notificationOverlay.setTextSize(
            TypedValue.COMPLEX_UNIT_SP,
            if (isPortrait) NOTIFICATION_SIZE_PORTRAIT_SP else NOTIFICATION_SIZE_LANDSCAPE_SP
        )
        applyOverlayStyle()
    }

    private fun getOffsetForPosition(): Int {
        val baseOffset = if (isPortrait) verticalOffsetPortrait else verticalOffsetLandscape
        return maxOf(baseOffset, topCutoutInset + 12.dp)
    }

    override fun showNotificationAsOverlay(notification: String) {
        if (notificationOverlay.parent == null) {
            updateParams()
            notificationOverlay.alpha = 0f
            notificationOverlay.text = notification
            val added = runCatching {
                windowManager.addView(notificationOverlay, layoutParams)
            }.onFailure { e ->
                Log.w(TAG, "Failed to add danmaku overlay", e)
            }.isSuccess
            if (added) {
                pushNotification()
            }
        } else {
            if (notificationStack.size >= MAX_QUEUED_NOTIFICATIONS) {
                notificationStack.pollFirst()
            }
            notificationStack.add(notification)
        }
    }

    override fun getApplabel(packageName: String): String {
        return try {
            val appInfo = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(appInfo).toString()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve app label for $packageName", e)
            ""
        }
    }

    override val danmakuNotificationMode: Boolean
        get() = appSettings.danmakuNotification

    private fun pushNotification() {
        val end = getOffsetForPosition().toFloat()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            layoutParams.y = end.toInt()
            updateViewLayoutSafely(layoutParams)
            notificationOverlay.alpha = 1f
            handler.postDelayed({ popNotification() }, DISPLAY_NOTIFICATION_DURATION)
            return
        }
        val slideDelta = (end * SLIDE_ANIMATION_DISTANCE_FACTOR).coerceAtMost(24.dp.toFloat())
        val start = (end - slideDelta).coerceAtLeast(topCutoutInset.toFloat())
        overlayPositionAnimator?.cancel()
        overlayPositionAnimator = getPositionAnimator(APPEAR_ANIMATION_DURATION, start, end).also {
            it.addListener(onEnd = {
                if (notificationOverlay.parent != null) {
                    handler.postDelayed({
                        popNotification()
                    }, DISPLAY_NOTIFICATION_DURATION)
                }
            })
            it.start()
        }
        startAlphaAnimation(APPEAR_ANIMATION_DURATION, 0f, 1f)
    }

    private fun popNotification() {
        if (notificationOverlay.parent == null) {
            notificationStack.clear()
            return
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            if (notificationStack.isEmpty()) {
                removeViewSafely()
            } else {
                notificationOverlay.alpha = 0f
                notificationOverlay.text = notificationStack.pop()
                pushNotification()
            }
            return
        }
        val start = getOffsetForPosition().toFloat()
        val slideDelta = (start * SLIDE_ANIMATION_DISTANCE_FACTOR).coerceAtMost(24.dp.toFloat())
        val end = start + slideDelta
        overlayPositionAnimator?.cancel()
        overlayPositionAnimator =
            getPositionAnimator(DISAPPEAR_ANIMATION_DURATION, start, end).also {
                it.addListener(onEnd = {
                    if (notificationOverlay.parent == null) {
                        notificationStack.clear()
                        return@addListener
                    }
                    if (notificationStack.isEmpty()) {
                        removeViewSafely()
                    } else {
                        notificationOverlay.alpha = 0f
                        notificationOverlay.text = notificationStack.pop()
                        pushNotification()
                    }
                })
                it.start()
            }
        startAlphaAnimation(DISAPPEAR_ANIMATION_DURATION, 1f, 0f)
    }

    private fun getPositionAnimator(duration: Long, vararg values: Float): ValueAnimator {
        val lpCopy = LayoutParams().also { it.copyFrom(layoutParams) }
        return ValueAnimator.ofFloat(*values).apply {
            this.duration = duration
            addUpdateListener {
                lpCopy.y = (it.animatedValue as Float).toInt()
                updateViewLayoutSafely(lpCopy)
            }
        }
    }

    private fun startAlphaAnimation(duration: Long, vararg values: Float) {
        overlayAlphaAnimator?.cancel()
        overlayAlphaAnimator = ValueAnimator.ofFloat(*values).apply {
            this.duration = duration
            addUpdateListener {
                notificationOverlay.alpha = it.animatedValue as Float
            }
        }.also { it.start() }
    }

    private fun updateViewLayoutSafely(layoutParams: LayoutParams) {
        if (notificationOverlay.parent != null) {
            runCatching {
                windowManager.updateViewLayout(notificationOverlay, layoutParams)
            }.onFailure { e ->
                Log.w(TAG, "Failed to update danmaku overlay layout", e)
            }
        }
    }

    private fun removeViewSafely() {
        if (notificationOverlay.parent != null) {
            runCatching {
                windowManager.removeViewImmediate(notificationOverlay)
            }.onFailure { e ->
                Log.w(TAG, "Failed to remove danmaku overlay", e)
            }
        }
    }

    companion object {
        private const val TAG = "DanmakuService"

        private const val SLIDE_ANIMATION_DISTANCE_FACTOR = 0.5f

        private const val APPEAR_ANIMATION_DURATION = 500L
        private const val DISPLAY_NOTIFICATION_DURATION = 2000L
        private const val DISAPPEAR_ANIMATION_DURATION = 300L

        private const val NOTIFICATION_SIZE_LANDSCAPE_SP = 14f
        private const val NOTIFICATION_SIZE_PORTRAIT_SP = 15f

        private const val NOTIFICATION_MAX_WIDTH = 75
        private const val MAX_QUEUED_NOTIFICATIONS = 20
    }
}
