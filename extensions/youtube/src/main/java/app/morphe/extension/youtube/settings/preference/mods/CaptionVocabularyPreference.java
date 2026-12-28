/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.mods;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.patches.captions.CaptionWordLookupDialog;

/** Opens the saved vocabulary &amp; flashcards manager from Your Mods -> Dual Captions. */
@SuppressWarnings({"unused", "deprecation"})
public final class CaptionVocabularyPreference extends Preference {
    public CaptionVocabularyPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onClick() {
        CaptionWordLookupDialog.showSavedWords(getContext());
    }
}
