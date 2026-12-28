package my.gallery;
import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.MediaStore;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

public class Server extends Service {
  ServerSocket socket; PowerManager.WakeLock wake; WifiManager.WifiLock wifi;
  ExecutorService pool = Executors.newFixedThreadPool(6);
  public IBinder onBind(Intent i) { return null; }

  public void onCreate() {
    Notification.Builder n = new Notification.Builder(this);
    if (Build.VERSION.SDK_INT >= 26) {
      getSystemService(NotificationManager.class).createNotificationChannel(
          new NotificationChannel("g", "Sharing", NotificationManager.IMPORTANCE_LOW));
      n.setChannelId("g");
    }
    startForeground(1, n.setContentTitle("My Gallery is sharing")
        .setSmallIcon(android.R.drawable.ic_menu_gallery).build());
    wake = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(1, "g:cpu");
    wake.acquire();
    wifi = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).createWifiLock(3, "g:wifi");
    wifi.acquire();
    new Thread(() -> {
      try {
        socket = new ServerSocket(8080);
        while (true) { Socket s = socket.accept(); pool.execute(() -> serve(s)); }
      } catch (IOException ignored) { }
    }).start();
  }
  public int onStartCommand(Intent i, int f, int id) { return START_STICKY; }
  public void onDestroy() {
    try { socket.close(); } catch (Exception ignored) { }
    wake.release(); wifi.release();
  }

  void serve(Socket s) {
    try (Socket c = s) {
      c.setSoTimeout(15000);
      InputStream in = new BufferedInputStream(c.getInputStream());
      OutputStream out = c.getOutputStream();
      String first = line(in), line, cookie = "", range = "";
      long length = 0;
      while ((line = line(in)) != null && !line.isEmpty()) {
        String low = line.toLowerCase();
        if (low.startsWith("cookie:")) cookie = line.substring(7).trim();
        if (low.startsWith("content-length:")) length = Long.parseLong(line.substring(15).trim());
        if (low.startsWith("range: bytes=")) range = line.substring(13).trim();
      }
      String key = "; k=" + getSharedPreferences("s", 0).getString("pass", "") + ";";
      if (first == null) return;
      if (!("; " + cookie + ";").contains(key)) { head(out, "401 No", "text/plain", 0, ""); return; }
      Uri u = Uri.parse(first.split(" ")[1]);
      if (u.getPath().equals("/")) { list(out, u.getQueryParameter("p"), u.getQueryParameter("a")); return; }
      boolean post = first.startsWith("POST ");
      if (post && u.getPath().equals("/up")) { upload(in, out, u.getQueryParameter("n"), length); return; }
      long id = Long.parseLong(u.getQueryParameter("i"));
      boolean video = "1".equals(u.getQueryParameter("v"));
      if (post && u.getPath().equals("/del")) { bin(out, id, video); return; }
      if (u.getPath().equals("/view")) {
        String q = "?i=" + id + "&v=" + (video ? 1 : 0);
        page(out, "<header><a href=# onclick='history.back()'>‹ Back</a></header><nav><a href=# onclick=\"app.share('" + q + "')\">Share</a><a href='/file" + q + "&d=1'>Save</a><a href=# class=red onclick='del()'>Delete</a></nav>"
            + (video ? "<video controls autoplay src='/file" : "<img class=full src='/file") + q + "'>" + (video ? "</video>" : "")
            + "<script>function del(){if(confirm('Move to recycle bin?'))fetch('/del" + q
            + "',{method:'POST'}).then(r=>r.ok?location.replace('/'):alert('Could not delete'))}</script>");
        return;
      }
      if (u.getPath().equals("/thumb")) {
        Bitmap b = video
            ? MediaStore.Video.Thumbnails.getThumbnail(getContentResolver(), id, 1, null)
            : MediaStore.Images.Thumbnails.getThumbnail(getContentResolver(), id, 1, null);
        ByteArrayOutputStream j = new ByteArrayOutputStream();
        if (b != null) b.compress(Bitmap.CompressFormat.JPEG, 70, j);
        head(out, "200 OK", "image/jpeg", j.size(), "");
        j.writeTo(out);
      } else send(out, id, video, range, "1".equals(u.getQueryParameter("d")));
    } catch (Exception ignored) { }
  }

  void head(OutputStream o, String status, String type, long len, String extra) throws IOException {
    o.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + len
        + "\r\nConnection: close\r\n" + extra + "\r\n").getBytes());
  }

  void list(OutputStream o, String page, String album) throws IOException {
    int from = page == null ? 0 : Integer.parseInt(page) * 60, count = 0;
    if (album == null) album = "";
    StringBuilder grid = new StringBuilder();
    java.util.TreeSet<String> albums = new java.util.TreeSet<>();
    try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"),
        new String[]{"_id", "media_type", "bucket_display_name"}, "media_type IN (1,3)", null, "date_added DESC")) {
      while (c.moveToNext()) {
        int v = c.getInt(1) == 3 ? 1 : 0;
        String b = c.getString(2);
        if (b != null) albums.add(b);
        if (!(album.isEmpty() || album.equals(":video") ? album.isEmpty() || v == 1 : album.equals(b))) continue;
        if (count >= from && count < from + 60) {
          String q = "?i=" + c.getLong(0) + "&v=" + v;
          grid.append("<a href='/view").append(q).append("'><img loading=lazy src='/thumb").append(q)
              .append("'>").append(v == 1 ? "<b>▶</b>" : "").append("</a>");
        }
        count++;
      }
    }
    StringBuilder h = new StringBuilder("<header><h1>Library</h1><label>＋<input type=file multiple hidden "
        + "accept='image/*,video/*' onchange='up(this.files)'></label></header><section>");
    chip(h, "", "All", album);
    chip(h, ":video", "Videos", album);
    for (String a : albums) chip(h, a, a, album);
    h.append("</section><div>").append(grid).append("</div><p>");
    String base = "<a href='/?a=" + Uri.encode(album) + "&p=";
    if (from > 0) h.append(base).append(from / 60 - 1).append("'>‹ Newer</a>");
    h.append("<span>").append(count).append(" items</span>");
    if (from + 60 < count) h.append(base).append(from / 60 + 1).append("'>Older ›</a>");
    h.append("</p><script>async function up(f){for(let i=0;i<f.length;i++){document.querySelector('h1').textContent=(i+1)+' of '+f.length;"
        + "let r=await fetch('/up?n='+encodeURIComponent(f[i].name),{method:'POST',body:f[i]}).catch(()=>0);"
        + "if(!r||!r.ok){alert('Upload failed');break}}location.reload()}</script>");
    page(o, h.toString());
  }

  void chip(StringBuilder h, String value, String name, String current) {
    h.append("<a").append(value.equals(current) ? " class=on" : "").append(" href='/?a=").append(Uri.encode(value).replace("'", "%27"))
        .append("'>").append(android.text.TextUtils.htmlEncode(name)).append("</a>");
  }

  void page(OutputStream o, String html) throws IOException {
    byte[] body = ("<!doctype html><meta name=viewport content='width=device-width'><style>"
        + ":root{color-scheme:light dark;--bg:#f2f2f7;--fg:#000;--glass:#ffffffa8}"
        + "@media(prefers-color-scheme:dark){:root{--bg:#000;--fg:#fff;--glass:#1c1c1ea8}}"
        + "body{margin:0;padding-bottom:80px;background:var(--bg);color:var(--fg);font:16px system-ui}"
        + "a,label{color:#0a84ff;text-decoration:none}"
        + "header,nav{display:flex;justify-content:space-between;align-items:center;padding:14px 20px;background:var(--glass);"
        + "backdrop-filter:blur(20px) saturate(180%);-webkit-backdrop-filter:blur(20px) saturate(180%)}"
        + "header{position:sticky;top:0;z-index:2}h1{margin:0;font-size:30px}label{font-size:28px}"
        + "nav{position:fixed;left:14px;right:14px;bottom:14px;border-radius:28px;border:1px solid #8884}"
        + "section{display:flex;gap:8px;overflow-x:auto;padding:10px 12px}section a{flex:none;padding:7px 14px;border-radius:20px;background:var(--glass)}"
        + "section a.on{background:#0a84ff;color:#fff}"
        + "div{display:grid;grid-template-columns:repeat(3,1fr);gap:2px}div a{position:relative;aspect-ratio:1;background:#8883}"
        + "div img{width:100%;height:100%;object-fit:cover}div b{position:absolute;left:8px;bottom:6px;color:#fff}"
        + "p{display:flex;justify-content:space-around;padding:10px}.full,video{width:100%;max-height:78vh;object-fit:contain}.red{color:#ff453a}</style>"
        + html).getBytes("UTF-8");
    head(o, "200 OK", "text/html; charset=utf-8", body.length, "");
    o.write(body);
  }

  String line(InputStream in) throws IOException {
    ByteArrayOutputStream b = new ByteArrayOutputStream();
    int c;
    while ((c = in.read()) != -1 && c != '\n' && b.size() < 8192) if (c != '\r') b.write(c);
    return c == -1 && b.size() == 0 ? null : b.toString("UTF-8");
  }

  String path(Uri u) {
    try (Cursor c = getContentResolver().query(u, new String[]{"_data"}, null, null, null)) {
      c.moveToFirst();
      return c.getString(0);
    }
  }

  void upload(InputStream in, OutputStream o, String name, long left) throws IOException {
    File dir = new File(Environment.getExternalStorageDirectory(), "DCIM/MyGallery");
    dir.mkdirs();
    File f = new File(dir, System.currentTimeMillis() + "_" + new File(name).getName());
    try (FileOutputStream w = new FileOutputStream(f)) {
      byte[] buf = new byte[65536]; int n;
      while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) { w.write(buf, 0, n); left -= n; }
    } finally {
      if (left > 0) f.delete();
    }
    if (left > 0) return;
    CountDownLatch done = new CountDownLatch(1);
    MediaScannerConnection.scanFile(this, new String[]{f.getPath()}, null, (p, u) -> done.countDown());
    try { done.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    head(o, "200 OK", "text/plain", 0, "");
  }

  void bin(OutputStream o, long id, boolean video) throws IOException {
    Uri u = ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    File f = new File(path(u));
    File dir = new File(Environment.getExternalStorageDirectory(), "DCIM/.MyGalleryBin");
    dir.mkdirs();
    boolean ok = f.renameTo(new File(dir, System.currentTimeMillis() + "_" + f.getName()));
    if (ok) getContentResolver().delete(u, null, null);
    head(o, ok ? "200 OK" : "500 Failed", "text/plain", 0, "");
  }

  void send(OutputStream o, long id, boolean video, String range, boolean save) throws IOException {
    Uri u = ContentUris.withAppendedId(video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        : MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
    String type = getContentResolver().getType(u);
    try (ParcelFileDescriptor f = getContentResolver().openFileDescriptor(u, "r");
         FileInputStream in = new FileInputStream(f.getFileDescriptor())) {
      long size = f.getStatSize(), start = 0, end = size - 1;
      if (!range.isEmpty()) {
        String[] r = range.split("-", -1);
        if (!r[0].isEmpty()) start = Long.parseLong(r[0]);
        if (!r[1].isEmpty()) end = Math.min(end, Long.parseLong(r[1]));
      }
      in.getChannel().position(start);
      long left = end - start + 1;
      head(o, range.isEmpty() ? "200 OK" : "206 Partial Content", type, left,
          "Accept-Ranges: bytes\r\n" + (save ? "Content-Disposition: attachment; filename=\"" + new File(path(u)).getName() + "\"\r\n" : "") + (range.isEmpty() ? "" : "Content-Range: bytes " + start + "-" + end + "/" + size + "\r\n"));
      byte[] buf = new byte[65536]; int n;
      while (left > 0 && (n = in.read(buf, 0, (int) Math.min(buf.length, left))) > 0) { o.write(buf, 0, n); left -= n; }
    }
  }
}
