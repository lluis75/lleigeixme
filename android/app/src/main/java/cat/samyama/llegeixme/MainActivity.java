package cat.samyama.llegeixme;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    static final String HOST = "app.llegeixme.cat";
    static final String BASE = "https://" + HOST + "/";
    private static final int REQ_FILE = 42, REQ_CAM = 43, REQ_DICT = 44;
    final java.util.Map<String, String[]> fetched = new java.util.concurrent.ConcurrentHashMap<>();

    static MainActivity live;
    WebView web;
    private ValueCallback<Uri[]> fileCb;
    private Uri camUri;
    final List<Uri> shared = new ArrayList<>();
    final List<String[]> sharedInfo = new ArrayList<>();

    /** Executa codi a la pàgina si l'app està oberta. */
    static void js(String code) {
        MainActivity a = live;
        if (a == null || a.web == null) return;
        WebView w = a.web;
        w.post(() -> {
            try { w.evaluateJavascript(code, null); } catch (Exception ignored) { }
        });
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        live = this;
        Lector.get(this); // engega el motor de veu de seguida

        web = new WebView(this);
        web.setBackgroundColor(0xFF131418);
        setContentView(web);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setTextZoom(100);
        s.setUserAgentString(s.getUserAgentString() + " LlegeixmeAndroid/1.4");

        web.addJavascriptInterface(new Bridge(this), "AndroidTTS");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!HOST.equals(u.getHost())) return null;
                String path = u.getPath();
                if (path == null || path.equals("/") || path.isEmpty()) path = "/index.html";
                if (path.startsWith("/__shared/")) {
                    try {
                        int i = Integer.parseInt(path.substring(10));
                        Uri su = shared.get(i);
                        InputStream in = getContentResolver().openInputStream(su);
                        String mt = sharedInfo.get(i)[1];
                        return new WebResourceResponse(mt.isEmpty() ? "application/octet-stream" : mt, null, in);
                    } catch (Exception e) {
                        return notFound();
                    }
                }
                if (path.startsWith("/__fetch/")) {
                    try {
                        String[] f = fetched.get(path.substring(9));
                        if (f == null) return notFound();
                        String mt = f[1].split(";")[0].trim();
                        return new WebResourceResponse(mt.isEmpty() ? "application/octet-stream" : mt, null, new java.io.FileInputStream(f[0]));
                    } catch (Exception e) {
                        return notFound();
                    }
                }
                try {
                    InputStream in = getAssets().open("www" + path);
                    return new WebResourceResponse(mime(path), "UTF-8", in);
                } catch (IOException e) {
                    return notFound();
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (HOST.equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (fileCb != null) fileCb.onReceiveValue(null);
                fileCb = cb;
                String[] types = p.getAcceptTypes();
                boolean images = false;
                List<String> mimes = new ArrayList<>();
                if (types != null) for (String t : types) {
                    for (String x : t.split(",")) {
                        x = x.trim();
                        if (x.contains("/")) mimes.add(x);
                        if (x.startsWith("image/")) images = true;
                    }
                }
                if (p.isCaptureEnabled() && images && Build.VERSION.SDK_INT >= 29) {
                    try {
                        ContentValues cv = new ContentValues();
                        cv.put(MediaStore.Images.Media.DISPLAY_NAME, "llegeixme_" + System.currentTimeMillis() + ".jpg");
                        cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                        camUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                        Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        cam.putExtra(MediaStore.EXTRA_OUTPUT, camUri);
                        startActivityForResult(cam, REQ_CAM);
                        return true;
                    } catch (Exception ignored) {
                        camUri = null;
                    }
                }
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                if (!mimes.isEmpty()) i.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[0]));
                if (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(i, "Tria un arxiu"), REQ_FILE);
                } catch (Exception e) {
                    fileCb = null;
                    return false;
                }
                return true;
            }
        });

        handleIntent(getIntent());
        web.loadUrl(BASE + "index.html");

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
        }
    }

    private WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", null,
                new java.io.ByteArrayInputStream(new byte[0]));
    }

    private static String mime(String p) {
        String l = p.toLowerCase();
        if (l.endsWith(".html")) return "text/html";
        if (l.endsWith(".js")) return "application/javascript";
        if (l.endsWith(".css")) return "text/css";
        if (l.endsWith(".json") || l.endsWith(".webmanifest")) return "application/json";
        if (l.endsWith(".svg")) return "image/svg+xml";
        if (l.endsWith(".png")) return "image/png";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg")) return "image/jpeg";
        return "application/octet-stream";
    }

    void startDictation(String lang) {
        try {
            Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            if (lang != null && !lang.isEmpty()) i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, lang);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Parla ara");
            startActivityForResult(i, REQ_DICT);
        } catch (Exception e) {
            js("window.__nt&&__nt.onDictateErr('Aquest mòbil no té el dictat de Google')");
        }
    }

    @Override
    protected void onActivityResult(int req, int code, Intent data) {
        super.onActivityResult(req, code, data);
        if (req == REQ_DICT) {
            if (code == RESULT_OK && data != null) {
                java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty()) js("window.__nt&&__nt.onDictate(" + JSONObject.quote(r.get(0)) + ")");
            }
            return;
        }
        if (fileCb == null) return;
        Uri[] res = null;
        if (req == REQ_CAM) {
            if (code == RESULT_OK && camUri != null) res = new Uri[]{camUri};
            else if (camUri != null) {
                try { getContentResolver().delete(camUri, null, null); } catch (Exception ignored) { }
            }
            camUri = null;
        } else if (req == REQ_FILE && code == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int n = data.getClipData().getItemCount();
                res = new Uri[n];
                for (int k = 0; k < n; k++) res[k] = data.getClipData().getItemAt(k).getUri();
            } else if (data.getData() != null) {
                res = new Uri[]{data.getData()};
            }
        }
        fileCb.onReceiveValue(res);
        fileCb = null;
    }

    // ---------- arxius compartits i "Obre amb" ----------

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (handleIntent(intent)) js("window.__nt&&__nt.shared()");
    }

    @SuppressWarnings("deprecation")
    private boolean handleIntent(Intent i) {
        if (i == null || i.getAction() == null) return false;
        String a = i.getAction();
        List<Uri> got = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(a)) {
            Parcelable p = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (p instanceof Uri) got.add((Uri) p);
            else {
                CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (t != null && t.length() > 0) {
                    try {
                        String subj = i.getStringExtra(Intent.EXTRA_SUBJECT);
                        File f = new File(getCacheDir(), "text-" + System.currentTimeMillis() + ".txt");
                        try (FileOutputStream o = new FileOutputStream(f)) {
                            o.write(t.toString().getBytes(StandardCharsets.UTF_8));
                        }
                        shared.add(Uri.fromFile(f));
                        sharedInfo.add(new String[]{(subj != null && !subj.isEmpty() ? subj : "Text compartit") + ".txt", "text/plain"});
                        return true;
                    } catch (IOException ignored) { }
                }
            }
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Parcelable> ps = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (ps != null) for (Parcelable p : ps) if (p instanceof Uri) got.add((Uri) p);
        } else if (Intent.ACTION_VIEW.equals(a) && i.getData() != null) {
            got.add(i.getData());
        }
        for (Uri u : got) {
            shared.add(u);
            sharedInfo.add(new String[]{displayName(u), type(u)});
        }
        i.setAction(null);
        return !got.isEmpty();
    }

    private String type(Uri u) {
        try {
            String t = getContentResolver().getType(u);
            return t == null ? "" : t;
        } catch (Exception e) {
            return "";
        }
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null) return n;
            }
        } catch (Exception ignored) { }
        String last = u.getLastPathSegment();
        return last != null ? last : "document";
    }

    String sharedJson() {
        JSONArray a = new JSONArray();
        try {
            for (int k = 0; k < shared.size(); k++) {
                if (sharedInfo.get(k) == null) continue;
                JSONObject o = new JSONObject();
                o.put("i", k);
                o.put("name", sharedInfo.get(k)[0]);
                o.put("type", sharedInfo.get(k)[1]);
                a.put(o);
            }
        } catch (Exception ignored) { }
        return a.toString();
    }

    void clearShared() {
        for (int k = 0; k < sharedInfo.size(); k++) sharedInfo.set(k, null);
    }

    // ---------- navegació ----------

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else moveTaskToBack(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        live = this;
        js("window.__nt&&__nt.sync&&__nt.sync()");
    }

    @Override
    protected void onDestroy() {
        if (live == this) live = null;
        super.onDestroy();
    }
}
