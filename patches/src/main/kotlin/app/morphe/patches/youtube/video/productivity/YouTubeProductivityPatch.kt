/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.productivity

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.loadvideo.loadVideoHookPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import app.morphe.patches.youtube.shared.YouTubeActivityOnCreateFingerprint
import app.morphe.patches.youtube.video.information.playerStatusHook
import app.morphe.patches.youtube.video.information.playerStatusOverrideHook
import app.morphe.patches.youtube.video.information.videoInformationPatch
import app.morphe.patches.youtube.video.information.videoTimeHook

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/productivity/YouTubeProductivityPatch;"
private const val PROVIDER_CLASS =
    "app.morphe.extension.youtube.productivity.ProductivityGateProvider"
private const val IMPORT_ACTIVITY_CLASS =
    "app.morphe.extension.youtube.productivity.GateImportActivity"

val youtubeProductivityPatch = patch(
    // Keep this stable name: an already selected patch remains selected after an update.
    name = "Permanent YouTube productivity guard",
    description = "Permanently unlocks YouTube viewing time only after a verified phone-off period.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoInformationPatch,
        loadVideoHookPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference(
                    key = "morphe_youtube_productivity_guard",
                    summary = true,
                    tag = "app.morphe.extension.youtube.settings.preference.PermanentProductivitySwitchPreference",
                ),
            )
        )

        resourceXml("AndroidManifest.xml").use { manifest ->
            val application = manifest.elements("application").first()
            if (application.children("provider").none { it.attribute("android:name") == PROVIDER_CLASS }) {
                application.appendChild("provider") {
                    setAttribute("android:name", PROVIDER_CLASS)
                    setAttribute("android:authorities", "com.google.android.youtube.productivitygate")
                    setAttribute("android:exported", "true")
                    setAttribute("android:grantUriPermissions", "false")
                }
            }
            if (application.children("activity").none { it.attribute("android:name") == IMPORT_ACTIVITY_CLASS }) {
                application.appendChild("activity") {
                    setAttribute("android:name", IMPORT_ACTIVITY_CLASS)
                    setAttribute("android:exported", "false")
                    setAttribute("android:excludeFromRecents", "true")
                }
            }
        }

        // The wall is attached to YouTube's stable main activity, not to an internal player view.
        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->initialize(Landroid/app/Activity;)V",
        )
        // Charge real wall-clock playback, not the position in the video. Seeking and speed do not alter it.
        videoTimeHook(EXTENSION_CLASS, "videoTimeChanged")
        playerStatusHook(EXTENSION_CLASS, "playerStatusChanged")
        playerStatusOverrideHook(EXTENSION_CLASS, "shouldBlockPlayerStatus")
    }
}
