/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

/**
 * Prompt presets controlling how LLM translation providers render subtitles.
 */
public enum CaptionTranslateStyle {
    NATURAL,
    LITERAL,
    SIMPLE_ARABIC,
    EGYPTIAN,
    TECHNICAL,
    CUSTOM;

    public String instruction(String customPrompt) {
        return switch (this) {
            case NATURAL ->
                    "Keep the translation natural, fluent, and concise for video subtitles.";
            case LITERAL ->
                    "Translate closely and literally to help language learners map each word and phrase to the original sentence.";
            case SIMPLE_ARABIC ->
                    "Use clear, simple, everyday Modern Standard Arabic that is easy to read quickly while watching.";
            case EGYPTIAN ->
                    "When translating into Arabic, use natural everyday Egyptian Arabic (العامية المصرية) while keeping meaning accurate; for other target languages use natural casual speech.";
            case TECHNICAL ->
                    "Translate accurately for technical/educational content; keep standard technical acronyms or programming identifiers intact when clearer.";
            case CUSTOM -> customPrompt == null || customPrompt.trim().isEmpty()
                    ? "Keep the translation natural, fluent, and concise for video subtitles."
                    : customPrompt.trim();
        };
    }
}
