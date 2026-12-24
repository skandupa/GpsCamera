package com.serarabaskoro.gpscamera;

import android.Manifest;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.*;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Iterator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String CLIENT_ID = "173059519410-ppgi8qipsshrb60a0d44lbghuv038me7.apps.googleusercontent.com";
    private static final String BASE = "https://gps.serarabaskoro.co.id/";
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private WebView web;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        setContentView(web);
        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setGeolocationEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUserAgentString(s.getUserAgentString() + " GpsCameraPro/1.0");
        prefs = getSharedPreferences("gps", MODE_PRIVATE);
        web.addJavascriptInterface(this, "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("appassets.androidplatform.net".equals(u.getHost())) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest r) { r.grant(r.getResources()); }
            @Override public void onGeolocationPermissionsShowPrompt(String o, GeolocationPermissions.Callback c) {
                c.invoke(o, true, false);
            }
        });
        requestPermissions(new String[]{Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.RECORD_AUDIO}, 1);
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] g) {
        web.loadUrl("https://appassets.androidplatform.net/assets/index.html");
    }

    @JavascriptInterface public void saveVideo(String data, String meta) {
        try {
            byte[] mp4 = Base64.decode(data, Base64.DEFAULT);
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, "GPS_VID_" + System.currentTimeMillis() + ".webm");
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/webm");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/GPSCameraPro");
            Uri u = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(mp4); }
            toast("Video tersimpan");
        } catch (Exception e) { toast("Gagal menyimpan video: " + e.getMessage()); }
    }

    @JavascriptInterface public void save(String data, String meta) {
        try {
            byte[] jpg = Base64.decode(data, Base64.DEFAULT);
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "GPS_CAM_" + System.currentTimeMillis() + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/GPSCameraPro");
            Uri u = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(jpg); }
            toast("Foto tersimpan");
            if (!syncOn() || user().isEmpty()) return;
            if (meta.isEmpty()) { toast("Tidak disinkronkan: lokasi belum ada"); return; }
            String name = "GPS_CAM_" + System.currentTimeMillis();
            JSONObject m = new JSONObject(meta).put("username", prefs.getString("username", ""));
            Bitmap b = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            float f = Math.min(1f, 1600f / Math.max(b.getWidth(), b.getHeight()));
            b = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * f), Math.round(b.getHeight() * f), true);
            try (OutputStream o = new FileOutputStream(new File(pending(), name + ".jpg"))) {
                b.compress(Bitmap.CompressFormat.JPEG, 85, o);
            }
            Files.write(new File(pending(), name + ".json").toPath(), m.toString().getBytes(StandardCharsets.UTF_8));
            flush();
        } catch (Exception e) { toast("Gagal menyimpan: " + e.getMessage()); }
    }

    private File pending() { File d = new File(getFilesDir(), "pending"); d.mkdirs(); return d; }
    private void toast(String m) { runOnUiThread(() -> Toast.makeText(this, m, Toast.LENGTH_SHORT).show()); }
    private void refresh() { runOnUiThread(() -> web.evaluateJavascript("window.onAuth&&onAuth()", null)); }

    @JavascriptInterface public String user() {
        return prefs.getString("token", "").isEmpty() ? "" : prefs.getString("username", "");
    }
    @JavascriptInterface public boolean syncOn() { return prefs.getBoolean("sync", true); }
    @JavascriptInterface public void toggleSync() { prefs.edit().putBoolean("sync", !syncOn()).commit(); flush(); }
    @JavascriptInterface public void logout() { prefs.edit().remove("token").commit(); refresh(); }

    @JavascriptInterface public void login(String username, String password) {
        try { auth(new JSONObject().put("action", "login").put("username", username).put("password", password)); }
        catch (Exception e) { toast("Login gagal"); }
    }

    @JavascriptInterface public void google() {
        runOnUiThread(() -> CredentialManager.create(this).getCredentialAsync(this,
            new GetCredentialRequest.Builder().addCredentialOption(new GetSignInWithGoogleOption.Builder(CLIENT_ID).build()).build(),
            null, getMainExecutor(), new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                @Override public void onResult(GetCredentialResponse r) {
                    try {
                        String t = GoogleIdTokenCredential.createFrom(r.getCredential().getData()).getIdToken();
                        auth(new JSONObject().put("action", "google_login").put("id_token", t));
                    } catch (Exception e) { toast("Login Google gagal"); }
                }
                @Override public void onError(GetCredentialException e) { toast("Login Google gagal: " + e.getMessage()); }
            }));
    }

    private void auth(JSONObject body) {
        io.execute(() -> {
            try {
                HttpURLConnection c = open("api_auth.php", "application/json");
                try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
                InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                JSONObject j = new JSONObject(out.toString("UTF-8"));
                JSONObject u = j.optJSONObject("user");
                if (!"success".equals(j.optString("status")) || u == null) { toast(j.optString("message", "Login gagal")); return; }
                prefs.edit().putString("username", u.optString("username"))
                    .putString("name", u.optString("fullname")).putString("token", u.optString("token")).commit();
                toast("Selamat datang, " + u.optString("fullname"));
                refresh();
                flush();
            } catch (Exception e) { toast("Tidak dapat terhubung ke server"); }
        });
    }

    private HttpURLConnection open(String path, String type) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + path).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", type);
        return c;
    }

    private void flush() {
        io.execute(() -> {
            if (!syncOn() || user().isEmpty()) return;
            File[] list = pending().listFiles((d, n) -> n.endsWith(".json"));
            if (list == null) return;
            for (File meta : list) {
                File photo = new File(pending(), meta.getName().replace(".json", ".jpg"));
                try {
                    JSONObject m = new JSONObject(new String(Files.readAllBytes(meta.toPath()), StandardCharsets.UTF_8));
                    if (!user().equals(m.optString("username"))) continue;
                    m.put("token", prefs.getString("token", ""));
                    int code = send(m, photo);
                    if (code == 401 || code == 403) { toast("Sync ditolak: silakan login lagi"); logout(); return; }
                    if (code < 200 || code > 299) { toast("Sync tertunda (kode " + code + ")"); return; }
                    photo.delete();
                    meta.delete();
                    toast("Foto tersinkron ke website");
                } catch (Exception e) { return; }
            }
        });
    }

    private int send(JSONObject m, File photo) throws Exception {
        String b = "gps" + System.currentTimeMillis();
        HttpURLConnection c = open("upload.php", "multipart/form-data; boundary=" + b);
        try (OutputStream o = c.getOutputStream()) {
            for (Iterator<String> it = m.keys(); it.hasNext(); ) {
                String k = it.next();
                write(o, "--" + b + "\r\nContent-Disposition: form-data; name=\"" + k + "\"\r\n\r\n" + m.getString(k) + "\r\n");
            }
            write(o, "--" + b + "\r\nContent-Disposition: form-data; name=\"photo\"; filename=\"" + photo.getName() + "\"\r\nContent-Type: image/jpeg\r\n\r\n");
            Files.copy(photo.toPath(), o);
            write(o, "\r\n--" + b + "--\r\n");
        }
        int code = c.getResponseCode();
        c.disconnect();
        return code;
    }

    private void write(OutputStream o, String s) throws IOException { o.write(s.getBytes(StandardCharsets.UTF_8)); }

    @Override protected void onResume() { super.onResume(); flush(); }
}
