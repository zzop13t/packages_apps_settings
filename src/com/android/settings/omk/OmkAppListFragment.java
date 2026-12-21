/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.settings.omk;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreference;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

import org.json.JSONArray;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Per-app OMK routing list ("scoop" in injector.toml).
 *
 * Each switch toggles a package in the scoop array and pushes the whole array
 * to omk-ctl, which calls inject --webui-set-scoop. injector.toml is watched
 * by the injector so new requests pick the change up without a restart.
 */
public class OmkAppListFragment extends SettingsPreferenceFragment {
    private static final String TAG = "OmkAppListFragment";

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMain = new Handler(Looper.getMainLooper());
    private final Set<String> mScoop = new LinkedHashSet<>();

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SETTINGS_SYSTEM_CATEGORY;
    }

    @Override
    public void onCreate(Bundle icicle) {
        super.onCreate(icicle);
        addPreferencesFromResource(R.xml.omk_app_list);
        load();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.omk_apps_title);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
    }

    private void load() {
        final Context context = requireContext();
        mExecutor.execute(() -> {
            try {
                OmkCtlClient.Response r = OmkCtlClient.call("get_scoop", null);
                if (r.ok) {
                    JSONArray arr = new JSONArray(r.payload);
                    synchronized (mScoop) {
                        mScoop.clear();
                        for (int i = 0; i < arr.length(); i++) {
                            mScoop.add(arr.optString(i));
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "get_scoop failed", e);
            }

            final PackageManager pm = context.getPackageManager();
            final List<AppEntry> entries = new ArrayList<>();
            try {
                List<ApplicationInfo> apps = pm.getInstalledApplications(
                        PackageManager.ApplicationInfoFlags.of(0));
                for (ApplicationInfo ai : apps) {
                    if (ai.packageName == null) {
                        continue;
                    }
                    CharSequence label = ai.loadLabel(pm);
                    entries.add(new AppEntry(ai.packageName,
                            label != null ? label.toString() : ai.packageName));
                }
            } catch (Exception e) {
                Log.e(TAG, "getInstalledApplications failed", e);
            }
            entries.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            mMain.post(() -> {
                if (isAdded()) {
                    populate(entries);
                }
            });
        });
    }

    private void populate(List<AppEntry> entries) {
        PreferenceScreen screen = getPreferenceScreen();
        if (screen == null) {
            return;
        }
        screen.removeAll();
        if (entries.isEmpty()) {
            return;
        }
        for (AppEntry entry : entries) {
            final SwitchPreference pref = new SwitchPreference(requireContext());
            pref.setTitle(entry.label);
            pref.setSummary(entry.packageName);
            pref.setKey("omk_app_" + entry.packageName);
            synchronized (mScoop) {
                pref.setChecked(mScoop.contains(entry.packageName));
            }
            pref.setOnPreferenceChangeListener((p, newValue) -> {
                final boolean checked = (Boolean) newValue;
                final List<String> snapshot;
                synchronized (mScoop) {
                    if (checked) {
                        mScoop.add(entry.packageName);
                    } else {
                        mScoop.remove(entry.packageName);
                    }
                    snapshot = new ArrayList<>(mScoop);
                }
                saveScoop(snapshot);
                return true;
            });
            screen.addPreference(pref);
        }
    }

    private void saveScoop(List<String> snapshot) {
        if (mExecutor.isShutdown()) {
            return;
        }
        mExecutor.execute(() -> {
            try {
                JSONArray arr = new JSONArray();
                for (String value : snapshot) {
                    arr.put(value);
                }
                String b64 = Base64.encodeToString(
                        arr.toString().getBytes(StandardCharsets.UTF_8),
                        Base64.NO_WRAP);
                OmkCtlClient.Response r = OmkCtlClient.call("set_scoop", b64);
                if (!r.ok) {
                    Log.e(TAG, "set_scoop failed: " + r.payload);
                }
            } catch (Exception e) {
                Log.e(TAG, "set_scoop failed", e);
            }
        });
    }

    private static final class AppEntry {
        final String packageName;
        final String label;

        AppEntry(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }
}
