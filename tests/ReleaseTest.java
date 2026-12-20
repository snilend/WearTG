package dev.snilend.weartg;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.*;
import java.util.Base64;
import org.json.*;

public final class ReleaseTest {
  static JSONObject entry(int code, String version, boolean beta) throws Exception {
    return new JSONObject()
        .put("tag_name", "v" + version)
        .put("prerelease", beta)
        .put("draft", false)
        .put(
            "assets",
            new JSONArray()
                .put(
                    new JSONObject()
                        .put("name", "WearTG-" + code + ".apk")
                        .put("state", "uploaded")
                        .put("size", 100))
                .put(new JSONObject().put("name", "WearTG.sig").put("state", "uploaded")));
  }

  static void rejects(Release r, File f, PublicKey key, String proof) throws Exception {
    try {
      r.verify(f, key, proof);
      throw new AssertionError("Invalid update accepted");
    } catch (SecurityException | SignatureException expected) {
    }
  }

  public static void main(String[] args) throws Exception {
    JSONArray list =
        new JSONArray()
            .put(entry(3, "0.3.0", false))
            .put(entry(4, "0.4.0-beta.1", true))
            .put(entry(9, "0.9.0", false).put("draft", true))
            .put(entry(6, "0.6.0-beta.1", false))
            .put(entry(7, "../x", false))
            .put(entry(10, "1.0.0", false).put("assets", new JSONArray()));
    assert Release.newest(list, 2, false).code == 3;
    assert Release.newest(list, 2, true).code == 4;
    assert Release.newest(list, 3, false) == null;
    assert Release.newest(list, 5, true) == null;
    assert Release.allowed(new URL(Release.API));
    assert !Release.allowed(new URL("http://github.com/x"));
    assert !Release.allowed(new URL("https://github.com.evil.example/a"));
    assert !Release.allowed(new URL("https://github.com@evil.example/a"));
    File f = new File(args[0]);
    PublicKey signer =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(new FileInputStream(args[1]))
            .getPublicKey();
    int code = Integer.parseInt(args[2]);
    Release actual = new Release(code, args[3], "", f.length());
    String proof = Files.readString(Path.of(args[4]));
    actual.verify(f, signer, proof);
    rejects(new Release(code + 1, args[3], "", f.length()), f, signer, proof);
    rejects(new Release(code, args[3] + "-beta.1", "", f.length()), f, signer, proof);
    byte[] bad = Base64.getDecoder().decode(proof.trim());
    bad[0] ^= 1;
    rejects(actual, f, signer, Base64.getEncoder().encodeToString(bad));
    Path copy = Files.createTempFile("weartg-test", ".apk");
    try {
      Files.copy(f.toPath(), copy, StandardCopyOption.REPLACE_EXISTING);
      try (RandomAccessFile modified = new RandomAccessFile(copy.toFile(), "rw")) {
        modified.seek(2);
        modified.write(0);
      }
      rejects(actual, copy.toFile(), signer, proof);
    } finally {
      Files.deleteIfExists(copy);
    }
    System.out.println("Channel, URL, downgrade, signature and tamper checks passed");
  }
}
