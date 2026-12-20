import static java.nio.charset.StandardCharsets.UTF_8;

import java.nio.file.*;
import java.security.*;
import java.util.Base64;

// Runs only on the release workstation. The APK contains no private signing material.
class SignUpdate {
  public static void main(String[] args) throws Exception {
    Path dir = Path.of(args[0]);
    char[] password = Files.readString(dir.resolve("password")).trim().toCharArray();
    KeyStore store = KeyStore.getInstance(dir.resolve("signing.p12").toFile(), password);
    if (store.size() != 1) throw new IllegalArgumentException("Expected one release key");
    Signature signature = Signature.getInstance("SHA256withRSA");
    signature.initSign((PrivateKey) store.getKey(store.aliases().nextElement(), password));
    signature.update(("WearTG\n" + args[2] + "\n" + args[3] + "\n").getBytes(UTF_8));
    try (var in = Files.newInputStream(Path.of(args[1]))) {
      byte[] buf = new byte[65536];
      for (int n; (n = in.read(buf)) != -1; ) signature.update(buf, 0, n);
    }
    System.out.println(Base64.getEncoder().encodeToString(signature.sign()));
  }
}
