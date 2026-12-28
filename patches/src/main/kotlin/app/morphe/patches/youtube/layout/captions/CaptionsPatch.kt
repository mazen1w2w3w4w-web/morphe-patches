/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.ListPreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.TextPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.seekBarPreference
import app.morphe.patches.shared.misc.textcomponent.lithoSpannableStringPatch
import app.morphe.patches.youtube.layout.buttons.overlay.addPlayerOverlayPreferences
import app.morphe.patches.youtube.layout.buttons.overlay.playerOverlayButtonsSettingsPatch
import app.morphe.patches.youtube.layout.player.icons.copyPlayerButtonIcons
import app.morphe.patches.youtube.misc.extension.sharedExtensionPatch
import app.morphe.patches.youtube.misc.litho.rendernext.renderNextHookPatch
import app.morphe.patches.youtube.misc.playercontrols.addPlayerTopButton
import app.morphe.patches.youtube.misc.playercontrols.playerTopButtonsPatch
import app.morphe.patches.youtube.misc.playservice.is_21_10_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.misc.settings.PreferenceScreen
import app.morphe.patches.youtube.shared.Constants.COMPATIBILITY_YOUTUBE
import com.android.tools.smali.dexlib2.builder.BuilderInstruction

internal const val CAPTIONS_ACTIVE = "Lapp/morphe/extension/youtube/settings/Settings;->CAPTIONS_ACTIVE:Z"
private const val DUAL_CAPTIONS_BUTTON = "Lapp/morphe/extension/youtube/videoplayer/DualCaptionsButton;"

/**
 * Caption settings. Used to organize all caption related settings together.
 */
internal val settingsMenuCaptionGroup = mutableSetOf<BasePreference>()

val captionsPatch = patch(
    name = "Captions",
    description = "Adds Language Reactor-style dual captions (Arabic primary + English secondary by default) unified for regular videos & Shorts, " +
            "organized inside Your Mods (Codecs, Dual Captions & AI + Animations, Data Usage tracker), " +
            "plus a fast lag-free in-player quick control sheet, 11 AI/free translation providers, word lookup popup, and flashcards.",
) {
    dependsOn(
        sharedExtensionPatch,
        lithoSpannableStringPatch,
        renderNextHookPatch,
        playerTopButtonsPatch,
        playerOverlayButtonsSettingsPatch,
        autoCaptionsPatch,
        preferredCaptionLanguagePatch,
        autoTranslateCaptionsPatch,
        captionCookiesPatch,
        transcriptPatch,
        translatedCaptionPensPatch,
        captionTrackCapturePatch,
        captionWindowMeasurePatch,
        stableCaptionBlocksPatch,
        captionViewportPatch,
        nativeCaptionFormattingPatch,
        captionsInPipPatch,
        captionsAfterSeekPatch,
        copyTranscriptPatch,
        transcriptSearchPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE)

    execute {
        copyPlayerButtonIcons("dualcaptionsbutton", "morphe_dual_captions_button")
        addPlayerOverlayPreferences(SwitchPreference("morphe_dual_captions_button"))
        addPlayerTopButton(DUAL_CAPTIONS_BUTTON)

        val assSupported = is_21_15_or_greater && copyNekoCapAssResources()
        if (is_21_15_or_greater) {
            hookCommunityCaptionMenu()
        }
        val remaining = settingsMenuCaptionGroup.associateByTo(mutableMapOf()) { it.key }
        fun take(vararg keys: String) = keys.mapNotNull { remaining.remove(it) }.toSet()

        fun custom(key: String, className: String, summary: Boolean = false) =
            NonInteractivePreference(
                key = key,
                tag = "app.morphe.extension.youtube.settings.preference.captions.$className",
                selectable = true,
                summaryKey = if (summary) "${key}_summary" else null,
            )

        fun modPref(key: String, className: String, summary: Boolean = true) =
            NonInteractivePreference(
                key = key,
                titleKey = "${key}_title",
                summaryKey = if (summary) "${key}_summary" else null,
                tag = "app.morphe.extension.youtube.settings.preference.mods.$className",
                selectable = true,
            )

        // Turning off Morphe captions disables all caption settings, without changing their saved values.
        val enabledKey = "morphe_captions_enabled"
        fun category(key: String, entries: Set<BasePreference>, titleKey: String = "${key}_title") = PreferenceCategory(
            key = key,
            titleKey = titleKey,
            sorting = PreferenceScreenPreference.Sorting.UNSORTED,
            preferences = entries,
            dependency = enabledKey,
        )
        val modsCaptionsEnabledKey = "morphe_your_mods_captions_enabled"
        fun modsCategory(
            key: String,
            entries: Set<BasePreference>,
            titleKey: String = "${key}_title",
            dependency: String? = null,
        ) = PreferenceCategory(
            key = key,
            titleKey = titleKey,
            sorting = PreferenceScreenPreference.Sorting.UNSORTED,
            preferences = entries,
            dependency = dependency,
        )

        val visibility = take("morphe_auto_captions_style", "morphe_caption_known_audio_languages")
        val appearanceEditorPref = take("morphe_caption_appearance_editor")
        val primaryLangOrder = custom("morphe_caption_language_order", "CaptionLanguageOrderPreference")
        val secondaryLangPref = take("morphe_secondary_caption_language")
        val languages = setOf(
            custom("morphe_caption_translation_menu", "CaptionLanguageOrderPreference", summary = true)
        ) + if (is_21_15_or_greater) setOf(SwitchPreference("morphe_community_captions", summary = true))
        else emptySet()

        val unifiedControls = linkedSetOf<BasePreference>(
            SwitchPreference("morphe_dual_captions_button"),
            SwitchPreference("morphe_force_dual_translation", titleKey = "morphe_force_dual_translation_title", summary = true),
            SwitchPreference("morphe_unified_shorts_captions", titleKey = "morphe_unified_shorts_captions_title", summary = true),
            primaryLangOrder,
        ) + secondaryLangPref + appearanceEditorPref

        val animationsCat = linkedSetOf<BasePreference>(
            ListPreference(
                "morphe_caption_anim_style",
                titleKey = "morphe_caption_anim_style_title",
                entriesKey = "morphe_caption_anim_style_entries",
                entryValuesKey = "morphe_caption_anim_style_entry_values",
            ),
            seekBarPreference("morphe_caption_anim_duration_ms", selectable = true),
            SwitchPreference("morphe_caption_anim_on_change", summary = true),
            SwitchPreference("morphe_caption_anim_word_pulse", summary = true),
            SwitchPreference("morphe_caption_anim_panel_spring", summary = true),
        )

        val translationApi = linkedSetOf<BasePreference>(
            ListPreference(
                "morphe_caption_translate_provider",
                titleKey = "morphe_caption_translate_provider_title",
                entriesKey = "morphe_caption_translate_provider_entries",
                entryValuesKey = "morphe_caption_translate_provider_entry_values",
            ),
            TextPreference(
                "morphe_caption_translate_api_key",
                titleKey = "morphe_caption_translate_api_key_title",
                summaryKey = "morphe_caption_translate_api_key_summary",
            ),
            TextPreference(
                "morphe_caption_translate_base_url",
                titleKey = "morphe_caption_translate_base_url_title",
                summaryKey = "morphe_caption_translate_base_url_summary",
            ),
            TextPreference(
                "morphe_caption_translate_model",
                titleKey = "morphe_caption_translate_model_title",
                summaryKey = "morphe_caption_translate_model_summary",
            ),
            ListPreference(
                "morphe_caption_translate_style",
                titleKey = "morphe_caption_translate_style_title",
                entriesKey = "morphe_caption_translate_style_entries",
                entryValuesKey = "morphe_caption_translate_style_entry_values",
            ),
            TextPreference(
                "morphe_caption_translate_custom_prompt",
                titleKey = "morphe_caption_translate_custom_prompt_title",
                summaryKey = "morphe_caption_translate_custom_prompt_summary",
            ),
            seekBarPreference("morphe_caption_translate_temperature", selectable = true),
            SwitchPreference(
                "morphe_caption_translate_fallback",
                titleKey = "morphe_caption_translate_fallback_title",
                summary = true,
            ),
            modPref("morphe_caption_api_test_btn", "CaptionApiTestPreference"),
        )

        val wordLookupCat = linkedSetOf<BasePreference>(
            SwitchPreference("morphe_caption_word_tap_enabled", titleKey = "morphe_word_tap_enabled_title"),
            SwitchPreference("morphe_caption_word_auto_pause", titleKey = "morphe_word_auto_pause_title"),
            SwitchPreference("morphe_caption_word_use_ai", titleKey = "morphe_word_use_ai_title"),
            ListPreference(
                "morphe_caption_word_ai_provider",
                titleKey = "morphe_word_ai_provider_title",
                entriesKey = "morphe_word_ai_provider_entries",
                entryValuesKey = "morphe_word_ai_provider_entry_values",
            ),
            TextPreference(
                "morphe_caption_word_ai_api_key",
                titleKey = "morphe_word_ai_key_title",
                summaryKey = "morphe_word_ai_key_summary",
            ),
            TextPreference(
                "morphe_caption_word_ai_prompt",
                titleKey = "morphe_word_ai_prompt_title",
                summaryKey = "morphe_word_ai_prompt_summary",
            ),
            seekBarPreference("morphe_caption_word_popup_scale", selectable = true),
            seekBarPreference("morphe_caption_word_popup_opacity", selectable = true),
            modPref("morphe_caption_vocabulary_btn", "CaptionVocabularyPreference"),
            modPref("morphe_caption_clear_cache_btn", "CaptionClearCachePreference", summary = false),
        )

        // Populate Your Mods -> Dual Captions (Page 2) with master disable switch at top
        PreferenceScreen.YOUR_MODS_CAPTIONS.addPreferences(
            SwitchPreference(modsCaptionsEnabledKey, summary = true),
            modsCategory("morphe_your_mods_captions_unified", unifiedControls, dependency = modsCaptionsEnabledKey),
            modsCategory("morphe_your_mods_captions_anim", animationsCat, dependency = modsCaptionsEnabledKey),
            modsCategory("morphe_your_mods_captions_ai", translationApi, dependency = modsCaptionsEnabledKey),
            modsCategory("morphe_your_mods_captions_words", wordLookupCat, dependency = modsCaptionsEnabledKey),
        )

        // Populate Your Mods -> Data Usage ("استهلاكك", Page 3)
        PreferenceScreen.YOUR_MODS_USAGE.addPreferences(
            modsCategory(
                "morphe_your_mods_usage_overview",
                linkedSetOf(
                    modPref("morphe_usage_summary_card", "DataUsageSummaryPreference", summary = false),
                    SwitchPreference("morphe_data_usage_tracking_enabled", summary = true),
                ),
            ),
            modsCategory(
                "morphe_your_mods_usage_controls",
                linkedSetOf(
                    ListPreference(
                        "morphe_data_usage_mobile_limit_mb",
                        titleKey = "morphe_data_usage_mobile_limit_mb_title",
                        entriesKey = "morphe_data_usage_limit_entries",
                        entryValuesKey = "morphe_data_usage_limit_entry_values",
                    ),
                    modPref("morphe_usage_reset_pref", "DataUsageResetPreference"),
                ),
            ),
        )

        // One-tap disable-all row directly on Your Mods screen
        PreferenceScreen.YOUR_MODS_SCREEN.addPreferences(
            modPref("morphe_disable_all_mods", "DisableAllModsPreference"),
        )

        val presentation = take(
            "morphe_stable_caption_blocks",
            "morphe_captions_in_pip",
            "morphe_captions_in_miniplayer",
            "morphe_hide_captions_on_fullscreen_drag",
        )
        val copyTranscript = take(
            "morphe_copy_transcript",
            "morphe_copy_transcript_timestamps",
            "morphe_copy_transcript_chapters",
            "morphe_copy_transcript_shorts_flyout",
        )
        val transcriptSearch = take(
            "morphe_transcript_search",
            "morphe_transcript_search_flyout",
        )

        val infoSections = linkedSetOf("automatic_visibility", "languages")
        if (is_21_15_or_greater) infoSections += listOf("bilingual", "stable")
        if (is_21_10_or_greater) infoSections += listOf("appearance", "publisher")
        if (is_21_15_or_greater) {
            infoSections += "community"
            if (assSupported) infoSections += "community_ass"
        }
        infoSections += "export"
        infoSections += listOf("playback", "limitations")

        PreferenceScreen.CAPTIONS.addPreferences(
            modPref("morphe_open_your_mods_captions", "OpenYourModsCaptionsPreference"),
            screenInfoPreferenceCategory(
                key = "morphe_captions_about",
                preferences = infoSections.mapTo(linkedSetOf()) { section ->
                    NonInteractivePreference(
                        "morphe_captions_about_$section",
                        titleKey = if (section == "community_ass") null else "morphe_captions_about_${section}_title",
                    )
                },
            ),
            SwitchPreference(enabledKey, summary = true),
            category("morphe_caption_visibility_group", visibility),
            category("morphe_captions_presentation", presentation),
            category("morphe_captions_languages", languages),
            PreferenceScreenPreference(
                key = "morphe_captions_advanced",
                sorting = PreferenceScreenPreference.Sorting.UNSORTED,
                preferences = remaining.values.toSet() +
                        category("morphe_copy_transcript_category", copyTranscript, "morphe_copy_transcript_title") +
                        category("morphe_transcript_search_category", transcriptSearch, "morphe_transcript_search_category_title"),
                dependency = enabledKey,
            ),
        )
    }
}

/**
 * Replace [count] instructions at [index] with [smaliInstructions], keeping the control flow label
 * of the first replaced instruction on the new code.
 *
 * Unlike separate edits before and after an instruction, the new code is added in one call,
 * so a temporary register keeps its value from before the replaced instructions to after them.
 * The new code must include the replaced instructions, if they should still run.
 */
internal fun MutableMethod.replaceInstructionsAtControlFlowLabel(
    index: Int,
    count: Int,
    smaliInstructions: String,
) {
    // Adding registers for the new code replaces instruction objects, and can also add or remove
    // the alignment nop of switch data. The location of an instruction stays correct for both.
    val second = getInstruction<BuilderInstruction>(index + 1).location
    addInstructionsAtControlFlowLabel(index, smaliInstructions)
    // The replaced instructions are now after the new code.
    removeInstructions(second.index - 1, count)
}
