package dev.snilend.weartg;

import static dev.snilend.weartg.Telegram.*;

import org.json.*;

public class RequestTest {
  public static void main(String[] args) throws Exception {
    long chat = -1001234567890L;
    long id = 9876543210123L;
    for (int mask = 0; mask < 4; mask++) {
      boolean local = (mask & 1) != 0, all = (mask & 2) != 0;
      JSONObject rights =
          obj(
              "messageProperties",
              "can_be_deleted_only_for_self",
              local,
              "can_be_deleted_for_all_users",
              all);
      assert Requests.canDelete(rights, false) == local;
      assert Requests.canDelete(rights, true) == all;
    }
    assert !Requests.canDelete(new JSONObject(), true);
    assert !Requests.canDelete(new JSONObject(), false);
    for (boolean revoke : new boolean[] {false, true}) {
      JSONObject q = Requests.delete(chat, id, revoke);
      assert type(q).equals("deleteMessages");
      assert q.getLong("chat_id") == chat;
      assert q.getJSONArray("message_ids").length() == 1;
      assert q.getJSONArray("message_ids").getLong(0) == id;
      assert q.getBoolean("revoke") == revoke;
    }
    JSONObject s =
        obj(
            "sticker",
            "id",
            "9123456789012345678",
            "emoji",
            "🐙",
            "width",
            512,
            "height",
            342,
            "sticker",
            obj("file", "id", 761));
    JSONObject msg = Requests.send(chat, id, Requests.sticker(s));
    assert type(msg).equals("sendMessage");
    assert msg.getLong("chat_id") == chat;
    assert child(msg, "reply_to").getLong("message_id") == id;
    JSONObject content = child(msg, "input_message_content");
    assert type(content).equals("inputMessageSticker");
    assert content.getString("emoji").equals("🐙");
    JSONObject input = child(content, "sticker");
    assert type(input).equals("inputSticker");
    assert input.getInt("height") == 342;
    assert type(child(input, "sticker")).equals("inputFileId");
    assert child(input, "sticker").getInt("id") == 761;
    assert !Requests.send(chat, 0, content).has("reply_to");
    // Each kind of attachment is wrapped: content.photo.photo, content.video.video and so on.
    for (String kind : new String[] {"photo", "video", "audio", "document"}) {
      JSONObject wrapped = child(Requests.media(kind, "/a"), kind);
      assert type(wrapped).equals("input" + Character.toUpperCase(kind.charAt(0)) + kind.substring(1));
      assert type(child(wrapped, kind)).equals("inputFileLocal") : kind;
    }
    // Editing keeps the formatting that the change did not touch.
    JSONObject bold = obj("textEntityTypeBold");
    JSONObject original =
        obj("formattedText", "text", "see the map", "entities",
            new JSONArray().put(obj("textEntity", "offset", 8, "length", 3, "type", bold)));
    assert Composer.keptEntities(original, "see the map").getJSONObject(0).getInt("offset") == 8;
    assert Composer.keptEntities(original, "please see the map").getJSONObject(0).getInt("offset") == 15;
    assert Composer.keptEntities(original, "see the old map").getJSONObject(0).getInt("offset") == 12;
    assert Composer.keptEntities(original, "see the maap").getJSONObject(0).getInt("length") == 4;
    assert Composer.keptEntities(original, "see it").length() == 0;
    JSONObject audio = Requests.voice("abc.ogg", 13);
    assert child(audio, "voice_note").getInt("duration") == 13;
    assert child(child(audio, "voice_note"), "voice_note").getString("path").equals("abc.ogg");
    System.out.println("Request and permission tests passed");
  }
}
