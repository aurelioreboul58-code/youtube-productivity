/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.video.productivity

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.patch.patch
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
import app.morphe.patches.youtube.video.videoid.hookVideoId
import app.morphe.patches.youtube.video.videoid.videoIdPatch

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/productivity/YouTubeProductivityPatch;"

val youtubeProductivityPatch = patch(
    // Keep this stable name: an already selected patch remains selected after an update.
    name = "Permanent YouTube productivity guard",
    description = "Adds a permanent weekday/weekend productivity guard with gradual desaturation, video delays, audio-only mode and overnight playback cutoff.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
        videoIdPatch,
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

        YouTubeActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->initialize(Landroid/app/Activity;)V",
        )
        hookVideoId("$EXTENSION_CLASS->onVideoIdChanged(Ljava/lang/String;)V")
        // Charge real wall-clock foreground playback, not the position in the video.
        videoTimeHook(EXTENSION_CLASS, "videoTimeChanged")
        playerStatusHook(EXTENSION_CLASS, "playerStatusChanged")
        playerStatusOverrideHook(EXTENSION_CLASS, "shouldBlockPlayerStatus")
    }
}
