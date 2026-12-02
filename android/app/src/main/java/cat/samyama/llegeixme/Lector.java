package cat.samyama.llegeixme;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Motor de lectura: fa servir el TextToSpeech d'Android (les veus de Google del mòbil)
 * i continua llegint encara que l'app estigui en segon pla o la pantalla bloquejada.
 */
public class Lector implements TextToSpeech.OnInitListener {

    private static Lector instance;
    private static final int AHEAD = 3; // frases a la cua per evitar silencis

    public static synchronized Lector get(Context c) {
        if (instance == null) instance = new Lector(c.getApplicationContext());
        return instance;
    }

    final Context ctx;
    final Handler h = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;
    private TextToSpeech tts;
    private boolean ready = false;
    private Runnable pending;

    String bookId = "";
    String title = "Llegeix-me";
    String author = "";
    final List<String> texts = new ArrayList<>();
    int idx = 0;
    boolean playing = false;
    float rate = 1f;
    String voice = null;
    int stopAt = -1;
    private int gen = 0;
    private int errors = 0;
    private boolean resumeOnGain = false;

    private AudioManager am;
    private AudioFocusRequest focusReq;
    private PowerManager.WakeLock wl;

    private final Runnable sleepTask = () -> {
        if (playing) {
            pause();
            MainActivity.js("window.__nt&&__nt.onSleep()");
        }
    };

    private Lector(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("lector", Context.MODE_PRIVATE);
        bookId = prefs.getString("book", "");
        idx = prefs.getInt("idx", 0);
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        tts = new TextToSpeech(c, this);
    }

    @Override
    public void onInit(int status) {
        h.post(() -> {
            ready = status == TextToSpeech.SUCCESS;
            if (!ready) {
                MainActivity.js("window.__nt&&__nt.onError('No s\\'ha pogut iniciar el motor de veu del mòbil')");
                return;
            }
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            tts.setOnUtteranceProgressListener(listener);
            applyVoice();
            MainActivity.js("window.__nt&&__nt.onReady()");
            if (pending != null) {
                Runnable r = pending;
                pending = null;
                r.run();
            }
        });
    }

    private int[] parse(String id) {
        if (id == null) return null;
        int c = id.indexOf(':');
        if (c < 0) return null;
        try {
            return new int[]{Integer.parseInt(id.substring(0, c)), Integer.parseInt(id.substring(c + 1))};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private final UtteranceProgressListener listener = new UtteranceProgressListener() {
        @Override
        public void onStart(String id) {
            h.post(() -> {
                int[] g = parse(id);
                if (g == null || g[0] != gen) return;
                if (stopAt >= 0 && g[1] >= stopAt) {
                    stopAt = -1;
                    idx = g[1];
                    pause();
                    notifyIdx();
                    MainActivity.js("window.__nt&&__nt.onSleep()");
                    return;
                }
                idx = g[1];
                errors = 0;
                notifyIdx();
            });
        }

        @Override
        public void onDone(String id) {
            h.post(() -> {
                int[] g = parse(id);
                if (g == null || g[0] != gen || !playing) return;
                finished(g[1]);
            });
        }

        @Override
        @Deprecated
        public void onError(String id) {
            onError(id, -1);
        }

        @Override
        public void onError(String id, int code) {
            h.post(() -> {
                int[] g = parse(id);
                if (g == null || g[0] != gen || !playing) return;
                errors++;
                if (errors >= 3) {
                    pause();
                    MainActivity.js("window.__nt&&__nt.onError('La veu no respon (error " + code + "). Prova una altra veu.')");
                } else {
                    finished(g[1]);
                }
            });
        }

        @Override
        public void onRangeStart(String id, int start, int end, int frame) {
            h.post(() -> {
                int[] g = parse(id);
                if (g == null || g[0] != gen) return;
                MainActivity.js("window.__nt&&__nt.onWord('" + bookId + "'," + g[1] + "," + start + ")");
            });
        }
    };

    private void finished(int k) {
        if (k >= texts.size() - 1) {
            playing = false;
            idx = Math.max(0, texts.size() - 1);
            lockOff();
            TtsService.refresh(ctx);
            MainActivity.js("window.__nt&&__nt.onEnd()");
            return;
        }
        int next = k + AHEAD + 1;
        if (next < texts.size()) speak(next, TextToSpeech.QUEUE_ADD);
    }

    private void speak(int k, int mode) {
        Bundle b = new Bundle();
        b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
        tts.speak(texts.get(k), mode, b, gen + ":" + k);
    }

    // ---------- ordres ----------

    void load(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String id = o.optString("id", "");
            JSONArray a = o.getJSONArray("texts");
            if (playing) pause();
            texts.clear();
            for (int i = 0; i < a.length(); i++) texts.add(a.getString(i));
            if (!id.equals(bookId)) idx = 0;
            bookId = id.replaceAll("[^A-Za-z0-9_-]", "");
            title = o.optString("title", "Llegeix-me");
            author = o.optString("author", "");
            stopAt = -1;
            save();
        } catch (Exception e) {
            MainActivity.js("window.__nt&&__nt.onError('No s\\'ha pogut carregar el llibre')");
        }
    }

    void play(int i) {
        if (!ready) {
            final int want = i;
            pending = () -> play(want);
            return;
        }
        if (texts.isEmpty()) return;
        if (i < 0) i = 0;
        if (i >= texts.size()) i = texts.size() - 1;
        gen++;
        idx = i;
        playing = true;
        errors = 0;
        requestFocus();
        applyVoice();
        tts.setSpeechRate(rate);
        tts.stop();
        int last = Math.min(i + AHEAD, texts.size() - 1);
        for (int k = i; k <= last; k++) speak(k, k == i ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD);
        lockOn();
        TtsService.start(ctx);
        notifyIdx();
        MainActivity.js("window.__nt&&__nt.onState(true)");
    }

    void resume() {
        if (!texts.isEmpty()) play(idx);
    }

    void pause() {
        gen++;
        playing = false;
        resumeOnGain = false;
        if (tts != null) tts.stop();
        lockOff();
        save();
        TtsService.refresh(ctx);
        MainActivity.js("window.__nt&&__nt.onState(false)");
    }

    void toggle() {
        if (playing) pause();
        else resume();
    }

    void skip(int n) {
        if (texts.isEmpty()) return;
        int i = Math.max(0, Math.min(texts.size() - 1, idx + n));
        if (playing) play(i);
        else {
            idx = i;
            notifyIdx();
        }
    }

    void setRate(float r, boolean restart) {
        rate = Math.max(0.3f, Math.min(4f, r));
        if (ready) tts.setSpeechRate(rate);
        if (restart && playing) play(idx);
    }

    void setVoice(String name, boolean restart) {
        voice = name;
        applyVoice();
        if (restart && playing) play(idx);
    }

    void preview(String name, String text, float r) {
        if (!ready) return;
        if (playing) pause();
        gen++;
        Voice v = findVoice(name);
        if (v != null) tts.setVoice(v);
        tts.setSpeechRate(r);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "preview");
    }

    void sleepMinutes(int m) {
        h.removeCallbacks(sleepTask);
        if (m > 0) h.postDelayed(sleepTask, m * 60_000L);
    }

    void stopAtIndex(int i) {
        stopAt = i;
    }

    // ---------- veus ----------

    private Voice findVoice(String name) {
        if (!ready || name == null) return null;
        try {
            Set<Voice> vs = tts.getVoices();
            if (vs == null) return null;
            for (Voice v : vs) if (name.equals(v.getName())) return v;
        } catch (Exception ignored) { }
        return null;
    }

    private void applyVoice() {
        Voice v = findVoice(voice);
        if (v != null) tts.setVoice(v);
    }

    String voicesJson() {
        JSONArray a = new JSONArray();
        if (!ready) return "[]";
        try {
            Set<Voice> vs = tts.getVoices();
            if (vs == null) return "[]";
            for (Voice v : vs) {
                Set<String> f = v.getFeatures();
                if (f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                JSONObject o = new JSONObject();
                o.put("name", v.getName());
                o.put("lang", v.getLocale().toLanguageTag());
                o.put("net", v.isNetworkConnectionRequired());
                o.put("q", v.getQuality());
                a.put(o);
            }
        } catch (Exception ignored) { }
        return a.toString();
    }

    String stateJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("id", bookId);
            o.put("idx", idx);
            o.put("playing", playing);
            o.put("n", texts.size());
            o.put("ready", ready);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    String current() {
        if (texts.isEmpty() || idx < 0 || idx >= texts.size()) return "";
        return texts.get(idx);
    }

    int percent() {
        return texts.size() > 1 ? Math.round(100f * idx / (texts.size() - 1)) : 0;
    }

    // ---------- avisos a la web ----------

    private long lastSave = 0;

    private void notifyIdx() {
        MainActivity.js("window.__nt&&__nt.onIdx('" + bookId + "'," + idx + ")");
        TtsService.refresh(ctx);
        long now = System.currentTimeMillis();
        if (now - lastSave > 4000) {
            lastSave = now;
            save();
        }
    }

    private void save() {
        prefs.edit().putString("book", bookId).putInt("idx", idx).apply();
    }

    // ---------- àudio i energia ----------

    private final AudioManager.OnAudioFocusChangeListener focus = change -> h.post(() -> {
        if (change == AudioManager.AUDIOFOCUS_LOSS) {
            if (playing) pause();
        } else if (change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (playing) {
                pause();
                resumeOnGain = true;
            }
        } else if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnGain) {
                resumeOnGain = false;
                resume();
            }
        }
    });

    private void requestFocus() {
        if (am == null) return;
        if (focusReq == null) {
            focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build())
                    .setOnAudioFocusChangeListener(focus, h)
                    .setWillPauseWhenDucked(true)
                    .build();
        }
        am.requestAudioFocus(focusReq);
    }

    private void lockOn() {
        try {
            if (wl == null) {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Llegeixme:lectura");
                wl.setReferenceCounted(false);
            }
            wl.acquire(6 * 60 * 60 * 1000L);
        } catch (Exception ignored) { }
    }

    private void lockOff() {
        try {
            if (wl != null && wl.isHeld()) wl.release();
        } catch (Exception ignored) { }
    }
}
