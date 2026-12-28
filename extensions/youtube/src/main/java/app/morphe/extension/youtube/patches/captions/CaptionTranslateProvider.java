/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

/**
 * Translation service used for dual/translated captions.
 *
 * <p>{@link #GOOGLE_EDGE} requires no API key. The other providers use the user's API key
 * (and optional endpoint/model) and fall back to {@link #GOOGLE_EDGE} when enabled.
 */
public enum CaptionTranslateProvider {
    GOOGLE_EDGE,
    DEEPL,
    GEMINI,
    OPENAI_COMPATIBLE,
    LIBRETRANSLATE;

    public boolean requiresApiKey() {
        return this == DEEPL || this == GEMINI || this == OPENAI_COMPATIBLE;
    }

    public boolean usesModel() {
        return this == GEMINI || this == OPENAI_COMPATIBLE;
    }

    public boolean usesBaseUrl() {
        return this == OPENAI_COMPATIBLE || this == LIBRETRANSLATE;
    }

    public String defaultModel() {
        return switch (this) {
            case GEMINI -> "gemini-2.5-flash";
            case OPENAI_COMPATIBLE -> "gpt-4o-mini";
            default -> "";
        };
    }

    public String defaultBaseUrl() {
        return switch (this) {
            case OPENAI_COMPATIBLE -> "https://api.openai.com/v1";
            case LIBRETRANSLATE -> "https://libretranslate.com/translate";
            default -> "";
        };
    }
}
