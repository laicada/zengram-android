package org.telegram.zengram;

import android.app.Activity;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.AlertDialog;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Tells about a new release of Zengram on GitHub. The browser downloads it, Android installs it over the old one. */
public final class ZUpdater {

    public static final String PAGE = "https://github.com/laicada/zengram-android/releases/latest";
    private static final String LATEST = "https://api.github.com/repos/laicada/zengram-android/releases/latest";
    private static final long PERIOD = 12 * 60 * 60 * 1000L;
    private static final int MAX_NOTES = 1500;
    private static final int MAX_ANSWER = 1024 * 1024;

    private static final String CHECKED = "update_checked";
    private static final String SKIPPED = "update_skipped";

    private static boolean checking;

    private ZUpdater() {}

    private static final class Release {
        String version, notes, url;
    }

    public static String version() {
        try {
            return ApplicationLoader.applicationContext.getPackageManager().getPackageInfo(ApplicationLoader.applicationContext.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * By itself: twice a day, and nothing is said about a version that was put off.
     * done gets whether there is a newer version (it is shown here) and an error, null if there was none.
     */
    public static void check(Activity activity, boolean byHand, Utilities.Callback2<Boolean, String> done) {
        final SharedPreferences preferences = ZSettings.preferences();
        final long now = System.currentTimeMillis();
        if (checking || !byHand && Math.abs(now - preferences.getLong(CHECKED, 0)) < PERIOD) {
            if (done != null) {
                done.run(false, null);
            }
            return;
        }
        checking = true;
        new Thread(() -> {
            Release release = null;
            boolean failed = false;
            try {
                release = load();
            } catch (Exception e) {
                failed = true;
            }
            final Release found = release;
            final boolean error = failed;
            AndroidUtilities.runOnUIThread(() -> {
                checking = false;
                if (!error) {
                    preferences.edit().putLong(CHECKED, now).apply();
                }
                final boolean isNew = found != null && isNewer(found.version, version());
                final boolean shows = isNew && (byHand || !found.version.equals(preferences.getString(SKIPPED, null)));
                if (shows && !activity.isFinishing() && !activity.isDestroyed()) {
                    show(activity, found);
                }
                if (done != null) {
                    done.run(isNew, error ? ZText.get("Could not reach GitHub.", "Не удалось связаться с GitHub.") : null);
                }
            });
        }, "ZengramUpdate").start();
    }

    private static Release load() throws Exception {
        final HttpURLConnection connection = (HttpURLConnection) new URL(LATEST).openConnection();
        try {
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(15000);
            connection.setRequestProperty("User-Agent", "Zengram/" + version());
            if (connection.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
                return null; // no releases yet
            }
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                final byte[] buffer = new byte[16 * 1024];
                int count;
                while ((count = input.read(buffer)) > 0 && bytes.size() < MAX_ANSWER) {
                    bytes.write(buffer, 0, count);
                }
            }
            final JSONObject object = new JSONObject(bytes.toString("UTF-8"));
            final Release result = new Release();
            result.version = object.getString("tag_name").replaceFirst("^[vV]", "");
            result.notes = object.isNull("body") ? "" : object.optString("body").replaceAll("[*#`]", "").trim();
            if (result.notes.length() > MAX_NOTES) {
                result.notes = result.notes.substring(0, MAX_NOTES) + "…";
            }
            result.url = PAGE;
            final JSONArray assets = object.optJSONArray("assets");
            for (int i = 0; assets != null && i < assets.length(); i++) {
                final JSONObject asset = assets.getJSONObject(i);
                final String url = asset.optString("browser_download_url");
                if (asset.optString("name").endsWith(".apk") && url.startsWith("https://github.com/laicada/zengram-android/")) {
                    result.url = url;
                    break;
                }
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    /** By numbers: 0.1.10 is newer than 0.1.9, 0.1.0.1 than 0.1.0. */
    static boolean isNewer(String version, String than) {
        final String[] a = version.split("\\."), b = than.split("\\.");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            final int x = i < a.length ? number(a[i]) : 0, y = i < b.length ? number(b[i]) : 0;
            if (x != y) {
                return x > y;
            }
        }
        return false;
    }

    private static int number(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static void show(Activity activity, Release release) {
        final AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Zengram " + release.version);
        builder.setMessage(release.notes.isEmpty() ? ZText.get("A new version is out.", "Вышла новая версия.") : release.notes);
        builder.setPositiveButton(ZText.get("Download", "Скачать"), (dialog, which) -> Browser.openUrlInSystemBrowser(activity, release.url));
        builder.setNegativeButton(ZText.get("Later", "Позже"), (dialog, which) -> ZSettings.preferences().edit().putString(SKIPPED, release.version).apply());
        builder.show();
    }
}
