package cat.samyama.llegeixme;

import android.content.Intent;
import android.net.Uri;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

/** Pont entre la pàgina web (window.AndroidTTS) i el motor de lectura natiu. */
public class Bridge {

    private final MainActivity a;

    Bridge(MainActivity a) {
        this.a = a;
    }

    private Lector L() {
        return Lector.get(a);
    }

    private void ui(Runnable r) {
        L().h.post(r);
    }

    @JavascriptInterface public String voices() { return L().voicesJson(); }
    @JavascriptInterface public String state() { return L().stateJson(); }
    @JavascriptInterface public void load(String json) { ui(() -> L().load(json)); }
    @JavascriptInterface public void play(int i) { ui(() -> L().play(i)); }
    @JavascriptInterface public void pause() { ui(() -> L().pause()); }
    @JavascriptInterface public void setRate(double r, boolean restart) { ui(() -> L().setRate((float) r, restart)); }
    @JavascriptInterface public void setVoice(String name, boolean restart) { ui(() -> L().setVoice(name, restart)); }
    @JavascriptInterface public void preview(String name, String text, double r) { ui(() -> L().preview(name, text, (float) r)); }
    @JavascriptInterface public void sleep(int minutes) { ui(() -> L().sleepMinutes(minutes)); }
    @JavascriptInterface public void stopAt(int i) { ui(() -> L().stopAtIndex(i)); }
    @JavascriptInterface public String shared() { return a.sharedJson(); }
    @JavascriptInterface public void clearShared() { a.runOnUiThread(a::clearShared); }
    @JavascriptInterface public String version() { return "1.4"; }

    /** Baixa una adreça (article o PDF) sense les limitacions del navegador. */
    @JavascriptInterface
    public void fetchUrl(String url, String id) {
        final String safeId = id.replaceAll("[^A-Za-z0-9]", "");
        new Thread(() -> {
            java.net.HttpURLConnection c = null;
            try {
                String u = url;
                for (int hop = 0; hop < 6; hop++) {
                    c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(30000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
                    c.setRequestProperty("Accept-Language", "ca,es;q=0.9,en;q=0.8");
                    int code = c.getResponseCode();
                    if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                        u = new java.net.URL(new java.net.URL(u), c.getHeaderField("Location")).toString();
                        c.disconnect();
                        continue;
                    }
                    if (code >= 400) throw new java.io.IOException("error " + code);
                    break;
                }
                String type = c.getContentType() == null ? "" : c.getContentType();
                java.io.File f = new java.io.File(a.getCacheDir(), "fetch-" + safeId);
                long total = 0;
                try (java.io.InputStream in = c.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(f)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > 80L * 1024 * 1024) throw new java.io.IOException("l'arxiu és massa gran");
                        out.write(buf, 0, n);
                    }
                }
                a.fetched.put(safeId, new String[]{f.getAbsolutePath(), type});
                MainActivity.js("window.__nt&&__nt.onFetch('" + safeId + "',true," + org.json.JSONObject.quote(type) + ",'')");
            } catch (Exception e) {
                String m = e.getMessage() == null ? "error de connexió" : e.getMessage();
                MainActivity.js("window.__nt&&__nt.onFetch('" + safeId + "',false,''," + org.json.JSONObject.quote(m) + ")");
            } finally {
                if (c != null) c.disconnect();
            }
        }).start();
    }

    /** Obre el reconeixement de veu de Google per dictar. */
    @JavascriptInterface
    public void dictate(String lang) {
        a.runOnUiThread(() -> a.startDictation(lang));
    }

    @JavascriptInterface
    public boolean batteryOk() {
        PowerManager pm = (PowerManager) a.getSystemService(android.content.Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(a.getPackageName());
    }

    @JavascriptInterface
    public void openBattery() {
        a.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + a.getPackageName()));
                a.startActivity(i);
            } catch (Exception e) {
                try {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                    i.setData(Uri.parse("package:" + a.getPackageName()));
                    a.startActivity(i);
                } catch (Exception ignored) { }
            }
        });
    }

    @JavascriptInterface
    public void openTtsSettings() {
        a.runOnUiThread(() -> {
            try {
                a.startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
            } catch (Exception ignored) { }
        });
    }
}
