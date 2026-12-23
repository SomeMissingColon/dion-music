package com.eddyizm.tempus.util;

import android.content.Context;

import java.util.Locale;

/** Formats collapsing-header titles (artist/album pages); a flavor can request all caps via R.bool.header_title_all_caps. */
public final class HeaderTitle {
    private HeaderTitle() {}

    public static CharSequence format(Context context, CharSequence title) {
        if (title == null) return null;
        boolean caps = context.getResources().getBoolean(com.eddyizm.tempus.R.bool.header_title_all_caps);
        return caps ? title.toString().toUpperCase(Locale.getDefault()) : title;
    }
}
