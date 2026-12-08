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

import android.app.Activity;
import android.app.AdBlockManager;
import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;

import androidx.preference.Preference;
import androidx.preference.SwitchPreferenceCompat;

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
 * Native settings page for hosts / AdGuard ad blocking.
 *
 * <p>The page only talks to {@link AdBlockManager}; rule parsing, packet
 * matching and chain management all live in the system service and the native
 * daemon. Everything here is a plain Preference, so the page inherits the
 * Material styling, search and multi-pane behaviour of Settings.
 */
public class AdBlockSettingsFragment extends DashboardFragment {
    private static final String TAG = "AdBlockSettings";

    private static final String KEY_ENABLED = "adblock_enabled";
    private static final String KEY_STATUS = "adblock_status";
    private static final String KEY_SOURCES = "adblock_sources";
    private static final String KEY_RECENT = "adblock_recent";
    private static final String KEY_DNS_LOG = "adblock_dns_log";
    private static final String KEY_USER_HOSTS = "adblock_user_hosts";
    private static final String KEY_TEST = "adblock_test";
    private static final String KEY_QUIC = "adblock_quic";

    private AdBlockManager mManager;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        super.onCreatePreferences(savedInstanceState, rootKey);
        final Context context = getContext();
        if (context != null) {
            mManager = context.getSystemService(AdBlockManager.class);
        }
        if (mManager == null) {
            // The service is missing on builds without the daemon; leave the
            // page readable instead of crashing.
            return;
        }

        final SwitchPreferenceCompat enabled = findPreference(KEY_ENABLED);
        if (enabled != null) {
            enabled.setChecked(mManager.isEnabled());
            enabled.setOnPreferenceChangeListener((preference, value) -> {
                final boolean requested = (Boolean) value;
                final boolean applied = mManager.setEnabled(requested);
                preference.setEnabled(true);
                if (!applied) {
                    showMessage(R.string.adblock_error_title, R.string.adblock_error_enabling);
                    refresh(enabled);
                    return false;
                }
                refresh(enabled);
                return true;
            });
        }

        final SwitchPreferenceCompat quic = findPreference(KEY_QUIC);
        if (quic != null) {
            quic.setChecked(mManager.isQuicFallbackEnabled());
            quic.setOnPreferenceChangeListener((preference, value) -> {
                mManager.setQuicFallback((Boolean) value);
                refresh(enabled);
                return true;
            });
        }

        final Preference status = findPreference(KEY_STATUS);
        if (status != null) {
            status.setSelectable(false);
        }

        final Preference sources = findPreference(KEY_SOURCES);
        if (sources != null) {
            // The entry starts AdBlockSourcesFragment through android:fragment.
            sources.setSummary(describeSources());
        }

        final Preference recent = findPreference(KEY_RECENT);
        if (recent != null) {
            recent.setOnPreferenceClickListener(preference -> {
                showRecentDialog();
                return true;
            });
        }

        final Preference dnsLog = findPreference(KEY_DNS_LOG);
        if (dnsLog != null) {
            dnsLog.setOnPreferenceClickListener(preference -> {
                showDnsLogDialog();
                return true;
            });
        }

        final Preference userHosts = findPreference(KEY_USER_HOSTS);
        if (userHosts != null) {
            userHosts.setOnPreferenceClickListener(preference -> {
                showUserHostsDialog();
                return true;
            });
        }

        final Preference test = findPreference(KEY_TEST);
        if (test != null) {
            test.setOnPreferenceClickListener(preference -> {
                showTestDialog();
                return true;
            });
        }

        refresh(enabled);
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh(findPreference(KEY_ENABLED));
    }

    private void refresh(SwitchPreferenceCompat enabledPreference) {
        if (mManager == null) {
            return;
        }
        if (enabledPreference != null) {
            enabledPreference.setChecked(mManager.isEnabled());
        }
        final Preference status = findPreference(KEY_STATUS);
        if (status != null) {
            status.setSummary(buildStatusSummary());
        }
        final Preference sources = findPreference(KEY_SOURCES);
        if (sources != null) {
            sources.setSummary(describeSources());
        }
    }

    /** Live counters, so the page visibly changes while filtering happens. */
    private String buildStatusSummary() {
        if (mManager == null) {
            return getString(R.string.adblock_unavailable);
        }
        final JSONObject root = parse(mManager.getStatus());
        if (root == null) {
            return getString(R.string.adblock_status_no_daemon);
        }
        if (!root.optBoolean("enabled")) {
            return getString(R.string.adblock_status_stopped);
        }
        final JSONObject daemon = root.optJSONObject("daemon");
        if (daemon == null) {
            return getString(R.string.adblock_status_no_daemon);
        }
        final JSONObject counters = daemon.optJSONObject("counters");
        final JSONObject rules = daemon.optJSONObject("rules");
        long blocked = 0;
        long ruleCount = 0;
        if (counters != null) {
            blocked = counters.optLong("dns_blocked") + counters.optLong("dns_rewritten")
                    + counters.optLong("tcp_blocked");
        }
        if (rules != null) {
            ruleCount = rules.optLong("hosts_mappings") + rules.optLong("adguard_block");
        }
        final String headline = getString(R.string.adblock_status_running, blocked, ruleCount);
        if (counters == null) {
            return headline;
        }
        final String detail = getString(R.string.adblock_status_counters,
                counters.optLong("dns_total"), counters.optLong("dns_blocked"),
                counters.optLong("dns_rewritten"), counters.optLong("tcp_blocked"));
        final String dnsDetail = getString(R.string.adblock_status_dns_detail,
                counters.optLong("dns_unmatched"), counters.optLong("dns_parse_failed"));
        return headline + "\n" + detail + "\n" + dnsDetail;
    }

    /** Every DNS name the daemon saw, including the ones that did not match. */
    private void showDnsLogDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final JSONObject root = parse(mManager != null ? mManager.getStatus() : null);
        final JSONObject daemon = root != null ? root.optJSONObject("daemon") : null;
        final JSONArray entries = daemon != null ? daemon.optJSONArray("recent_dns") : null;
        if (entries == null || entries.length() == 0) {
            showMessage(R.string.adblock_dnslog_title, R.string.adblock_dnslog_empty);
            return;
        }
        final String[] items = new String[entries.length()];
        for (int i = 0; i < entries.length(); ++i) {
            final JSONObject entry = entries.optJSONObject(i);
            final String result = entry != null ? entry.optString("result") : "";
            final int resultRes;
            if ("block".equals(result)) {
                resultRes = R.string.adblock_dns_result_block;
            } else if ("rewrite".equals(result)) {
                resultRes = R.string.adblock_dns_result_rewrite;
            } else if ("allow".equals(result)) {
                resultRes = R.string.adblock_dns_result_allow;
            } else {
                resultRes = R.string.adblock_dns_result_pass;
            }
            final String time = DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(new Date(entry != null ? entry.optLong("time") : 0));
            items[i] = getString(R.string.adblock_dnslog_entry,
                    entry != null ? entry.optString("domain") : "?", getString(resultRes), time);
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_dnslog_title)
                .setItems(items, null)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void showRecentDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final JSONObject root = parse(mManager != null ? mManager.getStatus() : null);
        final JSONObject daemon = root != null ? root.optJSONObject("daemon") : null;
        final JSONArray recent = daemon != null ? daemon.optJSONArray("recent") : null;
        if (recent == null || recent.length() == 0) {
            showMessage(R.string.adblock_recent_title, R.string.adblock_recent_empty);
            return;
        }
        final String[] items = new String[recent.length()];
        for (int i = 0; i < recent.length(); ++i) {
            final JSONObject entry = recent.optJSONObject(i);
            final boolean blocked = entry != null && "blocked".equals(entry.optString("action"));
            final String action = getString(blocked
                    ? R.string.adblock_recent_blocked : R.string.adblock_recent_rewritten);
            final String time = DateFormat.getTimeInstance(DateFormat.SHORT)
                    .format(new Date(entry != null ? entry.optLong("time") : 0));
            items[i] = getString(R.string.adblock_recent_entry,
                    entry != null ? entry.optString("domain") : "?", action, time);
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_recent_title)
                .setItems(items, null)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private JSONObject parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            return new JSONObject(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** "2 sources, 154321 rules" plus the age of the newest update. */
    private String describeSources() {
        final JSONArray array = parseSources();
        if (array.length() == 0) {
            return getString(R.string.adblock_sources_none);
        }
        int rules = 0;
        long newest = 0;
        for (int i = 0; i < array.length(); ++i) {
            final JSONObject source = array.optJSONObject(i);
            if (source == null || !source.optBoolean("enabled", true)) {
                continue;
            }
            rules += source.optInt("ruleCount", 0);
            newest = Math.max(newest, source.optLong("lastUpdateMs", 0));
        }
        final String base = getString(R.string.adblock_sources_status, array.length(), rules);
        if (newest == 0) {
            return base + " - " + getString(R.string.adblock_sources_never);
        }
        final String when = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(newest));
        return base + " - " + when;
    }

    private JSONArray parseSources() {
        try {
            return new JSONArray(mManager.getSources());
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void showSourcesDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final JSONArray array = parseSources();
        if (array.length() == 0) {
            showMessage(R.string.adblock_sources_title, R.string.adblock_sources_none);
            return;
        }

        final String[] ids = new String[array.length()];
        final String[] labels = new String[array.length()];
        final boolean[] checked = new boolean[array.length()];
        for (int i = 0; i < array.length(); ++i) {
            final JSONObject source = array.optJSONObject(i);
            ids[i] = source != null ? source.optString("id") : "";
            final String label = source != null ? source.optString("label") : "";
            final int rules = source != null ? source.optInt("ruleCount", 0) : 0;
            final String error = source != null ? source.optString("lastError") : "";
            labels[i] = error.isEmpty() ? label + " - " + rules : label + " - " + error;
            checked[i] = source == null || source.optBoolean("enabled", true);
        }

        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_sources_title)
                .setMultiChoiceItems(labels, checked, (dialog, which, isChecked) -> {
                    mManager.setSourceEnabled(ids[which], isChecked);
                    refresh(findPreference(KEY_ENABLED));
                })
                .setPositiveButton(R.string.adblock_sources_update, (dialog, which) -> {
                    if (mManager.updateSources()) {
                        showMessage(R.string.adblock_sources_title,
                                R.string.adblock_sources_started);
                    }
                    refresh(findPreference(KEY_ENABLED));
                })
                .setNeutralButton(R.string.adblock_sources_add,
                        (dialog, which) -> showAddSourceDialog())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showAddSourceDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(R.string.adblock_sources_add_hint);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_sources_add)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final String url = input.getText().toString().trim();
                    if (!url.startsWith("https://") || !mManager.addSource(url, false)) {
                        showMessage(R.string.adblock_sources_title,
                                R.string.adblock_sources_invalid);
                        return;
                    }
                    showMessage(R.string.adblock_sources_title, R.string.adblock_sources_added);
                    refresh(findPreference(KEY_ENABLED));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showUserHostsDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(6);
        input.setMaxLines(12);
        input.setText(mManager.getUserHosts());
        input.setHint(R.string.adblock_user_hosts_hint);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_user_hosts_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final String hosts = input.getText().toString();
                    if (!mManager.writeUserHosts(hosts)) {
                        showMessage(R.string.adblock_error_title, R.string.adblock_error_rules);
                    }
                    refresh(findPreference(KEY_ENABLED));
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showTestDialog() {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final EditText input = new EditText(activity);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(R.string.adblock_test_hint);

        new AlertDialog.Builder(activity)
                .setTitle(R.string.adblock_test_title)
                .setView(input)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final String domain = input.getText().toString().trim();
                    if (domain.isEmpty()) {
                        return;
                    }
                    final String result = mManager.testDomain(domain);
                    showMessage(R.string.adblock_test_result_title, result);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showMessage(int titleRes, int messageRes) {
        showMessage(getString(titleRes), getString(messageRes));
    }

    private void showMessage(int titleRes, String message) {
        showMessage(getString(titleRes), message);
    }

    private void showMessage(String title, String message) {
        final Activity activity = getActivity();
        if (activity == null || activity.isFinishing()) {
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message != null ? message : getString(R.string.adblock_unavailable))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    @Override
    protected int getPreferenceScreenResId() {
        return R.xml.adblock_settings;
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
