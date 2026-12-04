/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.applemusicartwork;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.URLLinkPreference;

/** Opens Archimetrix's GitHub profile from the motion artwork info dialog. */
@SuppressWarnings("unused")
public final class MotionArtworkAboutPreference extends URLLinkPreference {
    {
        externalURL = "https://github.com/Archimetrix";
    }

    public MotionArtworkAboutPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
}
