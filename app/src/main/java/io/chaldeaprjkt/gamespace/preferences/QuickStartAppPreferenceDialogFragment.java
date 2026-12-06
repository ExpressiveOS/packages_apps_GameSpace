/*
 * Copyright (C) 2023-2024 the risingOS Android Project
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
package io.chaldeaprjkt.gamespace.preferences;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import android.app.Dialog;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceDialogFragmentCompat;

import java.util.HashSet;
import java.util.Set;

import io.chaldeaprjkt.gamespace.R;

public class QuickStartAppPreferenceDialogFragment extends PreferenceDialogFragmentCompat {

    public interface QuickStartAppListener {
        String getSavedQuickStartApps();
        void saveQuickStartApps(String apps);
    }

    private final Set<String> selectedPackages = new HashSet<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private QuickStartAppListener listener;
    private boolean waitingForLoad = false;
    private Runnable onAppsLoadedListener;

    public void setListener(QuickStartAppListener listener) {
        this.listener = listener;
    }

    public static QuickStartAppPreferenceDialogFragment newInstance(String key) {
        final QuickStartAppPreferenceDialogFragment fragment = new QuickStartAppPreferenceDialogFragment();
        final Bundle b = new Bundle(1);
        b.putString(ARG_KEY, key);
        fragment.setArguments(b);
        return fragment;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (listener == null && getTargetFragment() instanceof QuickStartAppListener) {
            listener = (QuickStartAppListener) getTargetFragment();
        }
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        final MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(requireContext());
        onPrepareDialogBuilder(builder);
        return builder.create();
    }

    @Override
    protected void onPrepareDialogBuilder(@NonNull AlertDialog.Builder builder) {
        final QuickStartAppPreference preference = (QuickStartAppPreference) getPreference();
        final Context context = getContext();
        if (preference == null || context == null || listener == null) {
            return;
        }

        selectedPackages.clear();
        final String savedApps = listener.getSavedQuickStartApps();
        if (savedApps != null && !savedApps.isEmpty()) {
            for (String app : savedApps.split(",")) {
                if (!app.isEmpty()) {
                    selectedPackages.add(app);
                }
            }
        }

        final String[] appNames = preference.getAppNames();
        final String[] appPackageNames = preference.getAppPackageNames();

        builder.setTitle(R.string.quick_start_apps_title)
                .setNegativeButton(android.R.string.cancel, null);

        if (!preference.isAppsLoaded() && appNames.length == 0) {
            waitingForLoad = true;
            builder.setMessage(R.string.quick_start_apps_loading);
            return;
        }
        waitingForLoad = false;

        final boolean[] checkedItems = new boolean[appNames.length];
        for (int i = 0; i < appPackageNames.length; i++) {
            checkedItems[i] = selectedPackages.contains(appPackageNames[i]);
        }

        builder.setMultiChoiceItems(appNames, checkedItems, (dialog, which, isChecked) -> {
                    final String selectedApp = appPackageNames[which];
                    if (isChecked) {
                        selectedPackages.add(selectedApp);
                    } else {
                        selectedPackages.remove(selectedApp);
                    }
                })
                .setPositiveButton(android.R.string.ok, (dialog, which) -> saveSelectedApps());
    }

    @Override
    public void onStart() {
        super.onStart();
        if (waitingForLoad) {
            final QuickStartAppPreference preference = (QuickStartAppPreference) getPreference();
            if (preference != null) {
                unregisterLoadListener();
                onAppsLoadedListener = () -> mainHandler.post(this::refreshDialogAfterLoad);
                preference.addOnLoadedListener(onAppsLoadedListener);
            }
        }
    }

    @Override
    public void onStop() {
        unregisterLoadListener();
        mainHandler.removeCallbacksAndMessages(null);
        super.onStop();
    }

    @Override
    public void onDialogClosed(boolean positiveResult) {
        unregisterLoadListener();
        mainHandler.removeCallbacksAndMessages(null);
    }

    private void unregisterLoadListener() {
        if (onAppsLoadedListener != null) {
            final QuickStartAppPreference preference = (QuickStartAppPreference) getPreference();
            if (preference != null) {
                preference.removeOnLoadedListener(onAppsLoadedListener);
            }
            onAppsLoadedListener = null;
        }
    }

    @SuppressWarnings("deprecation")
    private void refreshDialogAfterLoad() {
        unregisterLoadListener();
        if (!waitingForLoad || !isAdded() || isStateSaved()) {
            return;
        }
        waitingForLoad = false;
        final Bundle args = getArguments();
        final String key = args != null ? args.getString(ARG_KEY) : null;
        if (key == null) {
            return;
        }
        final FragmentManager fm = getParentFragmentManager();
        if (fm.isDestroyed() || fm.isStateSaved()) {
            return;
        }
        final String tag = getTag() != null ? getTag() : "QuickStartAppPreferenceDialogFragment";
        @SuppressWarnings("deprecation")
        final Fragment target = getTargetFragment();
        @SuppressWarnings("deprecation")
        final int targetRequestCode = getTargetRequestCode();
        final QuickStartAppListener savedListener = listener;

        dismissAllowingStateLoss();

        final QuickStartAppPreferenceDialogFragment replacement = newInstance(key);
        replacement.setListener(savedListener);
        if (target != null) {
            @SuppressWarnings("deprecation")
            final Fragment targetRef = target;
            replacement.setTargetFragment(targetRef, targetRequestCode);
        }
        replacement.show(fm, tag);
    }

    private void saveSelectedApps() {
        final String[] selectedArray = selectedPackages.toArray(new String[0]);
        final StringBuilder sb = new StringBuilder();
        for (int i = 0; i < selectedArray.length; i++) {
            sb.append(selectedArray[i]);
            if (i < selectedArray.length - 1) {
                sb.append(",");
            }
        }
        final String result = sb.toString();
        listener.saveQuickStartApps(result);
        final QuickStartAppPreference preference = (QuickStartAppPreference) getPreference();
        if (preference != null) {
            preference.saveValue(result);
        }
    }
}
