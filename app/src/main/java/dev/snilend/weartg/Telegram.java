package dev.snilend.weartg;

import android.os.Handler;
import android.os.Looper;
import java.util.*;
import java.util.function.Consumer;
import org.drinkless.tdlib.JsonClient;
import org.json.*;

final class Telegram {
  static JSONObject obj(String type, Object... fields) {
    try {
      JSONObject result = new JSONObject().put("@type", type);
      for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
      return result;
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
  }

  static JSONObject child(JSONObject o, String key) {
    JSONObject value = o.optJSONObject(key);
    return value == null ? new JSONObject() : value;
  }

  static String type(JSONObject o) {
    return o.optString("@type");
  }

  private static Telegram shared;

  static Telegram instance() {
    if (shared == null) shared = new Telegram();
    return shared;
  }

  private final JsonClient nativeApi = new JsonClient();
  private final Handler main = new Handler(Looper.getMainLooper());
  private final Map<Integer, Consumer<JSONObject>> pending = new HashMap<>();
  private int client;
  private int sequence;
  JSONObject auth;
  JSONArray folders = new JSONArray();
  Consumer<JSONObject> listener;
  /** Background observer (message notifications); sees every unsolicited update. */
  Consumer<JSONObject> observer;
  /** Signed in, online and caught up with the server. */
  boolean connected;
  /** The account's quick reaction, as last reported by the server. */
  JSONObject defaultReaction;
  private boolean parametersSent;

  private Telegram() {
    nativeApi.execute(obj("setLogStream", "log_stream", obj("logStreamEmpty")).toString());
    client = nativeApi.createClientId();
    new Thread(
            () -> {
              while (true) {
                String raw = nativeApi.receive(30);
                if (raw == null) continue;
                try {
                  JSONObject event = new JSONObject(raw);
                  main.post(() -> dispatch(event));
                } catch (JSONException ignored) {
                  /* Never log session data. */
                }
              }
            },
            "TDLib")
        .start();
    send(obj("getOption", "name", "version"), r -> {});
  }

  void restartAfterLogout() {
    if (auth == null || !type(auth).equals("authorizationStateClosed")) return;
    pending.clear();
    auth = null;
    parametersSent = false;
    client = nativeApi.createClientId();
    send(obj("getOption", "name", "version"), r -> {});
  }

  private void dispatch(JSONObject event) {
    if (event.optInt("@client_id", client) != client) return;
    Consumer<JSONObject> callback = pending.remove(event.optInt("@extra"));
    if (callback != null) {
      callback.accept(event);
      return;
    }
    if (type(event).equals("updateAuthorizationState")) auth = child(event, "authorization_state");
    if (type(event).equals("updateChatFolders") && event.optJSONArray("chat_folders") != null)
      folders = event.optJSONArray("chat_folders");
    if (type(event).equals("updateConnectionState"))
      connected = type(child(event, "state")).equals("connectionStateReady");
    if (type(event).equals("updateDefaultReactionType")) defaultReaction = child(event, "reaction_type");
    if (listener != null) listener.accept(event);
    if (observer != null) observer.accept(event);
  }

  void send(JSONObject request, Consumer<JSONObject> callback) {
    int id = ++sequence;
    try {
      request.put("@extra", id);
    } catch (JSONException e) {
      throw new IllegalArgumentException(e);
    }
    pending.put(id, callback);
    nativeApi.send(client, request.toString());
    main.postDelayed(
        () -> {
          Consumer<JSONObject> cb = pending.remove(id);
          if (cb != null) cb.accept(obj("error", "code", 408, "message", "TIMEOUT"));
        },
        45000);
  }

  /** Sends setTdlibParameters at most once per login cycle, from whichever component gets there first. */
  void initialize(android.content.Context context, JSONObject c) {
    if (parametersSent) return;
    parametersSent = true;
    String root = context.getNoBackupFilesDir().getAbsolutePath();
    send(
        obj(
            "setTdlibParameters",
            "api_id",
            c.optInt("api_id"),
            "api_hash",
            c.optString("api_hash"),
            "database_encryption_key",
            c.optString("database_encryption_key"),
            "database_directory",
            root + "/td",
            "files_directory",
            root + "/media",
            "use_file_database",
            true,
            "use_chat_info_database",
            true,
            "use_message_database",
            true,
            "system_language_code",
            Locale.getDefault().getLanguage(),
            "device_model",
            "WearTG • " + android.os.Build.MODEL,
            "system_version",
            android.os.Build.VERSION.RELEASE,
            "application_version",
            Updates.installed(context).versionName),
        r -> {
          if (type(r).equals("error")) parametersSent = false;
        });
  }
}
