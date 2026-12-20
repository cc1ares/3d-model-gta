package com.xkisaport.maker;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.*;
import android.widget.Toast;
import androidx.webkit.WebViewAssetLoader;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;

public class MainActivity extends Activity {
  static final int REQ_TREE = 11, REQ_FILE = 12;
  WebView w;
  SharedPreferences sp;
  Uri tree;
  ValueCallback<Uri[]> fcb;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    sp = getSharedPreferences("x", 0);
    String t = sp.getString("tree", null);
    if (t != null) tree = Uri.parse(t);
    w = new WebView(this);
    setContentView(w);
    WebSettings s = w.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    final WebViewAssetLoader l = new WebViewAssetLoader.Builder()
      .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
    w.setWebViewClient(new WebViewClient() {
      @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
        return l.shouldInterceptRequest(r.getUrl());
      }
    });
    w.setWebChromeClient(new WebChromeClient() {
      @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
        if (fcb != null) fcb.onReceiveValue(null);
        fcb = cb;
        try { startActivityForResult(p.createIntent(), REQ_FILE); }
        catch (Exception e) { fcb = null; return false; }
        return true;
      }
    });
    w.addJavascriptInterface(this, "Android");
    w.loadUrl("https://appassets.androidplatform.net/assets/karakter.html");
  }

  @Override public void onBackPressed() {
    if (w.canGoBack()) w.goBack(); else super.onBackPressed();
  }

  @Override protected void onActivityResult(int rq, int rs, Intent d) {
    super.onActivityResult(rq, rs, d);
    if (rq == REQ_TREE) {
      if (rs == RESULT_OK && d != null && d.getData() != null) {
        tree = d.getData();
        getContentResolver().takePersistableUriPermission(tree,
          Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        sp.edit().putString("tree", tree.toString()).apply();
        w.evaluateJavascript("window.onFolder&&window.onFolder()", null);
      }
    } else if (rq == REQ_FILE) {
      if (fcb != null) {
        fcb.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(rs, d));
        fcb = null;
      }
    }
  }

  String treeId() { return DocumentsContract.getTreeDocumentId(tree); }
  Uri docUri(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }

  String child(String pid, String name) {
    Uri cu = DocumentsContract.buildChildDocumentsUriUsingTree(tree, pid);
    try (Cursor c = getContentResolver().query(cu, new String[]{
        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
        DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
      while (c != null && c.moveToNext())
        if (c.getString(1).equalsIgnoreCase(name)) return c.getString(0);
    }
    return null;
  }

  String resolve(String rel) {
    String id = treeId();
    if (rel == null) return id;
    for (String p : rel.split("/")) {
      if (p.isEmpty()) continue;
      id = child(id, p);
      if (id == null) return null;
    }
    return id;
  }

  @JavascriptInterface public void pickFolder() {
    runOnUiThread(() -> {
      Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
      i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
      startActivityForResult(i, REQ_TREE);
    });
  }

  @JavascriptInterface public boolean hasFolder() {
    if (tree == null) return false;
    for (UriPermission p : getContentResolver().getPersistedUriPermissions())
      if (p.getUri().equals(tree) && p.isWritePermission()) return true;
    return false;
  }

  @JavascriptInterface public String list(String rel) {
    try {
      String id = resolve(rel);
      if (id == null) return "[]";
      JSONArray a = new JSONArray();
      Uri cu = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
      try (Cursor c = getContentResolver().query(cu, new String[]{
          DocumentsContract.Document.COLUMN_DISPLAY_NAME,
          DocumentsContract.Document.COLUMN_MIME_TYPE,
          DocumentsContract.Document.COLUMN_SIZE}, null, null, null)) {
        while (c != null && c.moveToNext()) {
          JSONObject o = new JSONObject();
          o.put("n", c.getString(0));
          o.put("d", DocumentsContract.Document.MIME_TYPE_DIR.equals(c.getString(1)));
          o.put("s", c.getLong(2));
          a.put(o);
        }
      }
      return a.toString();
    } catch (Exception e) { return "ERR:" + e; }
  }

  @JavascriptInterface public String readRange(String rel, double off, double len) {
    try {
      String id = resolve(rel);
      if (id == null) return "ERR:file tidak ditemukan";
      try (FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(
          getContentResolver().openFileDescriptor(docUri(id), "r"))) {
        FileChannel ch = in.getChannel();
        ch.position((long) off);
        ByteBuffer bb = ByteBuffer.allocate((int) len);
        while (bb.hasRemaining()) { if (ch.read(bb) < 0) break; }
        return Base64.encodeToString(bb.array(), 0, bb.position(), Base64.NO_WRAP);
      }
    } catch (Exception e) { return "ERR:" + e; }
  }

  @JavascriptInterface public String writeRange(String rel, double off, String b64) {
    try {
      String id = resolve(rel);
      if (id == null) return "ERR:file tidak ditemukan";
      try (FileOutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(
          getContentResolver().openFileDescriptor(docUri(id), "rw"))) {
        FileChannel ch = out.getChannel();
        ch.position((long) off);
        ByteBuffer bb = ByteBuffer.wrap(Base64.decode(b64, Base64.DEFAULT));
        while (bb.hasRemaining()) ch.write(bb);
      }
      return "OK";
    } catch (Exception e) { return "ERR:" + e; }
  }

  @JavascriptInterface public void save(String name, String b64) {
    try {
      ContentValues v = new ContentValues();
      v.put(MediaStore.Downloads.DISPLAY_NAME, name);
      v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/XkiSaport");
      Uri u = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
      OutputStream o = getContentResolver().openOutputStream(u);
      o.write(Base64.decode(b64, Base64.DEFAULT));
      o.close();
      runOnUiThread(() -> Toast.makeText(this, "Tersimpan: Download/XkiSaport/" + name, Toast.LENGTH_LONG).show());
    } catch (Exception e) {
      final String m = String.valueOf(e);
      runOnUiThread(() -> Toast.makeText(this, "Gagal: " + m, Toast.LENGTH_LONG).show());
    }
  }
}
