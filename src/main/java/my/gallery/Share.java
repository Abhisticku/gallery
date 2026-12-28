package my.gallery;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.webkit.MimeTypeMap;
import java.io.*;

public class Share extends ContentProvider {
  File file(Uri u) { return new File(getContext().getCacheDir(), u.getLastPathSegment()); }
  public boolean onCreate() { return true; }
  public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
    return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
  }
  public String getType(Uri u) {
    String n = u.getLastPathSegment();
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(n.substring(n.lastIndexOf('.') + 1));
  }
  public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
    MatrixCursor c = new MatrixCursor(new String[]{"_display_name", "_size"});
    c.addRow(new Object[]{u.getLastPathSegment(), file(u).length()});
    return c;
  }
  public Uri insert(Uri u, ContentValues v) { return null; }
  public int delete(Uri u, String s, String[] a) { return 0; }
  public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
