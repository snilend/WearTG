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

  static JSONObject location(double latitude, double longitude, double accuracy) {
    return obj(
        "inputMessageLocation",
        "location",
        obj(
            "location",
            "latitude",
            latitude,
            "longitude",
            longitude,
            "horizontal_accuracy",
            accuracy));
  }

  // TDLib wraps every media file in its own input object; a bare InputFile there is rejected with
  // "InputFile is not specified".
  static JSONObject document(String path) {
    return obj(
        "inputMessageDocument",
        "document",
        obj(
            "inputDocument",
            "document",
            obj("inputFileLocal", "path", path),
            "disable_content_type_detection",
            false));
  }

  /** A local file as the right Telegram type: photo, video, audio, or a plain document. */
  static JSONObject media(String kind, String path) {
    JSONObject file = obj("inputFileLocal", "path", path);
    switch (kind) {
      case "photo":
        return obj(
            "inputMessagePhoto",
            "photo",
            obj("inputPhoto", "photo", file, "width", 0, "height", 0));
      case "video":
        return obj(
            "inputMessageVideo",
            "video",
            obj("inputVideo", "video", file, "supports_streaming", true));
      case "audio":
        return obj("inputMessageAudio", "audio", obj("inputAudio", "audio", file));
      default:
        return document(path);
    }
  }
}
