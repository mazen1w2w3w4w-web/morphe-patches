/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

/**
 * Translation service used for dual/translated captions.
 *
 * <p>{@link #GOOGLE_EDGE} and {@link #MYMEMORY} work without an API key.
 * All AI/API providers use the user's API key (with smart preset URLs and models)
 * and optionally fall back to {@link #GOOGLE_EDGE} on errors or rate limits.
 */
public enum CaptionTranslateProvider {
    GOOGLE_EDGE,
    MYMEMORY,
    DEEPL,
    GEMINI,
    OPENAI,
    GROQ,
    OPENROUTER,
    DEEPSEEK,
    CLAUDE,
    OPENAI_COMPATIBLE,
    LIBRETRANSLATE;

    public boolean isFreeWithoutKey() {
        return this == GOOGLE_EDGE || this == MYMEMORY || this == LIBRETRANSLATE;
    }

    public boolean requiresApiKey() {
        return !isFreeWithoutKey();
    }

    public boolean isLlm() {
        return this == GEMINI
                || this == OPENAI
                || this == GROQ
                || this == OPENROUTER
                || this == DEEPSEEK
                || this == CLAUDE
                || this == OPENAI_COMPATIBLE;
    }

    public boolean isOpenAiStyle() {
        return this == OPENAI
                || this == GROQ
                || this == OPENROUTER
                || this == DEEPSEEK
                || this == OPENAI_COMPATIBLE;
    }

    public boolean usesModel() {
        return isLlm();
    }

    public boolean usesBaseUrl() {
        return isOpenAiStyle() || this == LIBRETRANSLATE;
    }

    public String defaultModel() {
        return switch (this) {
            case GEMINI -> "gemini-2.5-flash";
            case OPENAI -> "gpt-4o-mini";
            case GROQ -> "llama-3.3-70b-versatile";
            case OPENROUTER -> "google/gemini-2.0-flash-exp:free";
            case DEEPSEEK -> "deepseek-chat";
            case CLAUDE -> "claude-3-5-haiku-latest";
            case OPENAI_COMPATIBLE -> "gpt-4o-mini";
            default -> "";
        };
    }

    public String defaultBaseUrl() {
        return switch (this) {
            case OPENAI -> "https://api.openai.com/v1";
            case GROQ -> "https://api.groq.com/openai/v1";
            case OPENROUTER -> "https://openrouter.ai/api/v1";
            case DEEPSEEK -> "https://api.deepseek.com/v1";
            case CLAUDE -> "https://api.anthropic.com/v1/messages";
            case OPENAI_COMPATIBLE -> "https://api.openai.com/v1";
            case LIBRETRANSLATE -> "https://libretranslate.com/translate";
            default -> "";
        };
    }

    public String[] suggestedModels() {
        return switch (this) {
            case GEMINI -> new String[]{"gemini-2.5-flash", "gemini-2.5-pro", "gemini-2.0-flash"};
            case OPENAI -> new String[]{"gpt-4o-mini", "gpt-4.1-mini", "gpt-4o"};
            case GROQ -> new String[]{"llama-3.3-70b-versatile", "llama-3.1-8b-instant", "gemma2-9b-it"};
            case OPENROUTER -> new String[]{
                    "google/gemini-2.0-flash-exp:free",
                    "meta-llama/llama-3.3-70b-instruct:free",
                    "openai/gpt-4o-mini"
            };
            case DEEPSEEK -> new String[]{"deepseek-chat", "deepseek-reasoner"};
            case CLAUDE -> new String[]{"claude-3-5-haiku-latest", "claude-3-7-sonnet-latest"};
            default -> new String[0];
        };
    }
}
