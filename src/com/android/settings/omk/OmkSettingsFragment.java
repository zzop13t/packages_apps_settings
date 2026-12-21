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

import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.Base64;
import android.util.Log;
import android.widget.EditText;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.preference.Preference;
import androidx.preference.SwitchPreference;

import com.android.settings.R;
import com.android.settings.SettingsActivity;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.core.SubSettingLauncher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** CustomMyKeymint (OMK) settings: status, master switch, scoop, keybox, patch. */
public class OmkSettingsFragment extends SettingsPreferenceFragment {
    private static final String TAG = "OmkSettingsFragment";

    private static final String KEY_STATUS = "omk_status";
    private static final String KEY_ENABLED = "omk_enabled";
    private static final String KEY_APPS = "omk_apps";
    private static final String KEY_KEYBOX = "omk_keybox";
    private static final String KEY_PATCH = "omk_patch";

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMain = new Handler(Looper.getMainLooper());

    private Preference mStatus;
    private SwitchPreference mEnabled;
    private Preference mApps;
    private Preference mKeybox;
    private Preference mPatch;

    private final ActivityResultLauncher<String[]> mKeyboxPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(),
                    this::onKeyboxPicked);

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SETTINGS_SYSTEM_CATEGORY;
    }

    @Override
    public void onCreate(Bundle icicle) {
        super.onCreate(icicle);
        addPreferencesFromResource(R.xml.omk_settings);

        mStatus = findPreference(KEY_STATUS);
        mEnabled = findPreference(KEY_ENABLED);
        mApps = findPreference(KEY_APPS);
        mKeybox = findPreference(KEY_KEYBOX);
        mPatch = findPreference(KEY_PATCH);

        mEnabled.setOnPreferenceChangeListener((pref, newValue) -> {
            final boolean value = (Boolean) newValue;
            runAsync(() -> {
                try {
                    OmkCtlClient.Response r =
                            OmkCtlClient.call("set_enabled", value ? "1" : "0");
                    if (!r.ok) {
                        throw new IllegalStateException(r.payload);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "set_enabled failed", e);
                    mMain.post(() -> {
                        mEnabled.setChecked(!value);
                        showError(e);
                    });
                }
            });
            return true;
        });

        mApps.setOnPreferenceClickListener(pref -> {
            new SubSettingLauncher(requireContext())
                    .setDestination(OmkAppListFragment.class.getName())
                    .setTitleRes(R.string.omk_apps_title)
                    .setSourceMetricsCategory(getMetricsCategory())
                    .launch();
            return true;
        });

        mKeybox.setOnPreferenceClickListener(pref -> {
            mKeyboxPicker.launch(new String[] {"*/*"});
            return true;
        });

        mPatch.setOnPreferenceClickListener(pref -> {
            showPatchDialog();
            return true;
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.omk_title);
        }
        refreshStatus();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
    }

    private void runAsync(Runnable task) {
        if (mExecutor.isShutdown()) {
            return;
        }
        mExecutor.execute(() -> {
            try {
                task.run();
            } catch (Exception e) {
                Log.e(TAG, "async task failed", e);
            }
        });
    }

    private void refreshStatus() {
        runAsync(() -> {
            final Snapshot snapshot = new Snapshot();
            try {
                OmkCtlClient.Response r = OmkCtlClient.call("status", null);
                if (r.ok) {
                    JSONObject o = new JSONObject(r.payload);
                    snapshot.keymint = o.optString("keymint", "?");
                    snapshot.injected = o.optBoolean("injected", false);
                    snapshot.enabled = o.optBoolean("enabled", false);
                    snapshot.shim = o.optString("shim", "?");
                }
            } catch (Exception e) {
                Log.w(TAG, "status failed", e);
            }
            try {
                OmkCtlClient.Response r = OmkCtlClient.call("get_scoop", null);
                if (r.ok) {
                    snapshot.appCount = new JSONArray(r.payload).length();
                }
            } catch (Exception e) {
                Log.w(TAG, "get_scoop failed", e);
            }
            try {
                OmkCtlClient.Response r = OmkCtlClient.call("keybox_state", null);
                if (r.ok) {
                    snapshot.keyboxRaw = r.payload;
                }
            } catch (Exception e) {
                Log.w(TAG, "keybox_state failed", e);
            }
            try {
                OmkCtlClient.Response r = OmkCtlClient.call("security_patch", null);
                if (r.ok) {
                    snapshot.patchRaw = r.payload;
                }
            } catch (Exception e) {
                Log.w(TAG, "security_patch failed", e);
            }
            mMain.post(() -> {
                if (isAdded()) {
                    applySnapshot(snapshot);
                }
            });
        });
    }

    private void applySnapshot(Snapshot s) {
        if (mStatus != null) {
            mStatus.setSummary(getString(R.string.omk_status_fmt, s.keymint,
                    getString(s.injected ? R.string.omk_yes : R.string.omk_no),
                    getString(s.enabled ? R.string.omk_on : R.string.omk_off),
                    s.shim));
        }
        if (mEnabled != null) {
            mEnabled.setChecked(s.enabled);
        }
        if (mApps != null) {
            mApps.setSummary(getString(R.string.omk_apps_summary_count, s.appCount));
        }
        if (mKeybox != null) {
            mKeybox.setSummary(formatKeybox(s.keyboxRaw));
        }
        if (mPatch != null) {
            mPatch.setSummary(formatPatch(s.patchRaw));
        }
    }

    private String formatKeybox(String raw) {
        if (raw == null || raw.isEmpty()) {
            return getString(R.string.omk_unknown);
        }
        try {
            JSONObject o = new JSONObject(raw);
            return getString(R.string.omk_keybox_summary_fmt,
                    o.optString("source", "?"),
                    o.optString("level", "?"),
                    o.optBoolean("valid", false)
                            ? getString(R.string.omk_yes) : getString(R.string.omk_no));
        } catch (Exception e) {
            return raw;
        }
    }

    private String formatPatch(String raw) {
        if (raw == null || raw.isEmpty()) {
            return getString(R.string.omk_unknown);
        }
        try {
            JSONObject o = new JSONObject(raw);
            return getString(R.string.omk_patch_summary_fmt,
                    o.optString("system", "?"), o.optString("vendor", "?"));
        } catch (Exception e) {
            return raw;
        }
    }

    private void onKeyboxPicked(Uri uri) {
        if (uri == null) {
            return;
        }
        runAsync(() -> {
            try (InputStream in = requireContext().getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IllegalStateException("cannot open selected file");
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] tmp = new byte[8192];
                int n;
                while ((n = in.read(tmp)) != -1) {
                    buf.write(tmp, 0, n);
                }
                String b64 = Base64.encodeToString(buf.toByteArray(), Base64.NO_WRAP);
                OmkCtlClient.Response r = OmkCtlClient.call("install_keybox", b64);
                if (!r.ok) {
                    throw new IllegalStateException(r.payload);
                }
                mMain.post(() -> {
                    if (isAdded()) {
                        Toast.makeText(requireContext(), R.string.omk_keybox_installed,
                                Toast.LENGTH_SHORT).show();
                        refreshStatus();
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "install_keybox failed", e);
                mMain.post(() -> {
                    if (isAdded()) {
                        showError(e);
                    }
                });
            }
        });
    }

    private void showPatchDialog() {
        final Context ctx = requireContext();
        final EditText input = new EditText(ctx);
        input.setInputType(InputType.TYPE_CLASS_DATETIME
                | InputType.TYPE_DATETIME_VARIATION_DATE);
        input.setHint(R.string.omk_patch_hint);

        new AlertDialog.Builder(ctx)
                .setTitle(R.string.omk_patch_title)
                .setMessage(R.string.omk_patch_dialog_message)
                .setView(input)
                .setPositiveButton(R.string.omk_apply, (d, w) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) {
                        value = "auto";
                    }
                    applyPatch(value);
                })
                .setNeutralButton(R.string.omk_patch_auto, (d, w) -> applyPatch("auto"))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void applyPatch(String value) {
        runAsync(() -> {
            try {
                OmkCtlClient.Response r =
                        OmkCtlClient.call("sync_security_patch", value);
                if (!r.ok) {
                    throw new IllegalStateException(r.payload);
                }
                mMain.post(() -> {
                    if (isAdded()) {
                        refreshStatus();
                    }
                });
            } catch (Exception e) {
                Log.e(TAG, "sync_security_patch failed", e);
                mMain.post(() -> {
                    if (isAdded()) {
                        showError(e);
                    }
                });
            }
        });
    }

    private void showError(Exception e) {
        Toast.makeText(requireContext(),
                getString(R.string.omk_op_failed, String.valueOf(e.getMessage())),
                Toast.LENGTH_LONG).show();
    }

    private static final class Snapshot {
        String keymint = "?";
        boolean injected;
        boolean enabled;
        String shim = "?";
        int appCount;
        String keyboxRaw = "";
        String patchRaw = "";
    }
}
