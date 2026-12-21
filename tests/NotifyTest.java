package dev.snilend.weartg;

import org.json.JSONObject;

public final class NotifyTest {
  public static void main(String[] args) throws Exception {
    JSONObject chat =
        new JSONObject(
            "{\"unread_count\":2,\"type\":{\"@type\":\"chatTypeSupergroup\",\"is_channel\":true},"
                + "\"last_message\":{\"id\":50,\"date\":1000,\"content\":{\"text\":\"secret\"}}}");
    assert NotifyService.fresh(chat, 900, 0);
    assert !NotifyService.fresh(chat, 1100, 0) : "backlog from before enabling";
    assert !NotifyService.fresh(chat, 900, 50) : "already announced";
    chat.getJSONObject("last_message").put("is_outgoing", true);
    assert !NotifyService.fresh(chat, 900, 0) : "own message";
    assert NotifyService.scope(chat).endsWith("ChannelChats");
    assert NotifyService.hidden(1).equals("New message");
    assert !NotifyService.hidden(2).contains("secret");
    System.out.println("NotifyTest passed");
  }
}
