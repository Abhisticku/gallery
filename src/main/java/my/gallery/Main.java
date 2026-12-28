package my.gallery;
import android.app.Activity;
import android.content.*;
import android.os.*;
import android.webkit.*;
import android.widget.*;

public class Main extends Activity {
  SharedPreferences p; WebView web; EditText addr, pass;
  public void onCreate(Bundle b) {
    super.onCreate(b);
    p = getSharedPreferences("s", 0);
    requestPermissions(new String[]{"android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE"}, 1);
    if (!p.contains("addr")) { setup(); return; }
    android.app.KeyguardManager k = getSystemService(android.app.KeyguardManager.class);
    if (k.isDeviceSecure()) startActivityForResult(k.createConfirmDeviceCredentialIntent("My Gallery", "Unlock"), 2);
    else open();
  }
  ValueCallback<android.net.Uri[]> picker;
  protected void onActivityResult(int code, int result, Intent d) {
    if (code == 2) { if (result == RESULT_OK) open(); else finish(); return; }
    if (picker == null) return;
    android.net.Uri[] u = null;
    if (result == RESULT_OK && d != null) {
      ClipData c = d.getClipData();
      if (c != null) { u = new android.net.Uri[c.getItemCount()]; for (int i = 0; i < u.length; i++) u[i] = c.getItemAt(i).getUri(); }
      else if (d.getData() != null) u = new android.net.Uri[]{d.getData()};
    }
    picker.onReceiveValue(u); picker = null;
  }
  void setup() {
    web = null;
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    l.setPadding(56, 160, 56, 48);
    l.setBackground(new android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{0xff1c2340, 0xff05060a}));
    pass = field(l, "Password (8+ letters or numbers)", p.getString("pass", ""));
    button(l, "This is my old phone: start sharing", () -> {
      if (!save()) return;
      p.edit().remove("addr").apply();
      Intent i = new Intent(this, Server.class);
      if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
      toast("Sharing started. Keep this phone charging.");
    });
    addr = field(l, "Old phone's Tailscale IP", p.getString("addr", ""));
    button(l, "This is my main phone: open gallery", () -> {
      String a = addr.getText().toString().trim();
      if (!save() || a.isEmpty()) return;
      p.edit().putString("addr", a).apply();
      open();
    });
    setContentView(l);
  }
  boolean save() {
    String s = pass.getText().toString();
    if (!s.matches("[A-Za-z0-9]{8,}")) { toast("Use 8+ letters or numbers"); return false; }
    p.edit().putString("pass", s).apply();
    return true;
  }
  EditText field(LinearLayout l, String hint, String v) {
    EditText e = new EditText(this); e.setHint(hint); e.setText(v); e.setSingleLine(); l.addView(e); return e;
  }
  void button(LinearLayout l, String t, Runnable r) {
    Button x = new Button(this); x.setText(t); x.setAllCaps(false); x.setTextColor(-1); x.setOnClickListener(v -> r.run());
    android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
    g.setColor(0x33ffffff); g.setCornerRadius(48); g.setStroke(2, 0x44ffffff); x.setBackground(g);
    LinearLayout.LayoutParams m = new LinearLayout.LayoutParams(-1, -2); m.setMargins(0, 24, 0, 48); l.addView(x, m);
  }
  void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
  void open() {
    String url = "http://" + p.getString("addr", "") + ":8080/";
    CookieManager.getInstance().setCookie(url, "k=" + p.getString("pass", ""));
    web = new WebView(this);
    web.setWebViewClient(new WebViewClient() {
      public void onReceivedError(WebView v, WebResourceRequest q, WebResourceError e) {
        if (q.isForMainFrame()) { toast("Can't reach old phone. Check Tailscale on both."); setup(); }
      }
      public void onReceivedHttpError(WebView v, WebResourceRequest q, WebResourceResponse r) {
        if (q.isForMainFrame()) { toast("Check the password"); setup(); }
      }
    });
    web.getSettings().setJavaScriptEnabled(true);
    web.setWebChromeClient(new WebChromeClient() {
      public boolean onShowFileChooser(WebView v, ValueCallback<android.net.Uri[]> cb, FileChooserParams f) {
        picker = cb;
        startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"})
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), 3);
        return true;
      }
    });
    web.setDownloadListener((link, agent, disposition, type, length) -> {
      android.app.DownloadManager.Request r = new android.app.DownloadManager.Request(android.net.Uri.parse(link));
      r.addRequestHeader("Cookie", "k=" + p.getString("pass", ""));
      r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(link, disposition, type));
      r.setNotificationVisibility(1);
      ((android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(r);
      toast("Saving to Downloads");
    });
    web.addJavascriptInterface(new Object() {
      @JavascriptInterface public void share(String q) { fetchAndShare(url + "file" + q); }
    }, "app");
    web.loadUrl(url);
    setContentView(web);
  }
  void fetchAndShare(String link) {
    runOnUiThread(() -> toast("Preparing to share..."));
    new Thread(() -> {
      try {
        java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(link).openConnection();
        c.setRequestProperty("Cookie", "k=" + p.getString("pass", ""));
        if (c.getResponseCode() != 200) throw new java.io.IOException();
        String type = c.getContentType();
        String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type);
        java.io.File[] old = getCacheDir().listFiles((d, n) -> n.startsWith("share_"));
        if (old != null) for (java.io.File f : old) if (System.currentTimeMillis() - f.lastModified() > 3600000) f.delete();
        java.io.File f = new java.io.File(getCacheDir(), "share_" + System.currentTimeMillis() + "." + ext);
        try (java.io.InputStream in = c.getInputStream(); java.io.OutputStream o = new java.io.FileOutputStream(f)) {
          byte[] b = new byte[65536]; int n;
          while ((n = in.read(b)) > 0) o.write(b, 0, n);
        }
        if (f.length() != c.getContentLengthLong()) throw new java.io.IOException();
        android.net.Uri u = android.net.Uri.parse("content://my.gallery.share/" + f.getName());
        Intent i = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, u)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri("", u));
        runOnUiThread(() -> startActivity(Intent.createChooser(i, "Share")));
      } catch (Exception e) {
        runOnUiThread(() -> toast("Could not share. Try again."));
      }
    }).start();
  }
  public void onBackPressed() {
    if (web != null && web.canGoBack()) web.goBack(); else super.onBackPressed();
  }
}
