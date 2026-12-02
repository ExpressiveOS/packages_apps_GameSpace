/*
 * Copyright (C) 2021 Chaldeaprjkt
 * Copyright (C) 2026 crDroid Android Project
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
package io.chaldeaprjkt.gamespace.preferences

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.UserHandle
import android.provider.Settings
import android.util.AttributeSet
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.result.ActivityResult
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import io.chaldeaprjkt.gamespace.R
import io.chaldeaprjkt.gamespace.data.GameConfig
import io.chaldeaprjkt.gamespace.data.UserGame
import io.chaldeaprjkt.gamespace.settings.PerAppSettingsActivity
import io.chaldeaprjkt.gamespace.utils.GameModeUtils.Companion.describeGameMode
import io.chaldeaprjkt.gamespace.utils.di.ServiceViewEntryPoint
import io.chaldeaprjkt.gamespace.utils.entryPointOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppListPreferences @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    PreferenceCategory(context, attrs), Preference.OnPreferenceClickListener {

    private val apps = mutableListOf<UserGame>()
    private var scope: CoroutineScope? = null
    private var loadJob: Job? = null
    private var loadGeneration = 0L

    private val systemSettings by lazy {
        context.entryPointOf<ServiceViewEntryPoint>().systemSettings()
    }

    private val gameModeUtils by lazy {
        context.entryPointOf<ServiceViewEntryPoint>().gameModeUtils()
    }

    private lateinit var registeredAppClickAction: (String) -> Unit
    private var addGameClickListener: Preference.OnPreferenceClickListener? = null

    init {
        isOrderingAsAdded = false
    }

    private data class ResolvedGame(
        val game: UserGame,
        val label: CharSequence,
        val icon: Drawable?,
        val canLaunch: Boolean,
    )

    private val makeAddPref by lazy {
        Preference(context).apply {
            title = context.getString(R.string.add_game)
            key = KEY_ADD_GAME
            setIcon(R.drawable.ic_add)
            isPersistent = false
            onPreferenceClickListener = addGameClickListener ?: this@AppListPreferences
        }
    }

    private val autoDetectPref by lazy {
        SwitchPreferenceCompat(context).apply {
            key = KEY_AUTO_GAME_DETECT
            title = context.getString(R.string.auto_game_detect_title)
            summary = context.getString(R.string.auto_game_detect_summary)
            setDefaultValue(true)
            setOnPreferenceChangeListener { _, newValue ->
                systemSettings.autoGameDetect = newValue as Boolean
                true
            }
        }
    }

    private fun ensureScope(): CoroutineScope {
        val current = scope
        if (current != null) return current
        return CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
    }

    private fun getAppInfo(packageName: String): ApplicationInfo? = try {
        val flags = PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong())
        context.packageManager.getApplicationInfo(packageName, flags)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun isGameCategory(packageName: String): Boolean =
        getAppInfo(packageName)?.category == ApplicationInfo.CATEGORY_GAME

    private fun readDeniedList(): MutableSet<String> {
        val raw = Settings.System.getStringForUser(
            context.contentResolver, KEY_DENIED_LIST,
            UserHandle.USER_CURRENT
        ) ?: return mutableSetOf()
        return raw.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
    }

    private fun writeDeniedList(set: Set<String>) {
        Settings.System.putStringForUser(
            context.contentResolver,
            KEY_DENIED_LIST,
            set.joinToString(";"),
            UserHandle.USER_CURRENT
        )
    }

    private fun launchGame(packageName: String) {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to launch game: $packageName", e)
        }
    }

    private fun buildGamePref(resolved: ResolvedGame): Preference {
        val game = resolved.game
        return object : Preference(context) {
            override fun onBindViewHolder(holder: PreferenceViewHolder) {
                super.onBindViewHolder(holder)

                holder.findViewById(R.id.launch_icon)?.let { play ->
                    play.visibility = if (resolved.canLaunch) View.VISIBLE else View.GONE
                    play.setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                        launchGame(game.packageName)
                    }
                }

                holder.findViewById(R.id.settings_icon)?.setOnClickListener { v ->
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (::registeredAppClickAction.isInitialized) {
                        registeredAppClickAction(game.packageName)
                    }
                }
            }
        }.apply {
            key = game.packageName
            title = resolved.label
            summary = context.describeGameMode(game.mode)
            icon = resolved.icon
            layoutResource = R.layout.library_item
            isPersistent = false
            setOnPreferenceClickListener {
                if (::registeredAppClickAction.isInitialized) {
                    registeredAppClickAction(game.packageName)
                    true
                } else {
                    false
                }
            }
        }
    }

    fun updateAppList() {
        apps.clear()
        systemSettings.userGames?.let { apps.addAll(it) }
        val snapshot = apps.toList()

        // Preserve any external click listener wired onto add_game before re-adding.
        findPreference<Preference>(KEY_ADD_GAME)?.onPreferenceClickListener?.let {
            if (it !== this) addGameClickListener = it
        }
        makeAddPref.onPreferenceClickListener = addGameClickListener ?: this

        if (findPreference<Preference>(KEY_AUTO_GAME_DETECT) == null) {
            addPreference(autoDetectPref)
        }
        if (findPreference<Preference>(KEY_ADD_GAME) == null) {
            addPreference(makeAddPref)
        }

        val generation = ++loadGeneration
        loadJob?.cancel()
        loadJob = ensureScope().launch {
            val pm = context.packageManager
            val resolvedGames = withContext(Dispatchers.IO) {
                snapshot.mapNotNull { game ->
                    val info = getAppInfo(game.packageName) ?: return@mapNotNull null
                    ResolvedGame(
                        game = game,
                        label = info.loadLabel(pm),
                        icon = info.loadIcon(pm),
                        canLaunch = pm.getLaunchIntentForPackage(game.packageName) != null,
                    )
                }.sortedBy { it.label.toString().lowercase() }
            }
            if (generation != loadGeneration) return@launch

            removeAll()
            addPreference(autoDetectPref)
            addPreference(makeAddPref)
            resolvedGames.forEach { addPreference(buildGamePref(it)) }
        }
    }

    private fun registerApp(packageName: String) {
        val denied = readDeniedList()
        if (denied.remove(packageName)) writeDeniedList(denied)

        if (apps.none { it.packageName == packageName }) {
            apps.add(UserGame(packageName))
        }
        systemSettings.userGames = apps
        gameModeUtils.setIntervention(packageName, GameConfig.ModeBuilder.build())
        updateAppList()
    }

    private fun unregisterApp(packageName: String) {
        if (isGameCategory(packageName)) {
            val denied = readDeniedList()
            if (denied.add(packageName)) writeDeniedList(denied)
        }

        apps.removeIf { it.packageName == packageName }
        systemSettings.userGames = apps
        gameModeUtils.setIntervention(packageName, null)
        updateAppList()
    }

    override fun onAttached() {
        super.onAttached()
        updateAppList()
    }

    override fun onDetached() {
        loadJob?.cancel()
        loadJob = null
        scope?.cancel()
        scope = null
        super.onDetached()
    }

    override fun onPreferenceClick(preference: Preference): Boolean {
        return true
    }

    fun onRegisteredAppClick(action: (String) -> Unit) {
        registeredAppClickAction = action
    }

    fun usePerAppResult(result: ActivityResult?) {
        result?.takeIf { it.resultCode == Activity.RESULT_OK }
            ?.data?.getStringExtra(PerAppSettingsActivity.PREF_UNREGISTER)
            ?.let { unregisterApp(it) }
    }

    fun useSelectorResult(result: ActivityResult?) {
        result?.takeIf { it.resultCode == Activity.RESULT_OK }
            ?.data?.getStringExtra(EXTRA_APP)
            ?.let { registerApp(it) }
    }

    companion object {
        private const val TAG = "AppListPreferences"
        const val KEY_ADD_GAME = "add_game"
        const val EXTRA_APP = "selected_app"
        const val KEY_DENIED_LIST = "gamespace_denied_list"
        const val KEY_AUTO_GAME_DETECT = "gamespace_auto_game_detect"
    }
}
