package com.euphonia.blood;

import android.Manifest;
import android.app.Activity;
import android.content.ContentUris;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Euphonia-blood v0.3.0 — Real Android music player powered by Blood (libeuphonia_core.so).
 *
 * - Themes & palettes: driven natively from Blood's theme.blood (Teal Lime / Dark / AMOLED)
 * - 15-band Parametric EQ & curve: computed natively by Blood's RBJ biquad DSP engine (dsp.blood)
 *   and applied to decoded PCM before Media3 sends it to the audio output
 * - Synced Lyrics: live LRCLIB fetch parsed & synchronized natively by Blood (lyrics.blood)
 * - Music Search & Streaming: live iTunes Search API + playable audio streams
 * - Local Music: scans device audio files via MediaStore (MP3/FLAC/M4A/WAV/OGG)
 * - Persistent Library: Liked songs saved across launches in SharedPreferences
 */
public final class MainActivity extends Activity {
    private static final int TAB_HOME = 0;
    private static final int TAB_SEARCH = 1;
    private static final int TAB_LYRICS = 2;
    private static final int TAB_EQ = 3;
    private static final int TAB_LIBRARY = 4;

    private static final int REQ_AUDIO_PERM = 401;
    private static final String PREFS_NAME = "euphonia_blood_prefs";
    private static final String KEY_LIKED = "liked_tracks_json";
    private static final String KEY_THEME = "theme_idx";
    private static final String KEY_PRESET = "eq_preset";

    static final class TrackItem {
        String id;
        String title;
        String artist;
        String album;
        String streamUrl;
        String artworkUrl;
        String formatLabel;
        long durationMs;
        boolean local;

        TrackItem(String id, String title, String artist, String album,
                  String streamUrl, String artworkUrl, String formatLabel,
                  long durationMs, boolean local) {
            this.id = id;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.streamUrl = streamUrl;
            this.artworkUrl = artworkUrl;
            this.formatLabel = formatLabel;
            this.durationMs = durationMs;
            this.local = local;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("title", title);
                o.put("artist", artist);
                o.put("album", album);
                o.put("streamUrl", streamUrl);
                o.put("artworkUrl", artworkUrl);
                o.put("formatLabel", formatLabel);
                o.put("durationMs", durationMs);
                o.put("local", local);
            } catch (Exception ignored) {}
            return o;
        }

        static TrackItem fromJson(JSONObject o) {
            return new TrackItem(
                o.optString("id", ""),
                o.optString("title", "Unknown"),
                o.optString("artist", "Unknown"),
                o.optString("album", ""),
                o.optString("streamUrl", ""),
                o.optString("artworkUrl", ""),
                o.optString("formatLabel", "Stream"),
                o.optLong("durationMs", 0L),
                o.optBoolean("local", false)
            );
        }
    }

    static final class LyricEntry {
        final long timeMs;
        final String text;
        LyricEntry(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text;
        }
    }

    // Core state
    private int activeTab = TAB_EQ;
    private int themeIdx = 0; // 0 = Teal Lime, 1 = Dark, 2 = AMOLED
    private int presetIdx = 1; // Studio Master
    private boolean eqEnabled = true;
    private final double[] eqGains = new double[15];
    private boolean custom;
    private ResonanceProcessor.Plan plan;
    private ResonanceProcessor processor;
    private TextView eqStatus, eqTitle, selectedPreset, customChip;
    private final Runnable persistEdits = this::saveEq;
    private final SeekBar[] sliders = new SeekBar[15];
    private final TextView[] gainLabels = new TextView[15];

    private final List<TrackItem> queue = new ArrayList<>();
    private final List<TrackItem> searchResults = new ArrayList<>();
    private final List<TrackItem> likedTracks = new ArrayList<>();
    private final List<TrackItem> localTracks = new ArrayList<>();
    private final List<LyricEntry> syncedLyrics = new ArrayList<>();
    private long[] lyricTimestamps = new long[0];
    private int lastActiveLyricIdx = -1;
    private String lyricsStatus = "Play a song to load live synced lyrics from LRCLIB.";
    private String lastSearchQuery = "ambient";

    private int currentIndex = -1;
    private TrackItem currentTrack = null;
    private boolean isPlaying = false;
    private boolean isBuffering = false;
    private boolean shuffle = false;
    private int repeatMode = 0; // 0=Off, 1=All, 2=One
    private Bitmap currentArtwork = null;

    // Android playback & threading
    private ExoPlayer mediaPlayer;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService ioPool = Executors.newFixedThreadPool(3);
    private final Random random = new Random();

    // Dynamic palette colors (fetched natively from Blood)
    private int colBg, colPrimary, colSurface, colSurfaceHigh, colSecondary;
    private final int colText = 0xFFE4F8F8;
    private final int colMuted = 0xFFA1CACE;
    private final int colBorder = 0xFF23656E;

    // Views
    private LinearLayout rootLayout;
    private LinearLayout headerLayout;
    private FrameLayout contentFrame;
    private LinearLayout miniPlayerLayout;
    private LinearLayout bottomNavLayout;

    // Dynamic live-updated references
    private SeekBar heroSeekBar;
    private TextView heroElapsedTv, heroDurationTv, heroStatusTv, heroPlayBtnTv;
    private TextView miniTitleTv, miniArtistTv, miniPlayTv;
    private ImageView heroArtIv;
    private EqCurveView eqCurveView;
    private final List<TextView> lyricLineViews = new ArrayList<>();
    private ScrollView lyricsScroll;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            updatePlaybackTick();
            mainHandler.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        themeIdx = prefs.getInt(KEY_THEME, 0);
        presetIdx = prefs.getInt(KEY_PRESET, 1);
        eqEnabled = prefs.getBoolean("eq_enabled", true);
        if (prefs.getBoolean("eq_custom", false)) restoreCustom();
        else loadPresetGains(presetIdx);
        loadLikedTracks(prefs);
        loadThemeFromBlood();

        buildShell();
        setContentView(rootLayout);
        renderTab();

        // Populate initial playable catalog from iTunes Search API
        performSearch("lofi electronic", true);
        mainHandler.post(ticker);
    }

    @Override
    protected void onDestroy() {
        saveEq();
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        releasePlayer();
        ioPool.shutdownNow();
    }

    private void loadThemeFromBlood() {
        colBg = BloodBridge.themeBackground(themeIdx);
        colPrimary = BloodBridge.themePrimary(themeIdx);
        colSurface = BloodBridge.themeSurface(themeIdx);
        colSurfaceHigh = BloodBridge.themeSurfaceHigh(themeIdx);
        colSecondary = BloodBridge.themeSecondary(themeIdx);

        if (getWindow() != null) {
            getWindow().setStatusBarColor(colSurface);
            getWindow().setNavigationBarColor(colSurface);
        }
    }

    private void loadPresetGains(int preset) {
        for (int i = 0; i < 15; i++) {
            eqGains[i] = BloodBridge.presetGainDb(preset, i);
        }
        custom = false;
        publishEq();
    }

    private String tuningName() {
        return custom ? "My preset" : BloodBridge.PRESET_NAMES[presetIdx];
    }

    private void restoreCustom() {
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        for (int i = 0; i < 15; i++) eqGains[i] = prefs.getInt("band_" + i, 0) / 10.0;
        custom = true;
        publishEq();
    }

    private void saveEq() {
        mainHandler.removeCallbacks(persistEdits);
        SharedPreferences.Editor edit = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putInt(KEY_PRESET, presetIdx).putBoolean("eq_enabled", eqEnabled)
            .putBoolean("eq_custom", custom);
        if (custom) {
            edit.putBoolean("has_custom", true);
            for (int i = 0; i < 15; i++) edit.putInt("band_" + i, (int)Math.round(eqGains[i] * 10));
        }
        edit.apply();
    }

    private void publishEq() {
        ResonanceProcessor.Plan playing = processor == null ? null : processor.active;
        int rate = playing == null ? 48000 : playing.rate;
        plan = new ResonanceProcessor.Plan(eqGains, eqEnabled, rate);
        if (processor != null) processor.publish(plan);
        updateLab();
    }

    private void updateLab() {
        if (eqCurveView == null) return;
        eqCurveView.updateState(plan, colPrimary, colSecondary, colSurface);
        if (!tuningName().contentEquals(eqTitle.getText())) eqTitle.setText(tuningName());
        String signal = (processor == null || processor.active == null) ? "Preview" :
            (processor.channels == 1 ? "Mono" : "Stereo");
        String label = processor != null && processor.unsupported ? "Bypassed · unsupported PCM format" :
            String.format(Locale.US, "%s  ·  %.1f kHz  ·  Auto gain %+.1f dB", signal, plan.rate / 1000.0, plan.preamp());
        if (!label.contentEquals(eqStatus.getText())) eqStatus.setText(label);
    }

    private void editBand(int band, int value) {
        if (!custom) {
            selectedPreset.setBackground(roundRect(colSurfaceHigh, colBorder, 1, 18));
            selectedPreset.setTextColor(colText);
            customChip.setVisibility(View.VISIBLE);
            customChip.setBackground(roundRect(colPrimary, colBorder, 0, 18));
            customChip.setTextColor(colBg);
        }
        custom = true;
        eqGains[band] = (value - 80) / 10.0;
        sliders[band].setProgress(value);
        gainLabels[band].setText(String.format(Locale.US, "%+.1f dB", eqGains[band]));
        publishEq();
        mainHandler.removeCallbacks(persistEdits);
        mainHandler.postDelayed(persistEdits, 160);
    }

    private void releasePlayer() {
        processor = null;
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        isPlaying = false;
        isBuffering = false;
    }

    private void playTrack(TrackItem track, List<TrackItem> sourceList, int index) {
        if (track == null || TextUtils.isEmpty(track.streamUrl)) {
            Toast.makeText(this, "No playable stream for this track", Toast.LENGTH_SHORT).show();
            return;
        }
        if (sourceList != null && sourceList != queue) {
            queue.clear();
            queue.addAll(sourceList);
        }
        releasePlayer();
        currentIndex = index;
        currentTrack = track;
        currentArtwork = null;
        isBuffering = true;
        isPlaying = false;
        lastActiveLyricIdx = -1;
        updateMiniPlayer();
        if (activeTab == TAB_HOME) renderTab();

        ResonanceProcessor fx = new ResonanceProcessor(plan);
        processor = fx;
        DefaultRenderersFactory factory = new DefaultRenderersFactory(this) {
            @Override protected AudioSink buildAudioSink(android.content.Context context,
                    boolean floatOutput, boolean playbackParams) {
                return new DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(false)
                    .setAudioProcessors(new AudioProcessor[]{fx}).build();
            }
        };
        ExoPlayer player = new ExoPlayer.Builder(this, factory).build();
        mediaPlayer = player;
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true);
        player.setHandleAudioBecomingNoisy(true);
        player.addListener(new Player.Listener() {
            @Override public void onEvents(Player source, Player.Events events) {
                if (mediaPlayer != player) return;
                isBuffering = source.getPlaybackState() == Player.STATE_BUFFERING;
                isPlaying = source.isPlaying();
                updateMiniPlayer();
                if (heroPlayBtnTv != null) heroPlayBtnTv.setText(isPlaying ? "Pause" : "Play");
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)
                        && source.getPlaybackState() == Player.STATE_ENDED) {
                    if (repeatMode == 2) {
                        player.seekTo(0);
                        player.play();
                    } else {
                        mainHandler.post(() -> { if (mediaPlayer == player) skipNext(); });
                    }
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                if (mediaPlayer != player) return;
                Toast.makeText(MainActivity.this, "Playback error · " + error.getErrorCodeName(),
                    Toast.LENGTH_SHORT).show();
            }
        });
        player.setMediaItem(MediaItem.fromUri(Uri.parse(track.streamUrl)));
        player.prepare();
        player.play();
        updateLab();

        fetchArtwork(track);
        fetchLyrics(track);
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) {
            if (!queue.isEmpty()) {
                playTrack(queue.get(0), queue, 0);
            } else {
                performSearch(lastSearchQuery, true);
            }
            return;
        }
        if (mediaPlayer.getPlayerError() != null) {
            mediaPlayer.prepare();
            mediaPlayer.play();
        } else if (mediaPlayer.getPlayWhenReady()) mediaPlayer.pause();
        else mediaPlayer.play();
    }

    private void skipNext() {
        if (queue.isEmpty()) return;
        int next;
        if (shuffle && queue.size() > 1) {
            next = random.nextInt(queue.size());
        } else {
            next = (currentIndex + 1) % queue.size();
        }
        playTrack(queue.get(next), queue, next);
    }

    private void skipPrev() {
        if (queue.isEmpty()) return;
        if (mediaPlayer != null) {
            try {
                if (mediaPlayer.getCurrentPosition() > 3000) {
                    mediaPlayer.seekTo(0);
                    return;
                }
            } catch (Exception ignored) {}
        }
        int prev = (currentIndex - 1 + queue.size()) % queue.size();
        playTrack(queue.get(prev), queue, prev);
    }

    private boolean isLiked(TrackItem t) {
        if (t == null) return false;
        for (TrackItem x : likedTracks) {
            if (x.id.equals(t.id)) return true;
        }
        return false;
    }

    private void toggleLike(TrackItem t) {
        if (t == null) return;
        boolean removed = false;
        for (int i = 0; i < likedTracks.size(); i++) {
            if (likedTracks.get(i).id.equals(t.id)) {
                likedTracks.remove(i);
                removed = true;
                break;
            }
        }
        if (!removed) {
            likedTracks.add(0, t);
            Toast.makeText(this, "Saved to Liked Songs", Toast.LENGTH_SHORT).show();
        }
        saveLikedTracks();
        renderTab();
    }

    private void saveLikedTracks() {
        JSONArray arr = new JSONArray();
        for (TrackItem t : likedTracks) arr.put(t.toJson());
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_LIKED, arr.toString()).apply();
    }

    private void loadLikedTracks(SharedPreferences prefs) {
        likedTracks.clear();
        String raw = prefs.getString(KEY_LIKED, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                likedTracks.add(TrackItem.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {}
    }

    // --- Networking: iTunes Search API (live catalog + playable previews) & LRCLIB synced lyrics ---

    private String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent", "Euphonia-blood/0.3.0");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new Exception("HTTP " + code);
        }
        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        br.close();
        conn.disconnect();
        return sb.toString();
    }

    private void performSearch(String query, boolean seedQueue) {
        final String clean = query == null ? "" : query.trim();
        if (clean.isEmpty()) return;
        lastSearchQuery = clean;
        ioPool.execute(() -> {
            try {
                String enc = URLEncoder.encode(clean, "UTF-8");
                String body = httpGet("https://itunes.apple.com/search?media=music&entity=song&limit=25&term=" + enc);
                JSONObject root = new JSONObject(body);
                JSONArray results = root.optJSONArray("results");
                List<TrackItem> parsed = new ArrayList<>();
                if (results != null) {
                    for (int i = 0; i < results.length(); i++) {
                        JSONObject o = results.getJSONObject(i);
                        String preview = o.optString("previewUrl", "");
                        if (preview.isEmpty()) continue;
                        String art = o.optString("artworkUrl100", "").replace("100x100bb", "500x500bb");
                        parsed.add(new TrackItem(
                            "it_" + o.optLong("trackId", i),
                            o.optString("trackName", "Untitled"),
                            o.optString("artistName", "Unknown Artist"),
                            o.optString("collectionName", ""),
                            preview,
                            art,
                            "AAC Stream",
                            o.optLong("trackTimeMillis", 30000L),
                            false
                        ));
                    }
                }
                mainHandler.post(() -> {
                    searchResults.clear();
                    searchResults.addAll(parsed);
                    if (seedQueue && queue.isEmpty() && !parsed.isEmpty()) {
                        queue.addAll(parsed);
                        currentTrack = parsed.get(0);
                        currentIndex = 0;
                        fetchArtwork(currentTrack);
                        fetchLyrics(currentTrack);
                        updateMiniPlayer();
                    }
                    if (activeTab == TAB_SEARCH || (seedQueue && activeTab == TAB_HOME)) {
                        renderTab();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> Toast.makeText(this, "Search failed: " + e.getMessage(), Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void fetchArtwork(TrackItem track) {
        if (track == null || TextUtils.isEmpty(track.artworkUrl)) return;
        final String id = track.id;
        final String url = track.artworkUrl;
        ioPool.execute(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                InputStream in = conn.getInputStream();
                Bitmap bmp = BitmapFactory.decodeStream(in);
                in.close();
                conn.disconnect();
                if (bmp != null) {
                    mainHandler.post(() -> {
                        if (currentTrack != null && currentTrack.id.equals(id)) {
                            currentArtwork = bmp;
                            if (heroArtIv != null) heroArtIv.setImageBitmap(bmp);
                        }
                    });
                }
            } catch (Exception ignored) {}
        });
    }

    private void fetchLyrics(TrackItem track) {
        if (track == null) return;
        final String id = track.id;
        syncedLyrics.clear();
        lyricTimestamps = new long[0];
        lyricsStatus = "Fetching synced lyrics from LRCLIB...";
        if (activeTab == TAB_LYRICS) renderTab();

        ioPool.execute(() -> {
            try {
                String t = URLEncoder.encode(track.title, "UTF-8");
                String a = URLEncoder.encode(track.artist, "UTF-8");
                String body = httpGet("https://lrclib.net/api/search?track_name=" + t + "&artist_name=" + a);
                JSONArray arr = new JSONArray(body);
                String synced = "";
                String plain = "";
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (synced.isEmpty()) synced = o.optString("syncedLyrics", "");
                    if (plain.isEmpty()) plain = o.optString("plainLyrics", "");
                    if (!synced.isEmpty()) break;
                }

                List<LyricEntry> entries = new ArrayList<>();
                if (!TextUtils.isEmpty(synced)) {
                    // Parse EVERY timestamp line natively inside Blood (`euphonia_lrc_timestamp_ms`)!
                    String[] lines = synced.split("\\r?\\n");
                    for (String line : lines) {
                        long ms = BloodBridge.lrcTimestampMs(line);
                        if (ms >= 0) {
                            int close = line.indexOf(']');
                            String txt = (close >= 0 && close + 1 < line.length()) ? line.substring(close + 1).trim() : "";
                            if (!txt.isEmpty()) entries.add(new LyricEntry(ms, txt));
                        }
                    }
                } else if (!TextUtils.isEmpty(plain)) {
                    for (String line : plain.split("\\r?\\n")) {
                        String trimmed = line.trim();
                        if (!trimmed.isEmpty()) entries.add(new LyricEntry(-1L, trimmed));
                    }
                }

                long[] ts = new long[entries.size()];
                for (int i = 0; i < entries.size(); i++) ts[i] = entries.get(i).timeMs;

                final boolean hasSynced = !TextUtils.isEmpty(synced) && !entries.isEmpty();
                final String finalStatus = entries.isEmpty()
                    ? "No lyrics found on LRCLIB for this track."
                    : (hasSynced ? "Synced lyrics (parsed by Blood LRC engine)" : "Plain lyrics from LRCLIB");

                mainHandler.post(() -> {
                    if (currentTrack != null && currentTrack.id.equals(id)) {
                        syncedLyrics.clear();
                        syncedLyrics.addAll(entries);
                        lyricTimestamps = ts;
                        lyricsStatus = finalStatus;
                        lastActiveLyricIdx = -1;
                        if (activeTab == TAB_LYRICS) renderTab();
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (currentTrack != null && currentTrack.id.equals(id)) {
                        lyricsStatus = "Lyrics unavailable: " + e.getMessage();
                        if (activeTab == TAB_LYRICS) renderTab();
                    }
                });
            }
        });
    }

    // --- Local MediaStore scanner ---

    private void requestAndScanLocalMusic() {
        String perm = Build.VERSION.SDK_INT >= 33
            ? Manifest.permission.READ_MEDIA_AUDIO
            : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_AUDIO_PERM);
            return;
        }
        scanLocalMusic();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERM && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            scanLocalMusic();
        } else {
            Toast.makeText(this, "Audio permission denied", Toast.LENGTH_SHORT).show();
        }
    }

    private void scanLocalMusic() {
        ioPool.execute(() -> {
            List<TrackItem> found = new ArrayList<>();
            String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.MIME_TYPE
            };
            try (Cursor c = getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                proj,
                MediaStore.Audio.Media.IS_MUSIC + "!= 0",
                null,
                MediaStore.Audio.Media.DATE_ADDED + " DESC"
            )) {
                if (c != null) {
                    int idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID);
                    int tCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE);
                    int aCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST);
                    int alCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM);
                    int dCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION);
                    int mCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE);
                    while (c.moveToNext() && found.size() < 200) {
                        long id = c.getLong(idCol);
                        Uri uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id);
                        String mime = c.getString(mCol);
                        String fmt = (mime != null && mime.contains("flac")) ? "FLAC Lossless" : "Local Audio";
                        found.add(new TrackItem(
                            "loc_" + id,
                            c.getString(tCol),
                            c.getString(aCol),
                            c.getString(alCol),
                            uri.toString(),
                            "",
                            fmt,
                            c.getLong(dCol),
                            true
                        ));
                    }
                }
            } catch (Exception ignored) {}
            mainHandler.post(() -> {
                localTracks.clear();
                localTracks.addAll(found);
                Toast.makeText(this, "Found " + found.size() + " local tracks", Toast.LENGTH_SHORT).show();
                if (activeTab == TAB_LIBRARY) renderTab();
            });
        });
    }

    // --- UI helpers ---

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private GradientDrawable roundRect(int fill, int stroke, int strokePx, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokePx > 0) d.setStroke(strokePx, stroke);
        return d;
    }

    private TextView text(String value, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(value);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private TextView pillButton(String label, boolean active, View.OnClickListener onClick) {
        TextView b = text(label, 12.5f, active ? colBg : colText, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(roundRect(active ? colPrimary : colSurfaceHigh, colBorder, active ? 0 : 1, 18));
        b.setOnClickListener(onClick);
        return b;
    }

    private String fmtMs(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000L;
        return String.format(Locale.US, "%d:%02d", s / 60L, s % 60L);
    }

    // --- Shell layout ---

    private void buildShell() {
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);
        rootLayout.setBackgroundColor(colBg);
        rootLayout.setFitsSystemWindows(true);

        // Header
        headerLayout = new LinearLayout(this);
        headerLayout.setOrientation(LinearLayout.HORIZONTAL);
        headerLayout.setGravity(Gravity.CENTER_VERTICAL);
        headerLayout.setPadding(dp(16), dp(12), dp(16), dp(12));
        headerLayout.setBackgroundColor(colSurface);

        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams brandLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        brand.setLayoutParams(brandLp);
        brand.addView(text("EUPHONIA", 19f, colPrimary, true));
        brand.addView(text("RESONANCE   /   0.3.0", 11f, colMuted, false));
        headerLayout.addView(brand);

        TextView themeBtn = pillButton(BloodBridge.THEME_NAMES[themeIdx], false, v -> {
            themeIdx = (themeIdx + 1) % 3;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(KEY_THEME, themeIdx).apply();
            loadThemeFromBlood();
            buildShell();
            setContentView(rootLayout);
            renderTab();
        });
        headerLayout.addView(themeBtn);
        rootLayout.addView(headerLayout);

        // Content container
        contentFrame = new FrameLayout(this);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        );
        rootLayout.addView(contentFrame, contentLp);

        // Mini-player bar
        miniPlayerLayout = new LinearLayout(this);
        miniPlayerLayout.setOrientation(LinearLayout.HORIZONTAL);
        miniPlayerLayout.setGravity(Gravity.CENTER_VERTICAL);
        miniPlayerLayout.setPadding(dp(14), dp(10), dp(14), dp(10));
        miniPlayerLayout.setBackground(roundRect(colSurfaceHigh, colBorder, 1, 14));
        LinearLayout.LayoutParams mpLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        mpLp.setMargins(dp(10), dp(4), dp(10), dp(4));
        miniPlayerLayout.setLayoutParams(mpLp);
        miniPlayerLayout.setOnClickListener(v -> {
            activeTab = TAB_HOME;
            renderTab();
        });

        LinearLayout mpMeta = new LinearLayout(this);
        mpMeta.setOrientation(LinearLayout.VERTICAL);
        mpMeta.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        miniTitleTv = text("Nothing playing", 13.5f, colText, true);
        miniTitleTv.setSingleLine(true);
        miniTitleTv.setEllipsize(TextUtils.TruncateAt.END);
        miniArtistTv = text("Tap Search or play a track", 11.5f, colMuted, false);
        miniArtistTv.setSingleLine(true);
        mpMeta.addView(miniTitleTv);
        mpMeta.addView(miniArtistTv);
        miniPlayerLayout.addView(mpMeta);

        miniPlayTv = pillButton("Play", true, v -> togglePlayPause());
        miniPlayerLayout.addView(miniPlayTv);
        TextView miniNext = pillButton("Next", false, v -> skipNext());
        LinearLayout.LayoutParams mnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mnLp.leftMargin = dp(8);
        miniPlayerLayout.addView(miniNext, mnLp);
        rootLayout.addView(miniPlayerLayout);

        // Bottom navigation
        bottomNavLayout = new LinearLayout(this);
        bottomNavLayout.setOrientation(LinearLayout.HORIZONTAL);
        bottomNavLayout.setPadding(dp(8), dp(8), dp(8), dp(12));
        bottomNavLayout.setBackgroundColor(colSurface);
        rootLayout.addView(bottomNavLayout);

        updateMiniPlayer();
        renderBottomNav();
    }

    private void renderBottomNav() {
        bottomNavLayout.removeAllViews();
        String[] labels = {"Home", "Search", "Lyrics", "Lab", "Library"};
        for (int i = 0; i < labels.length; i++) {
            final int tab = i;
            TextView btn = pillButton(labels[i], activeTab == tab, v -> {
                activeTab = tab;
                renderTab();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            btn.setPadding(0, 0, 0, 0);
            btn.setSingleLine(true);
            bottomNavLayout.addView(btn, lp);
        }
    }

    private void updateMiniPlayer() {
        if (miniTitleTv == null) return;
        if (currentTrack != null) {
            miniTitleTv.setText(currentTrack.title);
            miniArtistTv.setText(currentTrack.artist + (isBuffering ? " · Loading..." : ""));
        }
        miniPlayTv.setText(isPlaying ? "Pause" : "Play");
    }

    private void updatePlaybackTick() {
        if (mediaPlayer == null) return;
        try {
            ResonanceProcessor.Plan playing = processor.active;
            if (playing != null && playing.rate != plan.rate) {
                plan = new ResonanceProcessor.Plan(eqGains, eqEnabled, playing.rate);
                processor.publish(plan);
            }
            if (eqCurveView != null) updateLab();
            int pos = (int)mediaPlayer.getCurrentPosition();
            long duration = mediaPlayer.getDuration();
            int dur = duration == C.TIME_UNSET ? 0 : (int)duration;
            if (heroSeekBar != null && dur > 0) {
                heroSeekBar.setMax(dur);
                heroSeekBar.setProgress(pos);
            }
            if (heroElapsedTv != null) heroElapsedTv.setText(fmtMs(pos));
            if (heroDurationTv != null && dur > 0) heroDurationTv.setText(fmtMs(dur));
            if (heroStatusTv != null) {
                heroStatusTv.setText(isBuffering ? "Buffering..." : (isPlaying ? "Playing" : "Paused"));
            }

            // Sync lyrics using Blood's native active-line lookup (`euphonia_lrc_active_index`)!
            if (activeTab == TAB_LYRICS && lyricTimestamps.length > 0 && lyricTimestamps[0] >= 0) {
                int idx = BloodBridge.lrcActiveIndex(lyricTimestamps, pos);
                if (idx != lastActiveLyricIdx) {
                    lastActiveLyricIdx = idx;
                    for (int i = 0; i < lyricLineViews.size(); i++) {
                        TextView tv = lyricLineViews.get(i);
                        boolean active = (i == idx);
                        tv.setTextColor(active ? colPrimary : colMuted);
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, active ? 20f : 15f);
                        tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                        if (active && lyricsScroll != null) {
                            int targetY = Math.max(0, tv.getTop() - dp(120));
                            lyricsScroll.smoothScrollTo(0, targetY);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void renderTab() {
        renderBottomNav();
        contentFrame.removeAllViews();
        heroSeekBar = null;
        heroElapsedTv = null;
        heroDurationTv = null;
        heroStatusTv = null;
        heroPlayBtnTv = null;
        heroArtIv = null;
        eqCurveView = null;
        eqStatus = eqTitle = selectedPreset = customChip = null;
        java.util.Arrays.fill(sliders, null);
        java.util.Arrays.fill(gainLabels, null);
        lyricsScroll = null;
        lyricLineViews.clear();

        switch (activeTab) {
            case TAB_HOME: contentFrame.addView(buildHomeView()); break;
            case TAB_SEARCH: contentFrame.addView(buildSearchView()); break;
            case TAB_LYRICS: contentFrame.addView(buildLyricsView()); break;
            case TAB_EQ: contentFrame.addView(buildEqView()); break;
            case TAB_LIBRARY: contentFrame.addView(buildLibraryView()); break;
        }
    }

    private View buildTrackRow(TrackItem t, List<TrackItem> src, int idx) {
        boolean isCur = currentTrack != null && currentTrack.id.equals(t.id);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(12), dp(10));
        row.setBackground(roundRect(isCur ? colSurfaceHigh : colSurface, isCur ? colPrimary : colBorder, isCur ? 2 : 1, 14));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        rlp.bottomMargin = dp(8);
        row.setLayoutParams(rlp);
        row.setOnClickListener(v -> playTrack(t, src, idx));

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tt = text(t.title, 14.5f, isCur ? colPrimary : colText, true);
        tt.setSingleLine(true);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        TextView sub = text(t.artist + " · " + t.formatLabel, 11.5f, colMuted, false);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        meta.addView(tt);
        meta.addView(sub);
        row.addView(meta);

        boolean liked = isLiked(t);
        TextView likeBtn = pillButton(liked ? "♥" : "♡", liked, v -> toggleLike(t));
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(42), dp(36));
        llp.leftMargin = dp(8);
        row.addView(likeBtn, llp);
        return row;
    }

    // --- TAB 1: HOME / NOW PLAYING ---

    private View buildHomeView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(20));

        // Hero Now Playing Card
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(16), dp(16), dp(16), dp(16));
        hero.setBackground(roundRect(colSurfaceHigh, colBorder, 1, 20));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        heroArtIv = new ImageView(this);
        heroArtIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        heroArtIv.setBackground(roundRect(colBg, colBorder, 1, 14));
        if (currentArtwork != null) heroArtIv.setImageBitmap(currentArtwork);
        LinearLayout.LayoutParams artLp = new LinearLayout.LayoutParams(dp(86), dp(86));
        artLp.rightMargin = dp(14);
        topRow.addView(heroArtIv, artLp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String badge = currentTrack != null ? currentTrack.formatLabel : "PCM16";
        info.addView(text(badge + " · EQ: " + (eqEnabled ? tuningName() : "Off"), 11f, colSecondary, true));
        TextView nowTitle = text(currentTrack != null ? currentTrack.title : "Welcome to Euphonia", 19f, colText, true);
        nowTitle.setMaxLines(2);
        nowTitle.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(nowTitle);
        info.addView(text(currentTrack != null ? currentTrack.artist : "Loading live catalog...", 13.5f, colMuted, false));
        heroStatusTv = text(isBuffering ? "Buffering..." : (isPlaying ? "Playing" : "Ready"), 11.5f, colPrimary, true);
        info.addView(heroStatusTv);
        topRow.addView(info);
        hero.addView(topRow);

        heroSeekBar = new SeekBar(this);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        sbLp.topMargin = dp(14);
        heroSeekBar.setLayoutParams(sbLp);
        heroSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && mediaPlayer != null) {
                    try { mediaPlayer.seekTo(p); } catch (Exception ignored) {}
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        hero.addView(heroSeekBar);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        heroElapsedTv = text("0:00", 11f, colMuted, false);
        heroElapsedTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        heroDurationTv = text(currentTrack != null ? fmtMs(currentTrack.durationMs) : "0:00", 11f, colMuted, false);
        times.addView(heroElapsedTv);
        times.addView(heroDurationTv);
        hero.addView(times);

        // Transport controls
        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        clp.topMargin = dp(12);
        controls.setLayoutParams(clp);

        controls.addView(pillButton("Shuf", shuffle, v -> { shuffle = !shuffle; renderTab(); }));
        controls.addView(spacerW(8));
        controls.addView(pillButton("Prev", false, v -> skipPrev()));
        controls.addView(spacerW(8));
        heroPlayBtnTv = pillButton(isPlaying ? "Pause" : "Play", true, v -> togglePlayPause());
        heroPlayBtnTv.setPadding(dp(24), dp(10), dp(24), dp(10));
        controls.addView(heroPlayBtnTv);
        controls.addView(spacerW(8));
        controls.addView(pillButton("Next", false, v -> skipNext()));
        controls.addView(spacerW(8));
        String rpt = repeatMode == 0 ? "Rpt" : (repeatMode == 1 ? "All" : "1");
        controls.addView(pillButton(rpt, repeatMode != 0, v -> { repeatMode = (repeatMode + 1) % 3; renderTab(); }));
        hero.addView(controls);

        col.addView(hero);

        TextView upNext = text("UP NEXT", 12f, colMuted, true);
        upNext.setPadding(dp(4), dp(18), dp(4), dp(8));
        col.addView(upNext);

        if (queue.isEmpty()) {
            col.addView(text("Loading live tracks from catalog...", 13.5f, colMuted, false));
        } else {
            for (int i = 0; i < queue.size(); i++) {
                col.addView(buildTrackRow(queue.get(i), queue, i));
            }
        }

        sv.addView(col);
        return sv;
    }

    private View spacerW(int dpVal) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(dpVal), 1));
        return v;
    }

    // --- TAB 2: SEARCH ---

    private View buildSearchView() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(8));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);

        EditText input = new EditText(this);
        input.setHint("Search songs, artists, albums...");
        input.setHintTextColor(colMuted);
        input.setTextColor(colText);
        input.setSingleLine(true);
        input.setText(lastSearchQuery);
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setBackground(roundRect(colSurface, colBorder, 1, 14));
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        input.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                performSearch(input.getText().toString(), false);
                return true;
            }
            return false;
        });
        bar.addView(input);

        TextView go = pillButton("Search", true, v -> performSearch(input.getText().toString(), false));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.leftMargin = dp(8);
        bar.addView(go, glp);
        col.addView(bar);

        TextView status = text("Live results (" + searchResults.size() + ") — tap any song to play", 12f, colMuted, false);
        status.setPadding(dp(2), dp(10), dp(2), dp(8));
        col.addView(status);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < searchResults.size(); i++) {
            list.addView(buildTrackRow(searchResults.get(i), searchResults, i));
        }
        sv.addView(list);
        col.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    // --- TAB 3: SYNCED LYRICS (LRCLIB + BLOOD PARSER) ---

    private View buildLyricsView() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(12));

        String title = currentTrack != null ? currentTrack.title + " — " + currentTrack.artist : "No track playing";
        col.addView(text(title, 15.5f, colText, true));
        TextView st = text(lyricsStatus, 11.5f, colSecondary, false);
        st.setPadding(0, dp(4), 0, dp(12));
        col.addView(st);

        lyricsScroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, dp(160));
        lyricLineViews.clear();

        if (syncedLyrics.isEmpty()) {
            list.addView(text("Play a track to fetch live millisecond-synced lyrics.", 15f, colMuted, false));
        } else {
            for (LyricEntry entry : syncedLyrics) {
                TextView tv = text(entry.text, 15f, colMuted, false);
                tv.setPadding(dp(4), dp(8), dp(4), dp(8));
                if (entry.timeMs >= 0) {
                    tv.setOnClickListener(v -> {
                        if (mediaPlayer != null) {
                            try { mediaPlayer.seekTo((int) entry.timeMs); } catch (Exception ignored) {}
                        }
                    });
                }
                lyricLineViews.add(tv);
                list.addView(tv);
            }
        }
        lyricsScroll.addView(list);
        col.addView(lyricsScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return col;
    }

    // --- TAB 4: 15-BAND PARAMETRIC EQ (BLOOD RBJ BIQUAD ENGINE) ---

    private View buildEqView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(20));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(text("Audio Lab", 23f, colText, true));
        eqTitle = text(tuningName(), 13f, colSecondary, true);
        info.addView(eqTitle);
        hdr.addView(info);
        hdr.addView(pillButton("A · Dry", !eqEnabled, v -> {
            eqEnabled = false;
            publishEq();
            saveEq();
            renderTab();
        }));
        hdr.addView(spacerW(6));
        hdr.addView(pillButton("B · EQ", eqEnabled, v -> {
            eqEnabled = true;
            publishEq();
            saveEq();
            renderTab();
        }));
        col.addView(hdr);
        eqStatus = text("", 12f, colMuted, false);
        eqStatus.setPadding(0, dp(12), 0, 0);
        col.addView(eqStatus);
        eqCurveView = new EqCurveView(this);
        eqCurveView.setBandEditor((index, delta) -> {
            int next = Math.max(0, Math.min(160, sliders[index].getProgress() + delta));
            editBand(index, next);
        });
        updateLab();
        LinearLayout.LayoutParams cvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(168));
        cvLp.topMargin = dp(12);
        cvLp.bottomMargin = dp(12);
        col.addView(eqCurveView, cvLp);

        // 12 Curated Euphonia presets
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout prow = new LinearLayout(this);
        prow.setOrientation(LinearLayout.HORIZONTAL);
        customChip = pillButton("My preset", custom, v -> {
            if (custom) return;
            restoreCustom();
            saveEq();
            renderTab();
        });
        if (!custom && !getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean("has_custom", false)) {
            customChip.setVisibility(View.GONE);
        }
        LinearLayout.LayoutParams customLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        customLp.rightMargin = dp(8);
        prow.addView(customChip, customLp);
        int pcount = BloodBridge.presetCount();
        for (int p = 0; p < pcount; p++) {
            final int pi = p;
            String pname = (p < BloodBridge.PRESET_NAMES.length) ? BloodBridge.PRESET_NAMES[p] : ("Preset " + p);
            TextView chip = pillButton(pname, !custom && presetIdx == p, v -> {
                if (custom) saveEq();
                presetIdx = pi;
                loadPresetGains(pi);
                saveEq();
                renderTab();
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(8);
            if (presetIdx == p) selectedPreset = chip;
            prow.addView(chip, clp);
        }
        hsv.addView(prow);
        col.addView(hsv);

        TextView bandsHdr = text("15 BANDS    /    ±8 dB    ·    Edits save to My preset", 11.5f, colMuted, true);
        bandsHdr.setPadding(dp(2), dp(14), dp(2), dp(6));
        col.addView(bandsHdr);

        for (int i = 0; i < 15; i++) {
            final int band = i;
            int hz = BloodBridge.bandFreqHz(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(4), dp(10), dp(4));
            row.setBackground(roundRect(colSurface, colBorder, 1, 10));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);

            TextView fTv = text(BloodBridge.bandLabel(hz) + " Hz", 12f, colPrimary, true);
            fTv.setLayoutParams(new LinearLayout.LayoutParams(dp(58), ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(fTv);

            final TextView dbTv = text(String.format(Locale.US, "%+.1f dB", eqGains[i]), 11.5f, colText, false);
            dbTv.setLayoutParams(new LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT));

            SeekBar sb = new SeekBar(this);
            sliders[i] = sb;
            gainLabels[i] = dbTv;
            sb.setContentDescription(hz + " Hz gain");
            sb.setMax(160); // -8.0 .. +8.0 in 0.1 dB steps
            sb.setProgress((int) Math.round((eqGains[i] + 8.0) * 10.0));
            sb.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (!fromUser) return;
                    editBand(band, p);
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {}
            });
            row.addView(sb);
            row.addView(dbTv);
            col.addView(row);
        }

        sv.addView(col);
        return sv;
    }

    // --- TAB 5: LIBRARY (LIKED SONGS + LOCAL MEDIASTORE) ---

    private View buildLibraryView() {
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16), dp(14), dp(16), dp(20));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text("Your Library", 18f, colText, true);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hdr.addView(t);
        hdr.addView(pillButton("Scan Local Music", true, v -> requestAndScanLocalMusic()));
        col.addView(hdr);

        TextView likedHdr = text("LIKED SONGS (" + likedTracks.size() + ")", 12f, colMuted, true);
        likedHdr.setPadding(dp(2), dp(16), dp(2), dp(8));
        col.addView(likedHdr);
        if (likedTracks.isEmpty()) {
            col.addView(text("Tap ♡ on any song to save it here permanently.", 13f, colMuted, false));
        } else {
            for (int i = 0; i < likedTracks.size(); i++) {
                col.addView(buildTrackRow(likedTracks.get(i), likedTracks, i));
            }
        }

        TextView locHdr = text("DEVICE AUDIO (" + localTracks.size() + ")", 12f, colMuted, true);
        locHdr.setPadding(dp(2), dp(18), dp(2), dp(8));
        col.addView(locHdr);
        if (localTracks.isEmpty()) {
            col.addView(text("Tap \"Scan Local Music\" to load MP3, FLAC, and M4A files from your phone.", 13f, colMuted, false));
        } else {
            for (int i = 0; i < localTracks.size(); i++) {
                col.addView(buildTrackRow(localTracks.get(i), localTracks, i));
            }
        }

        sv.addView(col);
        return sv;
    }
}
