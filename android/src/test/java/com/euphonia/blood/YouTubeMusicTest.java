package com.euphonia.blood;

import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;

public class YouTubeMusicTest {
    @Test public void acceptedLinksHaveCanonicalVideoIds() throws Exception {
        for (String url : new String[]{"https://youtu.be/Abc123_xy-Z?t=1",
            "https://music.youtube.com/watch?list=12&v=Abc123_xy-Z",
            "https://www.youtube.com/shorts/Abc123_xy-Z"}) {
            assertEquals("Abc123_xy-Z", YouTubeMusic.videoId(url));
            assertEquals("https://www.youtube.com/watch?v=Abc123_xy-Z", YouTubeMusic.search(url).get(0).streamUrl);
        }
        assertNull(YouTubeMusic.videoId("https://notyoutube.com/watch?v=Abc123_xy-Z"));
        assertNull(YouTubeMusic.videoId("https://youtu.be/Abc123_xy-Z'"));
        assertNull(YouTubeMusic.videoId("javascript:alert(0)"));
        assertNull(YouTubeMusic.videoId("plain search"));
    }

    @Test public void ignoresBadRowsAndPreservesFullDuration() throws Exception {
        String one = "{musicResponsiveListItemRenderer:{playlistItemData:{videoId:'Abc123_xy-Z'},flexColumns:[" +
            "{musicResponsiveListItemFlexColumnRenderer:{text:{runs:[{text:'Sample'}]}}}," +
            "{musicResponsiveListItemFlexColumnRenderer:{text:{runs:[{text:'Artist'},{text:'4:12'}]}}}]}}";
        JSONObject fixture = new JSONObject("{contents:[{musicResponsiveListItemRenderer:{}},"
            + one + "," + one + "]}");
        java.util.List<MainActivity.TrackItem> items = YouTubeMusic.parse(fixture);
        assertEquals(1, items.size());
        assertEquals(252000L, items.get(0).durationMs);
        assertEquals("Artist",items.get(0).artist);
        assertFalse(items.get(0).local);
        assertEquals("yt_Abc123_xy-Z",items.get(0).id);
    }
}
