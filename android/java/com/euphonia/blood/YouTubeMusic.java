package com.euphonia.blood;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/** Metadata only. Playback always uses the visible YouTube player. */
final class YouTubeMusic {
    private static final Pattern ID = Pattern.compile("[a-zA-Z0-9_-]{11}");
    private static final String VERSION = "1.20260707.12.00";
    static boolean valid(String id) { return id != null && ID.matcher(id).matches(); }

    static String videoId(String input) {
        try {
            URI url = URI.create(input.trim());
            String host = url.getHost().toLowerCase(Locale.ROOT);
            if (!"https".equalsIgnoreCase(url.getScheme())) return null;
            String id = "";
            if (host.equals("youtu.be")) id = url.getPath().substring(1);
            else if (host.equals("youtube.com") || host.endsWith(".youtube.com")) {
                String path = url.getPath();
                if (path.equals("/watch") && url.getRawQuery() != null) {
                    for (String part : url.getRawQuery().split("&")) {
                        if (part.startsWith("v=")) id = URLDecoder.decode(part.substring(2), "UTF-8");
                    }
                } else if (path.startsWith("/shorts/") || path.startsWith("/embed/")) {
                    id = path.substring(path.lastIndexOf('/') + 1);
                }
            }
            return valid(id) ? id : null;
        } catch (Exception ignored) { return null; }
    }

    static MainActivity.TrackItem item(String id, String title, String by, String cover, long ms) {
        return new MainActivity.TrackItem("yt_" + id, title, by, "",
            "https://www.youtube.com/watch?v=" + id,
            cover.isEmpty() ? "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg" : cover,
            "YouTube", ms, false);
    }

    static List<MainActivity.TrackItem> search(String query) throws Exception {
        String id = videoId(query);
        if (id != null) return java.util.Collections.singletonList(item(id, "YouTube", "Shared video", "", 0));
        JSONObject client = new JSONObject().put("clientName", "WEB_REMIX")
            .put("clientVersion", VERSION).put("hl", "en");
        String country = Locale.getDefault().getCountry();
        if (country.length() == 2) client.put("gl", country);
        JSONObject body = new JSONObject().put("context", new JSONObject().put("client", client))
            .put("query", query).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA==");
        List<MainActivity.TrackItem> songs = request(body);
        if (songs.isEmpty()) {
            body.remove("params");
            songs = request(body);
        }
        return songs;
    }

    private static List<MainActivity.TrackItem> request(JSONObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)new URL(
            "https://music.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Origin", "https://music.youtube.com");
            conn.setRequestProperty("X-YouTube-Client-Name", "67");
            conn.setRequestProperty("X-YouTube-Client-Version", VERSION);
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (conn.getResponseCode() != 200) throw new IOException("Search unavailable");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[8192];
                int read;
                while ((read = in.read(buf)) != -1) {
                    if (bytes.size() + read > 4000000) throw new IOException("Oversized response");
                    bytes.write(buf, 0, read);
                }
            }
            return parse(new JSONObject(bytes.toString("UTF-8")));
        } finally { conn.disconnect(); }
    }

    static List<MainActivity.TrackItem> parse(JSONObject root) {
        Map<String, MainActivity.TrackItem> items = new LinkedHashMap<>();
        visit(root, items, 0);
        return new ArrayList<>(items.values());
    }

    private static JSONArray runs(JSONObject row, int index) throws Exception {
        return row.getJSONArray("flexColumns").getJSONObject(index)
            .getJSONObject("musicResponsiveListItemFlexColumnRenderer")
            .getJSONObject("text").getJSONArray("runs");
    }

    private static void visit(Object obj, Map<String, MainActivity.TrackItem> items, int depth) {
        if (depth > 36 || items.size() >= 30) return;
        if (obj instanceof JSONArray) {
            JSONArray a = (JSONArray)obj;
            for (int i = 0; i < a.length(); i++) visit(a.opt(i), items, depth + 1);
        } else if (obj instanceof JSONObject) {
            JSONObject o = (JSONObject)obj;
            JSONObject row = o.optJSONObject("musicResponsiveListItemRenderer");
            if (row == null) {
                Iterator<String> keys = o.keys();
                while (keys.hasNext()) visit(o.opt(keys.next()), items, depth + 1);
                return;
            }
            try {
                JSONObject first = runs(row, 0).getJSONObject(0);
                JSONObject data = row.optJSONObject("playlistItemData");
                String id = data == null ? first.getJSONObject("navigationEndpoint")
                    .getJSONObject("watchEndpoint").getString("videoId") : data.optString("videoId");
                String title = first.optString("text").trim();
                if (!valid(id) || title.isEmpty() || items.containsKey(id)) return;
                JSONArray meta = runs(row, 1);
                String artist = meta.getJSONObject(0).optString("text", "YouTube Music");
                String duration = meta.getJSONObject(meta.length() - 1).optString("text");
                long seconds = 0;
                if (duration.matches("[0-9]{1,3}(:[0-9]{2}){1,2}")) {
                    for (String part : duration.split(":")) seconds = seconds * 60 + Integer.parseInt(part);
                }
                String cover = "";
                try {
                    JSONArray images = row.getJSONObject("thumbnail").getJSONObject("musicThumbnailRenderer")
                        .getJSONObject("thumbnail").getJSONArray("thumbnails");
                    String link = images.getJSONObject(images.length() - 1).getString("url");
                    URI uri = URI.create(link);
                    if ("https".equals(uri.getScheme()) && (uri.getHost().endsWith(".googleusercontent.com")
                        || uri.getHost().endsWith(".ytimg.com") || uri.getHost().endsWith(".ggpht.com"))) cover = link;
                } catch (Exception ignored) { /* use standard thumbnail */ }
                items.put(id, item(id, title, artist, cover, seconds * 1000));
            } catch (Exception ignored) { /* skip non-song and incomplete rows */ }
        }
    }
}
