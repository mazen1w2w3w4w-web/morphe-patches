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
    description = "Adds top-level Codec & Data Saver settings: Smart Save (AV1 -> VP9 -> AVC fallback), Force AV1 (even without hardware decoding), VP9/AVC selector, data-saver resolution profiles, mobile-only saver, and HDR controls.",
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        PreferenceScreen.CODECS.addPreferences(
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_force_av1_codec", summary = true),
                ListPreference(
                    key = "morphe_video_codec",
                    tag = "app.morphe.extension.youtube.settings.preference.VideoCodecListPreference"
                ),
                SwitchPreference("morphe_force_av1_strict", summary = true),
            ),
            noTitleUnsortedPreferenceCategory(
                ListPreference(
                    key = "morphe_data_saver_profile",
                    titleKey = "morphe_data_saver_profile_title",
                    entriesKey = "morphe_data_saver_profile_entries",
                    entryValuesKey = "morphe_data_saver_profile_entry_values",
                ),
                SwitchPreference("morphe_data_saver_mobile_only", summary = true),
                SwitchPreference("morphe_data_saver_auto_no_hdr", summary = true),
            ),
            noTitleUnsortedPreferenceCategory(
                SwitchPreference("morphe_disable_hdr_video"),
                SwitchPreference("morphe_force_hdr_video", summary = true),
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
