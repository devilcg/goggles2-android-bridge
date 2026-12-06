// SPDX-License-Identifier: GPL-3.0-or-later
// The app's words in English and Korean: Korean when the phone's language is Korean, English otherwise. Kept beside
// the code that shows them (the screens are built in code), so a new line is written once in both languages.
package com.devilcg.goggles2bridge;

import java.util.Locale;

public final class T {
    private T() {}

    public static boolean ko() { return "ko".equals(Locale.getDefault().getLanguage()); }

    /** {@code en} or {@code ko} for the phone's language. */
    public static String s(String en, String ko) { return ko() ? ko : en; }

    /** Formatted with the phone's own digits rules kept plain (US). */
    public static String f(String en, String ko, Object... args) { return String.format(Locale.US, s(en, ko), args); }
}
