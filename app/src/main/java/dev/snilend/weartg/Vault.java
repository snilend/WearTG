package dev.snilend.weartg;

import static android.util.Base64.*;
import static java.nio.charset.StandardCharsets.UTF_8;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.security.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

final class Vault {
  private static final String ALIAS = "WearTG.v1";
  private final AtomicFile file;

  Vault(Context context) {
    file = new AtomicFile(new File(context.getNoBackupFilesDir(), "credentials"));
  }

  private Key key(boolean create) throws Exception {
    KeyStore store = KeyStore.getInstance("AndroidKeyStore");
    store.load(null);
    Key key = store.getKey(ALIAS, null);
    if (key != null || !create) return key;
    KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
    g.init(
        new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes("GCM")
            .setEncryptionPaddings("NoPadding")
            .setUnlockedDeviceRequired(true)
            .setKeySize(256)
            .build());
    return g.generateKey();
  }

  JSONObject read() throws Exception {
    if (!file.getBaseFile().exists() && !new File(file.getBaseFile() + ".bak").exists())
      return null;
    byte[] bytes = file.readFully();
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(false), new GCMParameterSpec(128, bytes, 0, 12));
    return new JSONObject(new String(c.doFinal(bytes, 12, bytes.length - 12), UTF_8));
  }

  JSONObject save(int id, String hash) throws Exception {
    byte[] secret = new byte[32];
    new SecureRandom().nextBytes(secret);
    JSONObject data =
        new JSONObject()
            .put("api_id", id)
            .put("api_hash", hash)
            .put("database_encryption_key", encodeToString(secret, NO_WRAP));
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key(true));
    byte[] bytes = c.doFinal(data.toString().getBytes(UTF_8));
    FileOutputStream out = file.startWrite();
    try {
      out.write(c.getIV());
      out.write(bytes);
      file.finishWrite(out);
    } catch (IOException e) {
      file.failWrite(out);
      throw e;
    }
    return data;
  }
}
