package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import org.json.*;

public class MediaTest {
  public static void main(String[] args) throws Exception {
    JSONArray sizes = new JSONArray();
    for (int edge : new int[] {3200, 320, 90, 1600})
      sizes.put(
          obj("photoSize", "width", edge, "height", edge / 2, "photo", obj("file", "id", edge)));
    JSONObject body =
        obj("messagePhoto", "photo", obj("photo", "sizes", sizes), "has_spoiler", true);
    JSONObject msg = obj("message", "content", body, "self_destruct_type", JSONObject.NULL);
    MediaItem item = MediaItem.from(msg);
    assert item.spoiler && item.kind == MediaItem.Kind.PHOTO;
    assert item.thumbnail.optInt("id") == 320 && item.file.optInt("id") == 1600;
    assert MediaItem.photo(body.getJSONObject("photo"), 4096).getInt("id") == 3200;
    assert MediaItem.from(msg.put("self_destruct_type", obj("messageSelfDestructTypeImmediately")))
        == null;
    msg.remove("self_destruct_type");
    body.put("is_secret", true);
    assert MediaItem.from(msg) == null;
    JSONObject file = obj("file", "id", 42);
    JSONObject doc = obj("document", "document", file, "mime_type", "video/mp4");
    msg.put("content", obj("messageDocument", "document", doc));
    assert MediaItem.from(msg).kind == MediaItem.Kind.VIDEO;
    doc.put("mime_type", "application/pdf");
    assert MediaItem.from(msg) == null;
    msg.put("content", obj("messageVideoNote", "video_note", obj("videoNote", "video", file)));
    assert MediaItem.from(msg).kind == MediaItem.Kind.ROUND;
    msg.put(
        "content",
        obj("messageVoiceNote", "voice_note", obj("voiceNote", "voice", file, "duration", 12)));
    assert MediaItem.from(msg).duration == 12 && MediaItem.from(msg).kind == MediaItem.Kind.AUDIO;
    file.put("id", 0);
    assert MediaItem.from(msg) == null;
    System.out.println("Media selection and privacy checks passed");
  }
}
