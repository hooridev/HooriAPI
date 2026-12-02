package dev.hoori.api.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class UrlQuerySyncTest {

  @Test
  void parsesQueryParamsAndPreservesDisabledRows() {
    var existing = List.of(KeyValue.of("old", "1"), new KeyValue("debug", "true", false));
    var parsed =
        UrlQuerySync.parse("https://api.example.com/users?page=2&token={{tok}}#top", existing);

    assertEquals("https://api.example.com/users#top", parsed.baseUrl());
    assertEquals(
        List.of(
            KeyValue.of("page", "2"),
            KeyValue.of("token", "{{tok}}"),
            new KeyValue("debug", "true", false)),
        parsed.queryParams());
  }

  @Test
  void formatsDisplayUrlKeepingPlaceholdersAndSkippingDisabledRows() {
    var params = List.of(
        KeyValue.of("q", "hello world"),
        new KeyValue("off", "ignored", false),
        KeyValue.of("key", "{{apiKey}}"));

    assertEquals(
        "https://api.example.com/search?q=hello%20world&key={{apiKey}}#sec",
        UrlQuerySync.formatDisplayUrl("https://api.example.com/search#sec", params));
  }
}
