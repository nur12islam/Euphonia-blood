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
import android.widget.EditText;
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

import android.content.Intent;
import android.view.inputmethod.InputMethodManager;
import android.view.MotionEvent;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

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
    private static final int TAB_STATS = 5, TAB_PLAYER = 6, TAB_QUEUE = 7;
    private int activeTab = TAB_HOME;
    private final java.util.ArrayDeque<Integer> history = new java.util.ArrayDeque<>();
    private final List<TrackItem> feed = new ArrayList<>(), recent = new ArrayList<>();
    private final String[] moods = {"For you", "Relax", "Workout", "Focus", "Romance", "Party", "Commute"};
    private final String[] queries = {"Hindi indie hits", "Acoustic chill", "Workout music", "Focus instrumental", "Hindi love songs", "Dance hits", "Indie mix"};
    private int mood, feedId, searchId, libraryMode, elapsedTicks;
    private boolean feedLoading, searching, resumed, counted, localSearch;
    private String feedError = "", searchError = "";
    private final ExecutorService artworkPool = Executors.newFixedThreadPool(4);
    private final android.util.LruCache<String, Bitmap> artCache = new android.util.LruCache<String, Bitmap>(16000000) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> pendingArt = new HashSet<>();
    private final java.util.WeakHashMap<ImageView, String> covers = new java.util.WeakHashMap<>();
    private YouTubePane youtube;
    private int videoSeconds;
    private Typeface regular, heavy;
    private ImageView miniPlay, heroPlay;
    private SharedPreferences settings;
    private EditText queryField;
    private float startX, startY;
    private boolean swipeAllowed;
    private static final int[] TABS = {TAB_HOME, TAB_STATS, TAB_LIBRARY};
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
    private String lastSearchQuery = "";

    private int currentIndex = -1;
    private TrackItem currentTrack = null;
    private boolean isPlaying = false;
    private boolean isBuffering = false;
    private boolean shuffle = false;
    private int repeatMode = 0; // 0=Off, 1=All, 2=One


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
    private SeekBar heroSeekBar;
    private TextView heroElapsedTv, heroDurationTv;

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
        settings = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        SharedPreferences prefs = settings;
        Typeface face = getResources().getFont(R.font.google_sans_flex);
        regular = Typeface.create(face, 450, false);
        heavy = Typeface.create(face, 720, false);
        try {
            JSONArray saved = new JSONArray(settings.getString("recent", "[]"));
            for (int i=0; i<saved.length(); i++) recent.add(TrackItem.fromJson(saved.getJSONObject(i)));
        } catch (Exception ignored) {}
        themeIdx = prefs.getInt(KEY_THEME, 0);
        presetIdx = prefs.getInt(KEY_PRESET, 1);
        eqEnabled = prefs.getBoolean("eq_enabled", true);
        if (prefs.getBoolean("eq_custom", false)) restoreCustom();
        else loadPresetGains(presetIdx);
        loadLikedTracks(prefs);
        loadThemeFromBlood();

        rootLayout = column();
        rootLayout.setFitsSystemWindows(true);
        setContentView(rootLayout);
        loadFeed();
        mainHandler.post(ticker);
    }

    @Override
    protected void onDestroy() {
        saveEq();
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        releasePlayer();
        ioPool.shutdownNow();
        artworkPool.shutdownNow();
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
        String label = isYouTube(currentTrack) ? "Blood EQ applies to device audio only" : processor != null && processor.unsupported ? "Bypassed · unsupported PCM format" :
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
        closeVideo();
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
        if (track == null) return;
        if (!track.local && !isYouTube(track)) {
            // Likes stored by the 0.3 preview point at old sample clips.
            localSearch = false;
            lastSearchQuery = track.title + " " + track.artist;
            go(TAB_SEARCH);
            search(lastSearchQuery);
            return;
        }
        if (sourceList != null && sourceList != queue) {
            queue.clear();
            queue.addAll(sourceList);
        }
        releasePlayer();
        currentIndex = index;
        currentTrack = track;
        counted = false;
        videoSeconds = 0;
        isBuffering = true;
        isPlaying = false;
        lastActiveLyricIdx = -1;
        if (!history.isEmpty() && history.peek() == TAB_PLAYER) history.pop();
        if (activeTab != TAB_PLAYER && activeTab != TAB_QUEUE) history.push(activeTab);
        activeTab = TAB_PLAYER;
        if (isYouTube(track)) {
            syncedLyrics.clear();
            lyricTimestamps = new long[0];
            renderTab();
            return;
        }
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
                if (isPlaying) markPlayed();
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

        renderTab();
        fetchLyrics(track);
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) {
            if (currentTrack != null) go(TAB_PLAYER);
            else go(TAB_SEARCH);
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

    private boolean isYouTube(TrackItem item) {
        return item != null && !item.local && item.id.startsWith("yt_") && YouTubeMusic.valid(item.id.substring(3));
    }

    private void markPlayed() {
        if (counted || currentTrack == null) return;
        counted = true;
        recent.removeIf(t -> t.id.equals(currentTrack.id));
        recent.add(0, currentTrack);
        if (recent.size() > 40) recent.remove(recent.size() - 1);
        JSONArray saved = new JSONArray();
        for (TrackItem t : recent) saved.put(t.toJson());
        settings.edit().putString("recent", saved.toString())
            .putInt("plays", settings.getInt("plays", 0) + 1).apply();
    }

    private void loadFeed() {
        feed.clear();
        String cacheKey = "feed_" + mood;
        try {
            JSONArray data = new JSONArray(settings.getString(cacheKey, "[]"));
            for (int i=0; i<data.length(); i++) {
                TrackItem t = TrackItem.fromJson(data.getJSONObject(i));
                if (isYouTube(t)) feed.add(t);
            }
        } catch (Exception ignored) {}
        feedLoading = feed.isEmpty();
        feedError = "";
        int token = ++feedId;
        String query = queries[mood];
        renderTab();
        ioPool.execute(() -> {
            List<TrackItem> result = new ArrayList<>();
            try { result.addAll(YouTubeMusic.search(query)); } catch (Exception ignored) {}
            mainHandler.post(() -> {
                if (isDestroyed() || token != feedId) return;
                feedLoading = false;
                if (!result.isEmpty()) {
                    feed.clear();
                    feed.addAll(result);
                    JSONArray data = new JSONArray();
                    for (TrackItem t : feed) data.put(t.toJson());
                    settings.edit().putString(cacheKey,data.toString()).apply();
                } else if (feed.isEmpty()) feedError = "Couldn’t update your feed.";
                if (activeTab == TAB_HOME) renderTab();
            });
        });
    }

    private void search(String input) {
        lastSearchQuery = input.trim();
        searchResults.clear();
        searchError = "";
        int token = ++searchId;
        String q = lastSearchQuery;
        searching = !q.isEmpty() && !localSearch;
        renderTab();
        if (!searching) return;
        ioPool.execute(() -> {
            List<TrackItem> result = new ArrayList<>();
            String error = "";
            try { result.addAll(YouTubeMusic.search(q)); }
            catch (Exception e) { error = "YouTube Music couldn’t connect. Try again or open YouTube."; }
            String message = error;
            mainHandler.post(() -> {
                if (token != searchId || isDestroyed()) return;
                searching = false;
                searchResults.addAll(result);
                searchError = message;
                if (activeTab == TAB_SEARCH && !localSearch) renderTab();
            });
        });
    }

    private ImageView cover(TrackItem t, int radius) {
        ImageView image = new ImageView(this);
        image.setBackground(roundRect(colSurfaceHigh, 0, 0, radius));
        image.setClipToOutline(true);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImageResource(R.drawable.ic_wave_widget_music);
        image.setColorFilter(colMuted);
        String k = t.local ? t.streamUrl : t.artworkUrl;
        if (TextUtils.isEmpty(k)) return image;
        covers.put(image, k);
        Bitmap cached = artCache.get(k);
        if (cached != null) showCover(image, cached);
        else if (pendingArt.add(k) && !artworkPool.isShutdown()) {
            artworkPool.execute(() -> {
                Bitmap bitmap = null;
                try {
                    if (t.local && Build.VERSION.SDK_INT >= 29) {
                        bitmap = getContentResolver().loadThumbnail(Uri.parse(k), new android.util.Size(400, 400), null);
                    } else if (k.startsWith("https://")) {
                        HttpURLConnection c = (HttpURLConnection)new URL(k).openConnection();
                        try {
                            c.setConnectTimeout(6000);
                            c.setReadTimeout(8000);
                            try (InputStream in = c.getInputStream()) { bitmap = BitmapFactory.decodeStream(in); }
                        } finally { c.disconnect(); }
                    }
                } catch (Exception ignored) {}
                Bitmap result = bitmap;
                mainHandler.post(() -> {
                    pendingArt.remove(k);
                    if (isDestroyed() || result == null) return;
                    artCache.put(k, result);
                    for (java.util.Map.Entry<ImageView,String> entry : covers.entrySet()) {
                        if (k.equals(entry.getValue())) showCover(entry.getKey(), result);
                    }
                });
            });
        }
        return image;
    }

    private void showCover(ImageView view, Bitmap bitmap) {
        view.clearColorFilter();
        view.setImageBitmap(bitmap);
        if ("artwork".equals(view.getTag())) {
            View background = (View)view.getParent();
            if (background == null) return;
            Bitmap chip = Bitmap.createScaledBitmap(bitmap,1,1,true);
            int c = chip.getPixel(0,0);
            int wash = Color.rgb((Color.red(c)+Color.red(colBg)*2)/3,
                (Color.green(c)+Color.green(colBg)*2)/3,(Color.blue(c)+Color.blue(colBg)*2)/3);
            background.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,new int[]{wash,colBg}));
        }
    }

    private void openYouTube(String url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
        catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "Install YouTube or a browser to open this link.", Toast.LENGTH_LONG).show();
        }
    }

    private void closeVideo() {
        if (youtube == null) return;
        youtube.close();
        youtube = null;
        isPlaying = false;
        isBuffering = false;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (youtube != null) youtube.foreground(true);
    }

    @Override protected void onPause() {
        resumed = false;
        if (youtube != null) {
            youtube.foreground(false);
            isPlaying = false;
        }
        super.onPause();
    }

    private String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        conn.setRequestProperty("User-Agent", "Euphonia-blood/0.4.0");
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
                if (activeTab == TAB_LIBRARY || (activeTab == TAB_SEARCH && localSearch)) renderTab();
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
        tv.setTypeface(bold ? heavy : regular);
        return tv;
    }

    private TextView pillButton(String label, boolean active, View.OnClickListener onClick) {
        TextView b = text(label, 12.5f, active ? colBg : colText, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setBackground(roundRect(active ? colPrimary : colSurfaceHigh, 0, 0, 22));
        b.setOnClickListener(onClick);
        return b;
    }

    private String fmtMs(long ms) {
        if (ms < 0) ms = 0;
        long s = ms / 1000L;
        return String.format(Locale.US, "%d:%02d", s / 60L, s % 60L);
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    private LinearLayout.LayoutParams flex() { return new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1); }

    private TextView line(String s, float sp, int color, boolean bold) {
        TextView v = text(s, sp, color, bold);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    private ImageView icon(int res, String description, int tint, View.OnClickListener click) {
        ImageView v = new ImageView(this);
        v.setImageResource(res);
        v.setContentDescription(description);
        v.setColorFilter(tint);
        v.setPadding(dp(12), dp(12), dp(12), dp(12));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        if (click != null) {
            v.setOnClickListener(click);
            v.setBackgroundResource(android.R.drawable.list_selector_background);
        }
        return v;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            startX = event.getX();
            startY = event.getY();
            swipeAllowed = (activeTab == TAB_LIBRARY || activeTab == TAB_STATS || activeTab == TAB_HOME)
                && !inHorizontalList(rootLayout, (int)event.getRawX(), (int)event.getRawY());
        } else if (action == MotionEvent.ACTION_UP && swipeAllowed) {
            float dx = event.getX() - startX;
            if (Math.abs(dx) > dp(70) && Math.abs(dx) > 2 * Math.abs(event.getY()-startY)) {
                int pos = activeTab == TAB_HOME ? 0 : activeTab == TAB_STATS ? 1 : 2;
                int target = pos + (dx > 0 ? -1 : 1);
                if (target >= 0 && target < TABS.length) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(cancel);
                    cancel.recycle();
                    go(TABS[target]);
                    return true;
                }
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private boolean inHorizontalList(View v, int x, int y) {
        if (v == null) return false;
        android.graphics.Rect rect = new android.graphics.Rect();
        if (!v.getGlobalVisibleRect(rect) || !rect.contains(x,y)) return false;
        if (v instanceof HorizontalScrollView) return true;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup)v;
            for (int i=0; i<g.getChildCount(); i++) if (inHorizontalList(g.getChildAt(i),x,y)) return true;
        }
        return false;
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (rootLayout != null) renderTab();
    }

    private void go(int tab) {
        if (tab == activeTab) return;
        if (tab == TAB_HOME || tab == TAB_LIBRARY || tab == TAB_STATS) history.clear();
        else if (!history.isEmpty() && history.peek() == tab) history.pop();
        else history.push(activeTab);
        activeTab = tab;
        renderTab();
    }

    @Override public void onBackPressed() {
        if (!history.isEmpty()) {
            activeTab = history.pop();
            renderTab();
        } else if (activeTab != TAB_HOME) go(TAB_HOME);
        else super.onBackPressed();
    }

    private void settingsSheet() {
        new android.app.AlertDialog.Builder(this).setTitle("Euphonia")
            .setItems(new String[]{"Equalizer", "Teal Lime", "Dark", "AMOLED"}, (d,index) -> {
                if (index == 0) { go(TAB_EQ); return; }
                themeIdx = index - 1;
                settings.edit().putInt(KEY_THEME, themeIdx).apply();
                loadThemeFromBlood();
                renderTab();
            }).show();
    }

    private View header(boolean main) {
        LinearLayout block = column();
        GradientDrawable shape = roundRect(colSurface, 0, 0, 0);
        float r = dp(24);
        shape.setCornerRadii(new float[]{0,0,0,0,r,r,r,r});
        block.setBackground(shape);
        block.setPadding(dp(16), dp(6), dp(12), dp(10));
        LinearLayout bar = row();
        block.addView(bar, MATCH_PARENT, dp(56));
        if (!main) bar.addView(icon(activeTab == TAB_PLAYER ? R.drawable.ic_down : R.drawable.ic_back,
            "Back", colText, v -> onBackPressed()));
        if (activeTab == TAB_SEARCH) {
            queryField = new EditText(this);
            queryField.setSingleLine();
            queryField.setHint(localSearch ? "Search device audio" : "Search YouTube Music…");
            queryField.setText(lastSearchQuery);
            queryField.setSelection(lastSearchQuery.length());
            queryField.setHintTextColor(colMuted);
            queryField.setTextColor(colText);
            queryField.setTextSize(16);
            queryField.setTypeface(regular);
            queryField.setBackground(roundRect(colSurfaceHigh, 0, 0, 24));
            queryField.setPadding(dp(16),0,dp(12),0);
            queryField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            queryField.setOnEditorActionListener((v, action, event) -> {
                if (action != EditorInfo.IME_ACTION_SEARCH && (event == null ||
                    event.getKeyCode() != KeyEvent.KEYCODE_ENTER || event.getAction() != KeyEvent.ACTION_UP)) return false;
                search(v.getText().toString());
                return true;
            });
            bar.addView(queryField, new LinearLayout.LayoutParams(0,dp(48),1));
            bar.addView(icon(R.drawable.ic_search, "Search", colText, v -> search(queryField.getText().toString())));
        } else {
            String title = new String[]{"Home","Search","Lyrics","Audio Lab","Library","Statistics","Now playing","Queue"}[activeTab];
            TextView heading = line(title, main ? 28 : 19, colText, true);
            heading.setPadding(dp(4),0,0,0);
            bar.addView(heading, flex());
            if (main) {
                bar.addView(icon(R.drawable.ic_search, "Search", colText, v -> go(TAB_SEARCH)));
                ImageView avatar = icon(R.drawable.ic_user, "Settings and equalizer", colPrimary, v -> settingsSheet());
                avatar.setPadding(dp(9),dp(9),dp(9),dp(9));
                avatar.setBackground(roundRect(colSurfaceHigh, colPrimary, dp(1), 24));
                bar.addView(avatar, dp(40), dp(40));
            } else if (activeTab == TAB_PLAYER) {
                bar.addView(icon(R.drawable.ic_library, "Queue", colText, v -> go(TAB_QUEUE)));
            }
        }
        if (activeTab == TAB_HOME) block.addView(chips(moods, mood, i -> { mood = i; loadFeed(); }));
        if (activeTab == TAB_SEARCH) block.addView(chips(new String[]{"YouTube Music","Local"}, localSearch?1:0,
            i -> {localSearch=i==1; search(queryField.getText().toString());}));
        return block;
    }

    private View chips(String[] labels, int selected, java.util.function.IntConsumer change) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout items = row();
        scroll.addView(items);
        for (int i=0; i<labels.length; i++) {
            int pos = i;
            TextView chip = pillButton(labels[i], selected==i, v -> change.accept(pos));
            chip.setMinHeight(dp(38));
            items.addView(chip);
            items.addView(spacerW(8));
            if (selected == i) scroll.post(() -> scroll.scrollTo(Math.max(0,chip.getLeft()-dp(84)),0));
        }
        return scroll;
    }

    private View dock() {
        LinearLayout bar = row();
        bar.setBackground(roundRect(colSurface, 0, 0, 36));
        bar.setPadding(dp(6),dp(6),dp(6),dp(6));
        int[] icons = {R.drawable.ic_home, R.drawable.ic_stats, R.drawable.ic_library};
        String[] names = {"Feed","Stats","Library"};
        for (int i=0;i<TABS.length;i++) {
            int tab = TABS[i];
            boolean selected = activeTab == tab;
            LinearLayout slot = row();
            slot.setGravity(Gravity.CENTER);
            slot.setContentDescription(names[i]);
            slot.setOnClickListener(v -> go(tab));
            if (selected) slot.setBackground(roundRect(colPrimary, 0, 0, 32));
            slot.addView(icon(icons[i], null, selected ? colBg : colMuted, null));
            if (selected) {
                slot.addView(line(names[i],14,colBg,true));
                slot.addView(spacerW(14));
            }
            bar.addView(slot, new LinearLayout.LayoutParams(0,dp(50),selected?1.8f:1f));
        }
        return bar;
    }

    private void updateMiniPlayer() {
        for (ImageView button : new ImageView[]{miniPlay, heroPlay}) {
            if (button == null) continue;
            button.setImageResource(isPlaying ? R.drawable.ic_widget_pause : R.drawable.ic_widget_play);
            button.setContentDescription(isPlaying ? "Pause" : "Play");
        }
    }

    private View mini() {
        LinearLayout bar = row();
        bar.setBackground(roundRect(colSurfaceHigh,0,0,48));
        bar.setPadding(dp(10),dp(8),dp(6),dp(8));
        bar.setOnClickListener(v -> go(TAB_PLAYER));
        bar.addView(cover(currentTrack,32),dp(52),dp(52));
        LinearLayout info = column();
        info.setPadding(dp(12),0,dp(4),0);
        info.addView(line(currentTrack.title,15,colText,true));
        info.addView(line(currentTrack.artist,13,colMuted,false));
        bar.addView(info,flex());
        miniPlay = icon(R.drawable.ic_widget_play, "Play", colBg, v -> togglePlayPause());
        miniPlay.setBackground(roundRect(colPrimary,0,0,30));
        bar.addView(miniPlay);
        bar.addView(icon(R.drawable.ic_widget_skip_next, "Next", colText,v -> skipNext()));
        updateMiniPlayer();
        return bar;
    }

    private void updatePlaybackTick() {
        if (isPlaying && ++elapsedTicks == 4) {
            elapsedTicks = 0;
            settings.edit().putLong("seconds", settings.getLong("seconds", 0) + 1).apply();
        }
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
                        tv.setTypeface(active ? heavy : regular);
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
        if (isDestroyed()) return;
        closeVideo();
        if (queryField != null && queryField.hasFocus()) {
            ((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(queryField.getWindowToken(), 0);
        }
        rootLayout.removeAllViews();
        rootLayout.setGravity(Gravity.CENTER_HORIZONTAL);
        rootLayout.setBackgroundColor(colBg);
        queryField = null;
        miniPlay = heroPlay = null;
        heroElapsedTv = heroDurationTv = null;
        heroSeekBar = null;
        eqCurveView = null;
        eqStatus = eqTitle = selectedPreset = customChip = null;
        java.util.Arrays.fill(sliders, null);
        java.util.Arrays.fill(gainLabels, null);
        lyricLineViews.clear();
        lyricsScroll = null;
        lastActiveLyricIdx = -1;
        boolean main = activeTab == TAB_HOME || activeTab == TAB_LIBRARY || activeTab == TAB_STATS;
        int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(860));
        rootLayout.addView(header(main), width, WRAP_CONTENT);
        View page;
        switch (activeTab) {
            case TAB_PLAYER: page = player(); break;
            case TAB_LYRICS: page = buildLyricsView(); break;
            case TAB_EQ: page = buildEqView(); break;
            default:
                ScrollView scroll = new ScrollView(this);
                scroll.setVerticalScrollBarEnabled(false);
                LinearLayout body = column();
                body.setPadding(dp(16),dp(8),dp(16),dp(16));
                scroll.addView(body);
                if (activeTab == TAB_HOME) home(body);
                else if (activeTab == TAB_STATS) stats(body);
                else if (activeTab == TAB_LIBRARY) library(body);
                else if (activeTab == TAB_SEARCH) results(body);
                else tracks(body,queue);
                page = scroll;
        }
        rootLayout.addView(page,new LinearLayout.LayoutParams(width,0,1));
        if (currentTrack != null && activeTab != TAB_PLAYER) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.min(dp(680),width-dp(28)),WRAP_CONTENT);
            lp.setMargins(0,dp(4),0,dp(8));
            rootLayout.addView(mini(),lp);
        }
        if (main) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.min(dp(380),width-dp(32)),WRAP_CONTENT);
            lp.setMargins(0,dp(4),0,dp(12));
            rootLayout.addView(dock(),lp);
        }
        if (activeTab != TAB_PLAYER && activeTab != TAB_EQ) {
            page.setTranslationY(dp(6));
            page.animate().translationY(0).setDuration(160).start();
        }
    }

    private View spacerW(int value) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(value),1));
        return v;
    }

    private void section(LinearLayout body, String title) {
        TextView t = text(title,22,colText,true);
        t.setPadding(0,dp(16),0,dp(10));
        body.addView(t);
    }

    private void hint(LinearLayout body, String message) {
        TextView label = text(message,14,colMuted,false);
        label.setPadding(0,dp(12),0,dp(16));
        body.addView(label);
    }

    private ImageView likeButton(TrackItem t) {
        boolean liked = isLiked(t);
        ImageView heart = icon(liked ? R.drawable.ic_wave_widget_favorite_filled : R.drawable.ic_wave_widget_favorite,
            liked ? "Remove from liked songs" : "Like song", liked ? colPrimary : colText, null);
        heart.setOnClickListener(v -> {
            toggleLike(t);
            boolean now = isLiked(t);
            heart.setImageResource(now ? R.drawable.ic_wave_widget_favorite_filled : R.drawable.ic_wave_widget_favorite);
            heart.setContentDescription(now ? "Remove from liked songs" : "Like song");
            heart.setColorFilter(now ? colPrimary : colText);
            if (activeTab == TAB_LIBRARY && libraryMode == 0) renderTab();
        });
        return heart;
    }

    private View trackRow(List<TrackItem> list, int index) {
        TrackItem t = list.get(index);
        boolean active = currentTrack != null && t.id.equals(currentTrack.id);
        LinearLayout tile = row();
        tile.setPadding(dp(6),dp(5),0,dp(5));
        if (active) tile.setBackground(roundRect(colSurfaceHigh,0,0,14));
        tile.addView(cover(t,4),dp(64),dp(64));
        LinearLayout info = column();
        info.setPadding(dp(12),0,dp(4),0);
        info.addView(line(t.title,16,active ? colPrimary : colText,true));
        String duration = t.durationMs > 0 ? "  ·  " + fmtMs(t.durationMs) : "";
        info.addView(line(t.artist + duration,13,colMuted,false));
        tile.addView(info, flex());
        tile.addView(likeButton(t));
        tile.setOnClickListener(v -> playTrack(t,list,index));
        return tile;
    }

    private void tracks(LinearLayout body, List<TrackItem> list) {
        for (int i=0; i<list.size(); i++) body.addView(trackRow(list,i));
    }

    private void shelf(LinearLayout body, List<TrackItem> list, int start) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout items = row();
        int size = Math.min(184, Math.round(getResources().getConfiguration().screenWidthDp * .414f));
        for (int i=start; i<Math.min(start+10,list.size()); i++) {
            TrackItem t = list.get(i);
            int index = i;
            LinearLayout tile = column();
            tile.addView(cover(t,14),dp(size),dp(size));
            TextView name = line(t.title,15,colText,true);
            name.setPadding(0,dp(8),0,0);
            tile.addView(name);
            tile.addView(line(t.artist,13,colMuted,false));
            tile.setOnClickListener(v -> playTrack(t,list,index));
            items.addView(tile,dp(size),WRAP_CONTENT);
            items.addView(spacerW(12));
        }
        scroll.addView(items);
        body.addView(scroll);
    }

    private void home(LinearLayout body) {
        if (!recent.isEmpty() && mood == 0) {
            section(body,"Jump back in");
            shelf(body,recent,0);
        }
        section(body,"Quick picks");
        if (feedLoading) {
            body.addView(new android.widget.ProgressBar(this), dp(40),dp(40));
            hint(body,"Finding songs on YouTube Music…");
        } else if (!feedError.isEmpty()) {
            hint(body,feedError);
            body.addView(pillButton("Retry",true,v -> loadFeed()));
            section(body,"Your music");
            body.addView(pillButton("Browse library",false,v -> go(TAB_LIBRARY)));
        } else {
            HorizontalScrollView scroll = new HorizontalScrollView(this);
            scroll.setHorizontalScrollBarEnabled(false);
            LinearLayout groups = row();
            int w = Math.min(dp(390), (int)(getResources().getDisplayMetrics().widthPixels * .89f));
            for (int i=0; i<Math.min(9,feed.size()); i+=3) {
                LinearLayout group = column();
                for (int j=i; j<Math.min(feed.size(),i+3); j++) group.addView(trackRow(feed,j));
                groups.addView(group,w,WRAP_CONTENT);
                groups.addView(spacerW(8));
            }
            scroll.addView(groups);
            body.addView(scroll);
            if (feed.size()>9) {
                section(body,"Discover new music");
                shelf(body,feed,9);
            }
            hint(body,"YouTube Music");
        }
    }

    private void library(LinearLayout body) {
        body.addView(chips(new String[]{"Liked songs","Device audio","Recent"},libraryMode,i -> {
            libraryMode = i;
            renderTab();
            if (i==1 && localTracks.isEmpty()) requestAndScanLocalMusic();
        }));
        List<TrackItem> list = libraryMode == 0 ? likedTracks : libraryMode == 1 ? localTracks : recent;
        section(body,list.size() + (list.size()==1 ? " track" : " tracks"));
        if (libraryMode == 1) body.addView(pillButton("Scan device",true,v -> requestAndScanLocalMusic()));
        else if (list.isEmpty()) hint(body,libraryMode == 0 ? "Tap a heart to save a song here." : "Your recent songs will appear here.");
        tracks(body,list);
    }

    private void stats(LinearLayout body) {
        long seconds = settings.getLong("seconds",0);
        LinearLayout banner = row();
        banner.addView(line("Guest",16,colText,true),flex());
        banner.addView(line(String.format(Locale.US,"%dh %02dm listened",seconds/3600,(seconds/60)%60),14,colSecondary,true));
        body.addView(banner,MATCH_PARENT,dp(50));
        LinearLayout panel = column();
        panel.setPadding(dp(22),dp(20),dp(22),dp(22));
        panel.setBackground(roundRect(colSurface,0,0,28));
        panel.addView(text("Plays",16,colMuted,true));
        panel.addView(text(String.valueOf(settings.getInt("plays",0)),52,colPrimary,true));
        Set<String> artists = new HashSet<>(), albums = new HashSet<>();
        for (TrackItem t : recent) {
            artists.add(t.artist);
            if (!TextUtils.isEmpty(t.album)) albums.add(t.album);
        }
        LinearLayout values = row();
        int[] totals = {recent.size(),artists.size(),albums.size()};
        String[] labels = {"Tracks","Artists","Albums"};
        for (int i=0;i<3;i++) {
            LinearLayout cell = column();
            cell.addView(line(String.valueOf(totals[i]),24,colText,true));
            cell.addView(line(labels[i],13,colMuted,false));
            values.addView(cell,flex());
        }
        panel.addView(values);
        body.addView(panel);
        section(body,"Recent");
        if (recent.isEmpty()) hint(body,"Play a song to start your listening history.");
        tracks(body,recent);
    }

    private void results(LinearLayout body) {
        if (localSearch) {
            if (localTracks.isEmpty()) body.addView(pillButton("Scan device",true,v -> requestAndScanLocalMusic()));
            List<TrackItem> matching = new ArrayList<>();
            for (TrackItem t : localTracks) {
                if ((t.title+" "+t.artist).toLowerCase(Locale.ROOT).contains(lastSearchQuery.toLowerCase(Locale.ROOT))) matching.add(t);
            }
            tracks(body,matching);
            return;
        }
        if (lastSearchQuery.isEmpty()) {
            section(body,"Explore");
            hint(body,"Search for a song or artist, or paste a YouTube link.");
            for (String q : queries) {
                TextView choice = line(q,16,colText,false);
                choice.setGravity(Gravity.CENTER_VERTICAL);
                choice.setOnClickListener(v -> search(q));
                body.addView(choice,MATCH_PARENT,dp(48));
            }
        } else if (searching) {
            hint(body,"Searching YouTube Music…");
        } else if (searchResults.isEmpty()) {
            hint(body, searchError.isEmpty() ? "No songs found." : searchError);
            body.addView(pillButton("Search on YouTube",true,v -> openYouTube(
                "https://www.youtube.com/results?search_query=" + Uri.encode(lastSearchQuery))));
        } else {
            section(body,"Songs");
            tracks(body,searchResults);
        }
    }

    private View player() {
        ScrollView view = new ScrollView(this);
        LinearLayout body = column();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(16),dp(16),dp(16),dp(24));
        view.addView(body);
        TrackItem t = currentTrack;
        if (t == null) return view;
        boolean online = isYouTube(t);
        int w = Math.min(dp(540),getResources().getDisplayMetrics().widthPixels-dp(32));
        if (online) {
            TextView status = text("YouTube",13,colMuted,false);
            if (w >= dp(200) && getResources().getDisplayMetrics().heightPixels >= dp(320)) {
                try {
                    youtube = new YouTubePane(this,t.id.substring(3),videoSeconds,(state,seconds) -> {
                        videoSeconds = Math.max(0,seconds);
                        isPlaying = state == 1;
                        isBuffering = state == 3;
                        if (isPlaying) markPlayed();
                        if (state <= -1000) status.setText("Playback unavailable here. Try YouTube.");
                        if (state == 0 && resumed && youtube != null) {
                            videoSeconds = 0;
                            if (repeatMode == 2) playTrack(t,queue,currentIndex);
                            else if (repeatMode == 1 || currentIndex+1<queue.size() || shuffle) skipNext();
                        }
                    });
                    body.addView(youtube,w,Math.max(dp(204),w*9/16));
                    if (resumed) youtube.foreground(true);
                } catch (RuntimeException unavailable) { status.setText("WebView unavailable. Open in YouTube."); }
            } else status.setText("Open YouTube for a larger player.");
            body.addView(status,MATCH_PARENT,dp(30));
        } else {
            int side = Math.min(w,Math.max(dp(196), (int)(getResources().getDisplayMetrics().heightPixels*.43)));
            ImageView art = cover(t,22);
            art.setTag("artwork");
            body.addView(art,side,side);
            Bitmap ready = artCache.get(t.streamUrl);
            if (ready != null) showCover(art,ready);
        }
        LinearLayout title = row();
        LinearLayout info = column();
        info.addView(line(t.title,23,colText,true));
        info.addView(line(t.artist,16,colMuted,false));
        title.addView(info,flex());
        title.addView(likeButton(t));
        body.addView(title,MATCH_PARENT,dp(88));
        if (!online) {
            heroSeekBar = new SeekBar(this);
            heroSeekBar.setContentDescription("Seek");
            heroSeekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(colPrimary));
            heroSeekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(colPrimary));
            heroSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar v,int p,boolean user) { if (user && mediaPlayer != null) mediaPlayer.seekTo(p); }
                @Override public void onStartTrackingTouch(SeekBar v) {}
                @Override public void onStopTrackingTouch(SeekBar v) {}
            });
            body.addView(heroSeekBar,MATCH_PARENT,dp(40));
            LinearLayout times = row();
            heroElapsedTv = line("0:00",12,colMuted,false);
            heroDurationTv = line(fmtMs(t.durationMs),12,colMuted,false);
            times.addView(heroElapsedTv,flex());
            times.addView(heroDurationTv);
            body.addView(times);
        }
        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        ImageView shuffleBtn = icon(R.drawable.ic_widget_shuffle,"Shuffle",shuffle ? colPrimary : colMuted,v -> {
            shuffle = !shuffle;
            ((ImageView)v).setColorFilter(shuffle ? colPrimary : colMuted);
        });
        controls.addView(shuffleBtn);
        controls.addView(icon(R.drawable.ic_widget_skip_previous,"Previous",colText,v -> skipPrev()),dp(56),dp(56));
        if (online) {
            TextView link = pillButton("Open in YouTube",true,v -> openYouTube(t.streamUrl));
            link.setPadding(dp(6),0,dp(6),0);
            controls.addView(link,new LinearLayout.LayoutParams(Math.max(dp(82),Math.min(dp(160),w-dp(208))),dp(52)));
        } else {
            heroPlay = icon(R.drawable.ic_widget_play,"Play",colBg,v -> togglePlayPause());
            heroPlay.setBackground(roundRect(colPrimary,0,0,34));
            controls.addView(heroPlay,dp(84),dp(68));
            updateMiniPlayer();
        }
        controls.addView(icon(R.drawable.ic_widget_skip_next,"Next",colText,v -> skipNext()),dp(56),dp(56));
        controls.addView(icon(repeatMode==2 ? R.drawable.ic_widget_repeat_one : R.drawable.ic_widget_repeat,
            "Repeat",repeatMode==0 ? colMuted : colPrimary,v -> {
                repeatMode = (repeatMode+1)%3;
                ImageView button = (ImageView)v;
                button.setImageResource(repeatMode==2 ? R.drawable.ic_widget_repeat_one : R.drawable.ic_widget_repeat);
                button.setColorFilter(repeatMode==0 ? colMuted : colPrimary);
            }));
        body.addView(controls,MATCH_PARENT,dp(92));
        if (!online) {
            LinearLayout actions = row();
            actions.addView(pillButton("Lyrics",false,v -> go(TAB_LYRICS)));
            actions.addView(spacerW(12));
            actions.addView(pillButton("Equalizer",false,v -> go(TAB_EQ)));
            body.addView(actions);
        }
        return view;
    }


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
        info.addView(text("Equalizer", 21f, colText, true));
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
            row.setBackground(roundRect(colSurface, 0, 0, 16));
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
            sb.setMinimumHeight(dp(44));
            sb.setProgressTintList(android.content.res.ColorStateList.valueOf(colPrimary));
            sb.setThumbTintList(android.content.res.ColorStateList.valueOf(colPrimary));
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

}
