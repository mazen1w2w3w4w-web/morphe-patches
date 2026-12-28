/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.video.codecs

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.matchAllMethodIndicesForEach
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.noTitleUnsortedPreferenceCategory
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.misc.settings.settingsPatch
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/youtube/patches/DisableVideoCodecsPatch;"

val disableVideoCodecsPatch = patch(
    name = "Disable video codecs",
    description = "Adds Video & Audio Codec settings under Your Mods (Most Efficient AV1->VP9->AVC & Opus->AAC, Force AV1 even without hardware decoding, VP9/AVC/Opus/AAC selectors, heavy audio blocker, and HDR controls). Video resolution stays under Morphe's official quality patch.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.YOUR_MODS_CODECS.addPreferences(
            noTitleUnsortedPreferenceCategory(
                app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference(
                    key = "morphe_your_mods_codec_status",
                    titleKey = "morphe_your_mods_codec_status_title",
                    summaryKey = "morphe_your_mods_codec_status_summary",
                    tag = "app.morphe.extension.youtube.settings.preference.mods.CodecStatusPreference",
                    selectable = true,
                ),
            ),
            app.morphe.patches.shared.misc.settings.preference.PreferenceCategory(
                key = "morphe_your_mods_video_codec_cat",
                titleKey = "morphe_your_mods_video_codec_cat_title",
                sorting = app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = linkedSetOf(
                    ListPreference(
                        key = "morphe_video_codec",
                        tag = "app.morphe.extension.youtube.settings.preference.VideoCodecListPreference"
                    ),
                    SwitchPreference("morphe_force_av1_codec", summary = true),
                    SwitchPreference("morphe_force_av1_strict", summary = true),
                ),
            ),
            app.morphe.patches.shared.misc.settings.preference.PreferenceCategory(
                key = "morphe_your_mods_audio_codec_cat",
                titleKey = "morphe_your_mods_audio_codec_cat_title",
                sorting = app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = linkedSetOf(
                    ListPreference(
                        key = "morphe_audio_codec",
                        titleKey = "morphe_audio_codec_title",
                        entriesKey = "morphe_audio_codec_entries",
                        entryValuesKey = "morphe_audio_codec_entry_values",
                    ),
                    SwitchPreference("morphe_force_opus_audio", summary = true),
                    SwitchPreference("morphe_disable_heavy_audio", summary = true),
                ),
            ),
            app.morphe.patches.shared.misc.settings.preference.PreferenceCategory(
                key = "morphe_your_mods_hdr_cat",
                titleKey = "morphe_your_mods_hdr_cat_title",
                sorting = app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = linkedSetOf(
                    SwitchPreference("morphe_disable_hdr_video"),
                    SwitchPreference("morphe_force_hdr_video", summary = true),
                ),
            ),
        )

        Vp9CapabilityFingerprint.method.addInstructions(
            0,
            """
                invoke-static {}, $EXTENSION_CLASS->allowVP9()Z
                move-result v0
                if-nez v0, :default
                return v0
                :default
                nop
            """
        )

        CodecSupportCheckFingerprint.method.addInstructions(
            0,
            """
                invoke-static { p2 }, $EXTENSION_CLASS->codecSupportOverride(Ljava/lang/String;)I
                move-result v0
                if-ltz v0, :default
                return v0
                :default
                nop
            """
        )

        HDRCapabilityFingerprint.matchAllMethodIndicesForEach { index ->
            val instruction = getInstruction<FiveRegisterInstruction>(index)
            val register = instruction.registerC

            replaceInstruction(
                index,
                "invoke-static { v$register }, $EXTENSION_CLASS->" +
                        $$"overrideSupportedHdrTypes(Landroid/view/Display$HdrCapabilities;)[I"
            )
        }
    }
}
