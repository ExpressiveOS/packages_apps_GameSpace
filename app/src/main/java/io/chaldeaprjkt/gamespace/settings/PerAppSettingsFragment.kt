/*
 * Copyright (C) 2026 crDroid Android Project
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
package io.chaldeaprjkt.gamespace.settings

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView

import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import androidx.fragment.app.activityViewModels
import androidx.preference.ListPreference
import androidx.preference.Preference

import com.android.settingslib.widget.LayoutPreference
import com.android.settingslib.widget.SettingsBasePreferenceFragment

import dagger.hilt.android.AndroidEntryPoint

import io.chaldeaprjkt.gamespace.R
import io.chaldeaprjkt.gamespace.ui.viewmodel.PerAppSettingsViewModel

@AndroidEntryPoint(SettingsBasePreferenceFragment::class)
class PerAppSettingsFragment : Hilt_PerAppSettingsFragment(),
    Preference.OnPreferenceChangeListener {

    private val viewModel: PerAppSettingsViewModel by activityViewModels()

    private val idleHideScrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
            when (newState) {
                RecyclerView.SCROLL_STATE_DRAGGING -> recyclerView.isVerticalScrollBarEnabled = true
                RecyclerView.SCROLL_STATE_IDLE -> recyclerView.isVerticalScrollBarEnabled = false
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activity?.title = context?.getString(R.string.per_app_title)
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.per_app_preferences, rootKey)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        listView?.apply {
            isVerticalScrollBarEnabled = false
            addOnScrollListener(idleHideScrollListener)
        }

        // Header (game icon + label)
        findPreference<LayoutPreference>(PREF_HEADERS)?.apply {
            isSelectable = false
            findViewById<ImageView>(android.R.id.icon)
                ?.setImageDrawable(viewModel.gameIcon)
            findViewById<TextView>(android.R.id.title)
                ?.text = viewModel.gameLabel
        }

        // Game mode picker — entries supplied dynamically by the ViewModel
        findPreference<ListPreference>(PREF_PREFERRED_MODE)?.apply {
            val opts = viewModel.gameModeOptions
            entries = opts.map { it.second }.toTypedArray()
            entryValues = opts.map { it.first.toString() }.toTypedArray()
            value = viewModel.preferredMode.toString()
            onPreferenceChangeListener = this@PerAppSettingsFragment
        }

        findPreference<ListPreference>(PREF_ANGLE_DRIVER)?.apply {
            if (!viewModel.angleFeatureAvailable) {
                isVisible = false
                return@apply
            }
            val opts = viewModel.angleDriverOptions
            entries = opts.map { it.second }.toTypedArray()
            entryValues = opts.map { it.first }.toTypedArray()
            value = viewModel.angleDriverChoice
            onPreferenceChangeListener = this@PerAppSettingsFragment
        }

        findPreference<Preference>(PREF_UNREGISTER)?.apply {
            title = context.getString(R.string.per_app_unregister_title)
            summary = context.getString(R.string.per_app_unregister, viewModel.gameLabel)
            setOnPreferenceClickListener {
                val ctx = context ?: return@setOnPreferenceClickListener true
                MaterialAlertDialogBuilder(ctx)
                    .setTitle(R.string.per_app_unregister_title)
                    .setMessage(ctx.getString(R.string.per_app_unregister_confirm, viewModel.gameLabel))
                    .setPositiveButton(R.string.per_app_unregister_action) { _, _ ->
                        viewModel.unregisterGame()
                        activity?.setResult(
                            Activity.RESULT_OK,
                            Intent().apply {
                                putExtra(PREF_UNREGISTER, viewModel.packageName)
                            }
                        )
                        activity?.finish()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
                true
            }
        }
    }

    override fun onDestroyView() {
        listView?.removeOnScrollListener(idleHideScrollListener)
        super.onDestroyView()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        return when (preference.key) {
            PREF_PREFERRED_MODE -> {
                val newMode = (newValue as String).toIntOrNull() ?: 1
                viewModel.updatePreferredMode(newMode)
                true
            }
            PREF_ANGLE_DRIVER -> {
                viewModel.updateAngleDriverChoice(newValue as String)
                true
            }
            else -> false
        }
    }

    companion object {
        const val PREF_HEADERS = "headers"
        const val PREF_PREFERRED_MODE = "per_app_preferred_mode"
        const val PREF_ANGLE_DRIVER = "per_app_angle_driver"
        const val PREF_UNREGISTER = "per_app_unregister"
    }
}
