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
    @JavascriptInterface public String version() { return "1.3"; }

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
