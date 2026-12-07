package za.co.adyo.android.helpers;

import android.content.Context;
import android.webkit.WebSettings;

/**
 * The device's default WebView user agent, read once and reused.
 *
 * Requests used to create a new WebView to read it, on every impression and once for every header added, about nine
 * WebViews (a few ms each on the main thread) per impression.
 */
public final class UserAgent {

    private static volatile String cached;

    private UserAgent() {
    }

    public static String get(Context context) {
        String userAgent = cached;
        if (userAgent != null) {
            return userAgent;
        }
        try {
            userAgent = WebSettings.getDefaultUserAgent(context.getApplicationContext());
            cached = userAgent;
            return userAgent;
        } catch (Exception e) {
            // No WebView provider right now (being updated, or disabled): the system's HTTP agent, not cached, so a
            // later call tries again.
            return System.getProperty("http.agent");
        }
    }
}
