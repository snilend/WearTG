package dev.snilend.weartg;

import org.json.JSONObject;

public final class NotifyTest {
  public static void main(String[] args) throws Exception {
    assert NotifyService.summary(new JSONObject("{\"@type\":\"messageText\",\"text\":{\"text\":\"hi\"}}")).equals("hi");
    assert NotifyService.summary(new JSONObject("{\"@type\":\"messageVoiceNote\"}")).contains("Voice");
    assert NotifyService.summary(new JSONObject("{\"@type\":\"messageLocation\"}")).contains("Location");
    assert NotifyService.summary(new JSONObject("{\"@type\":\"messageVenue\",\"venue\":{\"title\":\"Cafe\"}}")).endsWith("Cafe");
    assert NotifyService.summary(new JSONObject("{\"@type\":\"somethingNew\"}")).equals("New message");
    System.out.println("NotifyTest passed");
  }
}
