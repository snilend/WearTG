package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import org.json.*;

final class Requests {
  static boolean canDelete(JSONObject properties, boolean everyone) {
    return properties.optBoolean(
        everyone ? "can_be_deleted_for_all_users" : "can_be_deleted_only_for_self");
  }

  static JSONObject delete(long chat, long message, boolean everyone) {
    return obj(
        "deleteMessages",
        "chat_id",
        chat,
        "message_ids",
        new JSONArray().put(message),
        "revoke",
        everyone);
  }

  static JSONObject send(long chat, long reply, JSONObject content) {
    return obj(
        "sendMessage",
        "chat_id",
        chat,
        "input_message_content",
        content,
        "reply_to",
        reply == 0 ? null : obj("inputMessageReplyToMessage", "message_id", reply));
  }

  static JSONObject sticker(JSONObject sticker) {
    return obj(
        "inputMessageSticker",
        "sticker",
        obj(
            "inputSticker",
            "sticker",
            obj("inputFileId", "id", child(sticker, "sticker").optInt("id")),
            "width",
            sticker.optInt("width"),
            "height",
            sticker.optInt("height")),
        "emoji",
        sticker.optString("emoji"));
  }

  static JSONObject voice(String path, int seconds) {
    return obj(
        "inputMessageVoiceNote",
        "voice_note",
        obj(
            "inputVoiceNote",
            "voice_note",
            obj("inputFileLocal", "path", path),
            "duration",
            seconds,
            "waveform",
            ""));
  }

  static JSONObject document(String path) {
    return obj(
        "inputMessageDocument",
        "document",
        obj("inputFileLocal", "path", path),
        "disable_content_type_detection",
        false);
  }
}
