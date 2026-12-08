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

package com.android.settings.adblock;

import android.app.AdBlockManager;
import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;

import com.android.settings.R;
import com.android.settings.dashboard.DashboardFragment;
import com.android.settingslib.core.AbstractPreferenceController;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;

/**
 * Rule source management: a real page, not a dialog.
 *
 * <p>Add a source by typing an HTTPS URL; the service downloads it, detects
 * whether it is AdGuard or hosts syntax, and the entry appears in the list.
 * Each entry can be enabled, trusted for address mapping, refreshed or deleted.
 */
public class AdBlockSourcesFragment extends DashboardFragment {
    private static final String TAG = "AdBlockSources";

    private static final String KEY_ADD = "adblock_add_source";
    private static final String KEY_LIST = "adblock_sources_list_category";
    private static final String KEY_KIND = "kind";
    private static final String KEY_ID = "id";
    private static final String KEY_LABEL = "label";
    private static final String KEY_KIND_HOSTS = "hosts";

    private AdBlockManager mManager;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        super.onCreatePreferences(savedInstanceState, rootKey);
        final Context context = getContext();
        if (context != null) {
            mManager = context.getSystemService(AdBlockManager.class);
        }
        final Preference add = findPreference(KEY_ADD);
        if (add != null) {
            add.setOnPreferenceClickListener(preference -> {
                showAddDialog();
                return true;
            });
        }
        rebuildList();
    }

    @Override
    public void onResume() {
        super.onResume();
        rebuildList();
    }

    /** Rebuilds the dynamic list from the service state. */
    private void rebuildList() {
        if (mManager == null) {
            return;
        }
        final PreferenceCategory category = findPreference(KEY_LIST);
        if (category == null) {
            return;
        }
        category.removeAll();

        final JSONArray sources = parseSources();
        if (sources.length() == 0) {
            final Preference empty = new Preference(requireContext());
            empty.setTitle(R.string.adblock_sources_none);
            empty.setSelectable(false);
            category.addPreference(empty);
            return;
        }

        for (int i = 0; i < sources.length(); ++i) {
            final JSONObject source = sources.optJSONObject(i);
            if (source == null) {
                continue;
            }
            final Preference preference = new Preference(requireContext());
            preference.setTitle(source.optString(KEY_LABEL, source.optString(KEY_ID)));
            preference.setSummary(describe(source));
            preference.setKey("adblock_source_" + source.optString(KEY_ID));
            preference.setOnPreferenceClickListener(item -> {
                showDetailDialog(source);
                return true;
            });
            category.addPreference(preference);
        }
    }

    private String describe(JSONObject source) {
        final StringBuilder summary = new StringBuilder();
        summary.append(KEY_KIND_HOSTS.equals(source.optString(KEY_KIND))
                ? getString(R.string.adblock_source_kind_hosts)
                : getString(R.string.adblock_source_kind_adguard));
        summary.append(" - ").append(source.optInt("ruleCount")).append(" rules");

        final long updated = source.optLong("lastUpdateMs");
        if (updated > 0) {
            summary.append(" - ")
                    .append(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(new Date(updated)));
        }
        if (!source.optBoolean("enabled", true)) {
            summary.append(" - ").append(getString(R.string.adblock_source_disabled));
        }
        final String error = source.optString("lastError");
        if (!error.isEmpty()) {
            summary.append(" - ").append(error);
        }
        return summary.toString();
    }

    private void showDetailDialog(JSONObject source) {
        final String id = source.optString(KEY_ID);
        final String[] items = {
                getString(R.string.adblock_source_enabled),
                getString(R.string.adblock_source_redirect),
        };
        final boolean[] checked = {
                source.optBoolean("enabled", true),
                source.optBoolean("allowRedirect", false),
        };

        new AlertDialog.Builder(requireContext())
                .setTitle(source.optString(KEY_LABEL, id))
                .setMultiChoiceItems(items, checked, (dialog, which, isChecked) -> {
                    if (which == 0) {
                        mManager.setSourceEnabled(id, isChecked);
                    } else {
                        mManager.setSourceRedirect(id, isChecked);
                    }
                })
                .setPositiveButton(R.string.adblock_source_update, (dialog, which) -> {
                    if (mManager.updateSources()) {
                        toast(R.string.adblock_sources_started);
                    }
                    rebuildList();
                })
                .setNeutralButton(R.string.adblock_source_delete, (dialog, which) -> {
                    if (mManager.removeSource(id)) {
                        toast(R.string.adblock_source_deleted);
                    }
                    rebuildList();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAddDialog() {
        final EditText input = new EditText(requireContext());
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(R.string.adblock_sources_add_hint);

        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.adblock_sources_add)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final String url = input.getText().toString().trim();
                    if (!url.startsWith("https://") || !mManager.addSource(url, false)) {
                        toast(R.string.adblock_sources_invalid);
                        return;
                    }
                    toast(R.string.adblock_sources_added);
                    rebuildList();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private JSONArray parseSources() {
        try {
            return new JSONArray(mManager.getSources());
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void toast(int messageRes) {
        Toast.makeText(requireContext(), messageRes, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected int getPreferenceScreenResId() {
        return R.xml.adblock_sources;
    }

    @Override
    protected String getLogTag() {
        return TAG;
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SETTINGS_NETWORK_CATEGORY;
    }

    @Override
    protected List<AbstractPreferenceController> createPreferenceControllers(Context context) {
        return Collections.emptyList();
    }
}
