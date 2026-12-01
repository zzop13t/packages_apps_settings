/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.settings.display

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.android.settings.R
import com.android.settingslib.metadata.PreferenceAvailabilityProvider
import com.android.settingslib.metadata.PreferenceMetadata
import com.android.settingslib.metadata.preferencesapi.preconditions.PreconditionStability
import com.android.settingslib.preference.PreferenceBinding

/**
 * Entry point of the device ambient display / gesture settings, which is where pocket detection
 * ("pulse the display when the phone is taken out of the pocket") is configured.
 *
 * The screen itself lives in the device doze package; this preference only forwards to it.
 */
class PocketModePreference :
    PreferenceMetadata,
    PreferenceBinding,
    PreferenceAvailabilityProvider {

    override val key: String
        get() = KEY

    override val purpose: Int
        get() = R.string.pocket_mode_purpose

    override val title: Int
        get() = R.string.pocket_mode_title

    override val summary: Int
        get() = R.string.pocket_mode_summary

    override val indexable
        get() = true

    override val availabilityDescription =
        "The device must ship the ambient display settings package."

    override fun getAvailabilityStability() = PreconditionStability.STABLE_UNTIL_APK_UPDATE

    override fun isAvailable(context: Context) = context.resolveDozeSettings() != null

    /**
     * The preference framework launches this intent when the row is tapped; it is also what makes
     * the row selectable in the first place.
     */
    override fun intent(context: Context): Intent = Intent().setComponent(
        ComponentName(DOZE_PACKAGE, DOZE_ACTIVITY))

    private fun Context.resolveDozeSettings(): ComponentName? =
        Intent(ACTION_DOZE_SETTINGS).setPackage(DOZE_PACKAGE).resolveActivity(packageManager)

    companion object {
        const val KEY = "pocket_mode"

        const val DOZE_PACKAGE = "com.abyss.settings.doze"
        const val DOZE_ACTIVITY = "com.abyss.settings.doze.DozeSettingsActivity"
        const val ACTION_DOZE_SETTINGS = "com.abyss.settings.device.DOZE_SETTINGS"
    }
}
