package dev.snilend.weartg;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.net.*;
import java.security.*;
import java.util.*;
import org.json.*;

final class Release {
  static final String API = "https://api.github.com/repos/snilend/WearTG/releases?per_page=100";
  static final String BASE = "https://github.com/snilend/WearTG/releases/download/";
  static final int MAX = 100 * 1024 * 1024;
  final int code;
  final String version, notes;
  final long size;

  Release(int code, String version, String notes, long size) {
    this.code = code;
    this.version = version;
    this.notes = notes;
    this.size = size;
  }

  static Release newest(JSONArray feed, long installed, boolean beta) {
    Release best = null;
    for (int i = 0; i < feed.length(); i++) {
      JSONObject r = feed.optJSONObject(i);
      if (r == null || r.optBoolean("draft", true)) continue;
      String tag = r.optString("tag_name");
      boolean preview = r.optBoolean("prerelease", true);
      if (preview && !beta) continue;
      if (!tag.matches(
          "v[0-9]{1,6}\\.[0-9]{1,6}\\.[0-9]{1,6}" + (preview ? "-beta\\.[0-9]{1,6}" : "")))
        continue;
      JSONArray assets = r.optJSONArray("assets");
      if (assets == null) continue;
      boolean signature = false;
      long size = 0;
      int code = 0;
      for (int j = 0; j < assets.length(); j++) {
        JSONObject asset = assets.optJSONObject(j);
        if (asset == null || !"uploaded".equals(asset.optString("state"))) continue;
        String name = asset.optString("name");
        if (name.equals("WearTG.sig")) signature = true;
        if (name.matches("WearTG-[1-9][0-9]{0,8}\\.apk")) {
          code = Integer.parseInt(name.substring(7, name.length() - 4));
          size = asset.optLong("size");
        }
      }
      if (signature
          && size > 0
          && size <= MAX
          && code > installed
          && (best == null || code > best.code)) {
        String notes = r.optString("body", "").trim();
        best =
            new Release(
                code, tag.substring(1), notes.substring(0, Math.min(1200, notes.length())), size);
      }
    }
    return best;
  }

  String asset(String file) {
    return BASE + "v" + version + "/" + file;
  }

  String apk() {
    return "WearTG-" + code + ".apk";
  }

  static boolean allowed(URL url) {
    return url.getProtocol().equals("https")
        && url.getUserInfo() == null
        && (url.getPort() == -1 || url.getPort() == 443)
        && Arrays.asList(
                "api.github.com",
                "github.com",
                "release-assets.githubusercontent.com",
                "objects.githubusercontent.com")
            .contains(url.getHost());
  }

  static String text(String address, int max) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    fetch(address, bytes, max);
    return bytes.toString("UTF-8");
  }

  static void fetch(String address, OutputStream out, long limit) throws IOException {
    URL url = new URL(address);
    for (int hop = 0; hop < 5; hop++) {
      if (!allowed(url)) throw new IOException("Untrusted update host");
      HttpURLConnection connection = (HttpURLConnection) url.openConnection();
      try {
        connection.setInstanceFollowRedirects(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setUseCaches(false);
        connection.setRequestProperty("User-Agent", "WearTG-Updater");
        int status = connection.getResponseCode();
        if (status >= 300 && status < 400) {
          String location = connection.getHeaderField("Location");
          if (location == null) throw new IOException();
          url = new URL(url, location);
          continue;
        }
        if (status != 200 || connection.getContentLengthLong() > limit) throw new IOException();
        try (InputStream input = connection.getInputStream()) {
          byte[] buf = new byte[65536];
          for (int n; (n = input.read(buf)) != -1; ) {
            if (Thread.currentThread().isInterrupted() || (limit -= n) < 0) throw new IOException();
            out.write(buf, 0, n);
          }
        }
        return;
      } finally {
        connection.disconnect();
      }
    }
    throw new IOException("Too many redirects");
  }

  void verify(File file, PublicKey key, String proof) throws Exception {
    if (file.length() != size) throw new SecurityException();
    Signature verifier = Signature.getInstance("SHA256withRSA");
    verifier.initVerify(key);
    verifier.update(("WearTG\n" + code + "\n" + version + "\n").getBytes(UTF_8));
    try (InputStream in = new FileInputStream(file)) {
      byte[] buf = new byte[65536];
      for (int n; (n = in.read(buf)) != -1; ) verifier.update(buf, 0, n);
    }
    if (!verifier.verify(Base64.getDecoder().decode(proof.trim()))) throw new SecurityException();
  }
}
