package com.jjmovies.tv;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Base64;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONArray;
import org.json.JSONObject;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.NetworkInterface;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VlcPlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO_URL = "video_url";
    public static final String EXTRA_SAVER_URL = "saver_url";
    public static final String EXTRA_AUDIO_TRACKS_JSON = "audio_tracks_json";
    public static final String EXTRA_VIDEO_TITLE = "video_title";
    public static final String EXTRA_SERIES_TITLE = "series_title";
    public static final String EXTRA_SERIES_EPISODES_JSON = "series_episodes_json";
    public static final String EXTRA_CURRENT_EPISODE_ID = "current_episode_id";
    public static final String EXTRA_REFERER = "video_referer";
    public static final String EXTRA_USER_AGENT = "video_ua";

    private static final String STREAM_DECODE_KEY = "JJ_TV_SECRET_2026_X9";

    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final String DEFAULT_REFERER = "https://jj-movies.pages.dev/";

    private static final String PREFS_NAME = "jj_tv_vlc_prefs";
    private static final String KEY_SUB_SIZE = "sub_rel_fontsize";
    private static final String KEY_DOLBY_PASSTHROUGH = "dolby_passthrough_enabled";

    private static final int[] SUB_SIZE_VALUES = { 22, 16, 13, 10 };
    private static final String[] SUB_SIZE_LABELS = { "Small", "Normal", "Large", "XL" };

    private static final float[] SPEED_VALUES = { 0.75f, 1.0f, 1.25f, 1.5f, 2.0f };
    private static final String[] SPEED_LABELS = { "0.75x", "1x", "1.25x", "1.5x", "2x" };

    private static class QualityOption {
        final String shortLabel;
        final String subLabel;
        final String url;
        final String streamInfLine;
        final int height;
        final boolean isAuto;
        final boolean isDirect;

        QualityOption(String shortLabel, String subLabel, String url, String streamInfLine, int height, boolean isAuto, boolean isDirect) {
            this.shortLabel = shortLabel;
            this.subLabel = subLabel;
            this.url = url;
            this.streamInfLine = streamInfLine;
            this.height = height;
            this.isAuto = isAuto;
            this.isDirect = isDirect;
        }
    }

    private static class ExternalAudioTrack {
        final String label;
        final String url;
        boolean attached = false;
        int assignedTrackId = Integer.MIN_VALUE;

        ExternalAudioTrack(String label, String url) {
            this.label = label;
            this.url = url;
        }
    }

    private static class SeriesEpisodeItem {
        final String id;
        final int season;
        final int episode;
        final String title;
        final String stream1;
        final String stream2;

        SeriesEpisodeItem(String id, int season, int episode, String title, String stream1, String stream2) {
            this.id = id;
            this.season = season;
            this.episode = episode;
            this.title = title;
            this.stream1 = stream1;
            this.stream2 = stream2;
        }
    }

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private VLCVideoLayout videoLayout;
    private RelativeLayout controlsOverlay;
    private LinearLayout loadingBrandContainer;
    private TextView tvLoadingSub, tvGestureHud;
    private SeekBar seekBar;
    private TextView tvCurrentTime, tvTotalTime, tvTitle, btnQuality;
    private ImageButton btnPlayPause;
    private AudioManager audioManager;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private String masterVideoUrl = "";
    private String activePlayUrl = "";
    private String activeReferer = DEFAULT_REFERER;
    private String activeUserAgent = DEFAULT_UA;
    private String movieDisplayTitle = "JJ Movies TV";
    private String resumePrefsKey = "";

    private final List<QualityOption> qualityOptions = new ArrayList<>();
    private final List<String> resolvedAudioMediaLines = new ArrayList<>();
    private final List<ExternalAudioTrack> externalAudioTracks = new ArrayList<>();
    private final List<String> overrideAudioLabels = new ArrayList<>();
    private final List<SeriesEpisodeItem> seriesEpisodes = new ArrayList<>();
    private final Set<Integer> trackIdsBeforeSlave = new HashSet<>();

    private String seriesBaseTitle = "";
    private int currentEpisodeIndex = -1;

    private int selectedQualityIndex = 0;
    private int activeExternalAudioIndex = -1;
    private int pendingSlaveTrackIndex = -1;
    private int playlistToggle = 0;

    private int currentSubFontSize = 16;
    private boolean dolbyPassthroughEnabled = true;
    private int speedIndex = 1;
    private boolean isUserSeeking = false;
    private boolean controlsVisible = true;
    private boolean pausedByLifecycle = false;
    private boolean isActivityFinished = false;
    private long lastSavedPositionMs = 0L;
    private String pendingBufferText = "Buffering...";

    private boolean userLockedAudio = false;
    private int lastAudioTrackId = Integer.MIN_VALUE;
    private int lastAudioTrackIndex = -1;
    private String lastAudioTrackName = "";
    private boolean lastAudioDisabled = false;

    private int lastSpuTrackId = Integer.MIN_VALUE;
    private int lastSpuTrackIndex = -1;
    private String lastSpuTrackName = "";
    private boolean lastSpuDisabled = false;

    private int aspectMode = 0;

    private long pendingResumeMs = 0L;
    private int pendingAudioId = Integer.MIN_VALUE;
    private int pendingSpuId = Integer.MIN_VALUE;
    private boolean pendingResumeCheck = false;
    private boolean pendingAudioRestore = false;
    private boolean pendingSpuRestore = false;

    private long dpadSeekTargetMs = -1L;
    private final Runnable commitDpadSeekRunnable = new Runnable() {
        @Override
        public void run() {
            if (mediaPlayer != null && !isActivityFinished && dpadSeekTargetMs >= 0L) {
                long target = dpadSeekTargetMs;
                dpadSeekTargetMs = -1L;
                safeSeekTo(target);
            }
        }
    };

    private final MediaPlayer.ScaleType[] scaleTypes = {
        MediaPlayer.ScaleType.SURFACE_BEST_FIT,
        MediaPlayer.ScaleType.SURFACE_FILL,
        MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
        MediaPlayer.ScaleType.SURFACE_16_9
    };
    private final String[] scaleNames = { "Best Fit", "Fill Screen", "Zoom / Crop", "16:9" };

    private final Runnable hideControlsRunnable = () -> {
        if (controlsOverlay != null && mediaPlayer != null && mediaPlayer.isPlaying()) {
            controlsOverlay.setVisibility(View.GONE);
            controlsVisible = false;
            hideSystemUi();
        }
    };

    private final Runnable hideHudRunnable = () -> {
        if (tvGestureHud != null) tvGestureHud.setVisibility(View.GONE);
    };

    private final Runnable hideBrandAfterSeekRunnable = () -> {
        if (loadingBrandContainer != null && mediaPlayer != null && mediaPlayer.isPlaying()) {
            loadingBrandContainer.setVisibility(View.GONE);
        }
    };

    private final Runnable showBufferingDelayedRunnable = () -> {
        if (!isActivityFinished && loadingBrandContainer != null) {
            if (tvLoadingSub != null) tvLoadingSub.setText(pendingBufferText);
            loadingBrandContainer.setVisibility(View.VISIBLE);
        }
    };

    private final Runnable clearPendingTrackRestoreRunnable = () -> {
        pendingAudioRestore = false;
        pendingSpuRestore = false;
    };

    private final Runnable progressUpdater = new Runnable() {
        @Override
        public void run() {
            if (!isActivityFinished && mediaPlayer != null && !isUserSeeking && dpadSeekTargetMs < 0L) {
                try {
                    long total = mediaPlayer.getLength();
                    long current = mediaPlayer.getTime();
                    if (total > 0) {
                        seekBar.setMax((int) total);
                        seekBar.setKeyProgressIncrement(10000);
                        seekBar.setProgress((int) Math.max(0, current));
                        tvCurrentTime.setText(formatTime(current));
                        tvTotalTime.setText(formatTime(total));
                    }
                    if (current > 3000L && (total <= 0L || current < total - 8000L)) {
                        saveWatchPosition(current, total);
                    }
                    if (!lastAudioDisabled && mediaPlayer.isPlaying() && mediaPlayer.getAudioTrack() <= 0) {
                        tryRestoreAudioAndSubTracks();
                    }
                } catch (Throwable ignored) {}
            }
            if (!isActivityFinished) {
                handler.postDelayed(this, 500);
            }
        }
    };

    // ---------- Anti-Sniffer & Native URL Decoder ----------
    private boolean isVpnOrProxyOrSnifferActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                Network activeNet = cm.getActiveNetwork();
                if (activeNet != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(activeNet);
                    if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
                }
            }
        } catch (Throwable ignored) {}

        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            if (nis != null) {
                while (nis.hasMoreElements()) {
                    NetworkInterface ni = nis.nextElement();
                    if (ni != null && ni.isUp()) {
                        String name = ni.getName() != null ? ni.getName().toLowerCase(Locale.US) : "";
                        if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("pptp")) return true;
                    }
                }
            }
        } catch (Throwable ignored) {}

        try {
            String proxyHost = System.getProperty("http.proxyHost");
            String httpsProxy = System.getProperty("https.proxyHost");
            if ((proxyHost != null && !proxyHost.trim().isEmpty())
                || (httpsProxy != null && !httpsProxy.trim().isEmpty())) return true;
        } catch (Throwable ignored) {}

        String[] snifferPkgs = {
            "com.emanuelef.remote_capture",
            "com.guoshi.httpcanary",
            "com.guoshi.httpcanary.premium",
            "app.greyshirts.sslcapture",
            "com.reqable.android",
            "com.minhui.networkcapture"
        };
        PackageManager pm = getPackageManager();
        for (String pkg : snifferPkgs) {
            try {
                pm.getPackageInfo(pkg, 0);
                return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    private void killForSecurity() {
        try {
            if (mediaPlayer != null) {
                mediaPlayer.stop();
                mediaPlayer.release();
                mediaPlayer = null;
            }
        } catch (Throwable ignored) {}
        Toast.makeText(this, "Security Alert: Sniffer / VPN detected.", Toast.LENGTH_LONG).show();
        finishAffinity();
        Process.killProcess(Process.myPid());
        System.exit(1);
    }

    private String decodeProtectedUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (!s.startsWith("ENC:")) return s;
        try {
            byte[] cipher = Base64.decode(s.substring(4), Base64.DEFAULT);
            byte[] keyBytes = STREAM_DECODE_KEY.getBytes(StandardCharsets.UTF_8);
            byte[] out = new byte[cipher.length];
            for (int i = 0; i < cipher.length; i++) {
                out[i] = (byte) (cipher[i] ^ keyBytes[i % keyBytes.length]);
            }
            return new String(out, StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private String normalizeStreamTarget(String input) {
        String s = decodeProtectedUrl(input);
        if (s.isEmpty()) return "";
        int qIdx = s.indexOf('?');
        String pathPart = qIdx >= 0 ? s.substring(0, qIdx) : s;
        String queryPart = qIdx >= 0 ? s.substring(qIdx) : "";
        pathPart = pathPart.replace(" ", "%20").replace("(", "%28").replace(")", "%29");
        return pathPart + queryPart;
    }

    private String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String v : values) {
            if (v != null && !v.trim().isEmpty() && !"null".equalsIgnoreCase(v.trim())) {
                return v.trim();
            }
        }
        return "";
    }

    private String buildResumeKey(String title) {
        String base = (title != null ? title.trim().toLowerCase(Locale.US) : "jj_movies_tv")
                .replaceAll("[^a-z0-9]+", "_");
        if (base.length() > 60) base = base.substring(0, 60);
        if (base.isEmpty()) base = "jj_movies_tv";
        return "resume_ms_" + base;
    }

    private void saveWatchPosition(long currentMs, long totalMs) {
        if (resumePrefsKey.isEmpty() || currentMs < 3000L) return;
        if (totalMs > 15000L && currentMs >= totalMs - 8000L) {
            clearWatchPosition();
            return;
        }
        lastSavedPositionMs = currentMs;
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putLong(resumePrefsKey, currentMs)
                .apply();
    }

    private long getSavedWatchPosition() {
        if (resumePrefsKey.isEmpty()) return 0L;
        long saved = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getLong(resumePrefsKey, 0L);
        return Math.max(saved, lastSavedPositionMs);
    }

    private void clearWatchPosition() {
        lastSavedPositionMs = 0L;
        if (!resumePrefsKey.isEmpty()) {
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .remove(resumePrefsKey)
                    .apply();
        }
    }

    // ---------- Series Episodes Helpers ----------
    private void parseSeriesEpisodes(String jsonStr, String curEpId) {
        seriesEpisodes.clear();
        currentEpisodeIndex = -1;
        if (jsonStr == null || jsonStr.trim().isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String id = String.valueOf(obj.opt("id") != null ? obj.opt("id") : "");
                int sNum = obj.optInt("season", 1);
                int eNum = obj.optInt("episode", i + 1);
                String t = obj.optString("title", "");
                String s1 = normalizeStreamTarget(obj.optString("stream1", ""));
                String s2 = normalizeStreamTarget(obj.optString("stream2", ""));
                if (s1.isEmpty() && s2.isEmpty()) continue;
                SeriesEpisodeItem item = new SeriesEpisodeItem(id, sNum, eNum, t, s1, s2);
                seriesEpisodes.add(item);
                if (curEpId != null && !curEpId.isEmpty() && curEpId.equals(id)) {
                    currentEpisodeIndex = seriesEpisodes.size() - 1;
                }
            }
            if (currentEpisodeIndex < 0 && !seriesEpisodes.isEmpty()) {
                for (int i = 0; i < seriesEpisodes.size(); i++) {
                    String cand = !seriesEpisodes.get(i).stream1.isEmpty()
                            ? seriesEpisodes.get(i).stream1 : seriesEpisodes.get(i).stream2;
                    if (!cand.isEmpty() && cand.equals(masterVideoUrl)) {
                        currentEpisodeIndex = i;
                        break;
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    private void playAdjacentEpisode(int offset) {
        if (seriesEpisodes.isEmpty() || currentEpisodeIndex < 0) return;
        int nextIdx = currentEpisodeIndex + offset;
        if (nextIdx < 0 || nextIdx >= seriesEpisodes.size()) {
            showGestureHud(offset > 0 ? "No Next Episode" : "No Previous Episode");
            return;
        }
        SeriesEpisodeItem ep = seriesEpisodes.get(nextIdx);
        String nextHd = !ep.stream1.isEmpty() ? ep.stream1 : ep.stream2;
        String nextSaver = (!ep.stream1.isEmpty() && !ep.stream2.isEmpty() && !ep.stream1.equals(ep.stream2))
                ? ep.stream2 : "";
        if (nextHd.isEmpty()) return;

        snapshotCurrentPlaybackState();
        currentEpisodeIndex = nextIdx;
        masterVideoUrl = nextHd;
        String base = !seriesBaseTitle.isEmpty() ? seriesBaseTitle : movieDisplayTitle;
        movieDisplayTitle = base + " • S" + ep.season + " E" + ep.episode;
        resumePrefsKey = buildResumeKey(movieDisplayTitle);
        if (tvTitle != null) tvTitle.setText(movieDisplayTitle);

        externalAudioTracks.clear();
        overrideAudioLabels.clear();
        resolvedAudioMediaLines.clear();
        setupDirectQualities(nextHd, nextSaver);
        loadHlsQualitiesAsync(masterVideoUrl);

        showGestureHud((offset > 0 ? "⏭ Next: " : "⏮ Prev: ") + "S" + ep.season + " E" + ep.episode);
        playMediaFast(0L, Integer.MIN_VALUE, Integer.MIN_VALUE, false);
    }

    // ---------- External Audio Slave & Label Override Helpers ----------
    private void parseExternalAudioTracks(String jsonStr) {
        externalAudioTracks.clear();
        overrideAudioLabels.clear();
        activeExternalAudioIndex = -1;
        pendingSlaveTrackIndex = -1;
        if (jsonStr == null || jsonStr.trim().isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;

                if ("labels".equalsIgnoreCase(obj.optString("type", "")) || obj.has("labels")) {
                    JSONArray lblArr = obj.optJSONArray("labels");
                    if (lblArr != null) {
                        for (int j = 0; j < lblArr.length(); j++) {
                            String lbl = lblArr.optString(j, "").trim();
                            if (!lbl.isEmpty()) overrideAudioLabels.add(lbl);
                        }
                    }
                    continue;
                }

                String url = normalizeStreamTarget(obj.optString("url", ""));
                if (url.isEmpty()) continue;

                String rawLabel = firstNonEmpty(
                    obj.optString("label", ""),
                    obj.optString("language", ""),
                    obj.optString("audio_language", ""),
                    obj.optString("lang", ""),
                    obj.optString("name", ""),
                    obj.optString("title", "")
                );

                String detectedLang = detectTrackLanguage(!rawLabel.isEmpty() ? rawLabel : url);
                String detectedCh = detectChannelBadge(rawLabel + " " + url);

                String finalLabel;
                if (!rawLabel.isEmpty()) {
                    String base = !detectedLang.isEmpty() ? detectedLang : rawLabel;
                    finalLabel = (!detectedCh.isEmpty() && !base.toLowerCase(Locale.US).contains(detectedCh.toLowerCase(Locale.US)))
                            ? (base + " (" + detectedCh + ")")
                            : base;
                } else if (!detectedLang.isEmpty()) {
                    finalLabel = detectedCh.isEmpty() ? detectedLang : (detectedLang + " (" + detectedCh + ")");
                } else {
                    finalLabel = "Audio " + (externalAudioTracks.size() + 1);
                }

                externalAudioTracks.add(new ExternalAudioTrack(finalLabel, url));
            }
        } catch (Exception ignored) {}
    }

    private void resetExternalAudioAttachmentFlags() {
        for (ExternalAudioTrack ext : externalAudioTracks) {
            ext.attached = false;
            ext.assignedTrackId = Integer.MIN_VALUE;
        }
        pendingSlaveTrackIndex = -1;
        trackIdsBeforeSlave.clear();
    }

    private ExternalAudioTrack findExternalByAssignedId(int trackId) {
        if (trackId == Integer.MIN_VALUE || trackId == -1) return null;
        for (ExternalAudioTrack ext : externalAudioTracks) {
            if (ext.attached && ext.assignedTrackId == trackId) return ext;
        }
        return null;
    }

    private boolean hasTrackId(MediaPlayer.TrackDescription[] tracks, int id) {
        if (tracks == null || id == Integer.MIN_VALUE) return false;
        for (MediaPlayer.TrackDescription tr : tracks) {
            if (tr != null && tr.id == id) return true;
        }
        return false;
    }

    private void bindNewlyAttachedExternalTrackId() {
        if (mediaPlayer == null || pendingSlaveTrackIndex < 0 || pendingSlaveTrackIndex >= externalAudioTracks.size()) return;
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getAudioTracks();
        if (tracks == null) return;
        ExternalAudioTrack ext = externalAudioTracks.get(pendingSlaveTrackIndex);
        for (MediaPlayer.TrackDescription tr : tracks) {
            if (tr == null || tr.id == -1) continue;
            if (!trackIdsBeforeSlave.contains(tr.id)) {
                ext.assignedTrackId = tr.id;
                ext.attached = true;
                if (activeExternalAudioIndex == pendingSlaveTrackIndex) {
                    try {
                        mediaPlayer.setAudioTrack(tr.id);
                        mediaPlayer.setAudioDelay(0L);
                    } catch (Exception ignored) {}
                }
                pendingSlaveTrackIndex = -1;
                return;
            }
        }
    }

    private void activateExternalAudioTrack(int extIdx, boolean showFeedback) {
        if (mediaPlayer == null || extIdx < 0 || extIdx >= externalAudioTracks.size()) return;
        ExternalAudioTrack ext = externalAudioTracks.get(extIdx);

        activeExternalAudioIndex = extIdx;
        userLockedAudio = true;
        lastAudioDisabled = false;
        lastAudioTrackName = ext.label;

        MediaPlayer.TrackDescription[] currentTracks = mediaPlayer.getAudioTracks();
        if (ext.attached && hasTrackId(currentTracks, ext.assignedTrackId)) {
            mediaPlayer.setAudioTrack(ext.assignedTrackId);
            mediaPlayer.setAudioDelay(0L);
            if (showFeedback) showGestureHud("🔊 Audio: " + ext.label);
            return;
        }

        trackIdsBeforeSlave.clear();
        if (currentTracks != null) {
            for (MediaPlayer.TrackDescription tr : currentTracks) {
                if (tr != null && tr.id != -1) trackIdsBeforeSlave.add(tr.id);
            }
        }

        pendingSlaveTrackIndex = extIdx;
        try {
            boolean ok = mediaPlayer.addSlave(Media.Slave.Type.Audio, Uri.parse(ext.url), true);
            ext.attached = ok;
            if (showFeedback) showGestureHud("🔊 Loading " + ext.label + "...");
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 450);
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 1200);
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 2400);
        } catch (Exception e) {
            pendingSlaveTrackIndex = -1;
            if (showFeedback) Toast.makeText(this, "Audio load failed: " + ext.label, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- Safe Seek (Fixed for Android TV Paused + D-Pad SeekBar) ----------
    private void safeSeekTo(long targetMs) {
        if (mediaPlayer == null) return;
        long total = mediaPlayer.getLength();
        long clamped = Math.max(0L, targetMs);
        if (total > 0L) clamped = Math.min(total, clamped);

        boolean wasPlaying = mediaPlayer.isPlaying();
        if (activeExternalAudioIndex >= 0) {
            if (wasPlaying) mediaPlayer.pause();
            mediaPlayer.setTime(clamped, false);
            saveWatchPosition(clamped, total);
            handler.postDelayed(() -> {
                if (mediaPlayer != null && !isActivityFinished) {
                    mediaPlayer.setAudioDelay(0L);
                    mediaPlayer.play();
                    if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
                    scheduleHideControls();
                }
            }, 150);
        } else {
            mediaPlayer.setTime(clamped, false);
            saveWatchPosition(clamped, total);
            if (!wasPlaying) {
                ensureMusicAudioHealthy();
                mediaPlayer.play();
                if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
            }
            scheduleHideControls();
        }
    }

    private void seekBy(long deltaMs) {
        if (mediaPlayer == null) return;
        long total = Math.max(0L, mediaPlayer.getLength());
        long base = dpadSeekTargetMs >= 0L ? dpadSeekTargetMs : Math.max(0L, mediaPlayer.getTime());
        long target = Math.max(0L, base + deltaMs);
        if (total > 0L) target = Math.min(total, target);

        dpadSeekTargetMs = target;
        if (seekBar != null && tvCurrentTime != null) {
            if (total > 0L) seekBar.setMax((int) total);
            seekBar.setProgress((int) target);
            tvCurrentTime.setText(formatTime(target));
        }
        showGestureHud((deltaMs >= 0L ? "⏩ " : "⏪ ") + formatTime(target));
        handler.removeCallbacks(commitDpadSeekRunnable);
        handler.postDelayed(commitDpadSeekRunnable, 320);
    }

    // ---------- Track Snapshot & Restore ----------
    private void captureTrackSelection(MediaPlayer.TrackDescription[] tracks, int activeId, boolean isAudio) {
        if (activeId == Integer.MIN_VALUE) return;
        if (activeId == -1) {
            if (isAudio) {
                lastAudioDisabled = true;
                lastAudioTrackId = -1;
            } else {
                lastSpuDisabled = true;
                lastSpuTrackId = -1;
            }
            return;
        }
        if (tracks == null) return;
        int validIdx = 0;
        for (MediaPlayer.TrackDescription tr : tracks) {
            if (tr.id == -1) continue;
            if (tr.id == activeId) {
                String rawName = tr.name != null ? tr.name.trim() : "";
                if (isAudio) {
                    lastAudioDisabled = false;
                    lastAudioTrackId = tr.id;
                    lastAudioTrackIndex = validIdx;
                    lastAudioTrackName = rawName;
                } else {
                    lastSpuDisabled = false;
                    lastSpuTrackId = tr.id;
                    lastSpuTrackIndex = validIdx;
                    lastSpuTrackName = rawName;
                }
                return;
            }
            validIdx++;
        }
    }

    private void snapshotCurrentPlaybackState() {
        if (mediaPlayer != null) {
            try {
                long cur = dpadSeekTargetMs >= 0L ? dpadSeekTargetMs : mediaPlayer.getTime();
                long len = mediaPlayer.getLength();
                if (cur > 3000L) saveWatchPosition(cur, len);
                if (!pendingAudioRestore && !userLockedAudio && activeExternalAudioIndex < 0) {
                    int aTrack = mediaPlayer.getAudioTrack();
                    if (aTrack != Integer.MIN_VALUE) {
                        captureTrackSelection(mediaPlayer.getAudioTracks(), aTrack, true);
                    }
                }
                if (!pendingSpuRestore) {
                    int sTrack = mediaPlayer.getSpuTrack();
                    if (sTrack != Integer.MIN_VALUE) {
                        captureTrackSelection(mediaPlayer.getSpuTracks(), sTrack, false);
                    }
                }
            } catch (Throwable ignored) {}
        }
    }

    private void ensureMusicAudioHealthy() {
        if (audioManager == null) return;
        try {
            int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            int curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            if (curVol <= 0 && maxVol > 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, maxVol / 3), 0);
            }
        } catch (Exception ignored) {}
    }

    private void cyclePlaybackSpeed() {
        if (mediaPlayer == null) return;
        speedIndex = (speedIndex + 1) % SPEED_VALUES.length;
        try {
            mediaPlayer.setRate(SPEED_VALUES[speedIndex]);
        } catch (Exception ignored) {}
        showGestureHud("⚡ Speed: " + SPEED_LABELS[speedIndex]);
        scheduleHideControls();
    }

    // ---------- Quality (Direct HD/480p + HLS .m3u8 Variants) ----------
    private void setupDirectQualities(String hdUrl, String saverUrl) {
        qualityOptions.clear();
        if (!hdUrl.isEmpty()) {
            qualityOptions.add(new QualityOption("Auto", "HD • Dolby", hdUrl, "", 1080, true, true));
        }
        if (!saverUrl.isEmpty() && !saverUrl.equals(hdUrl)) {
            qualityOptions.add(new QualityOption("480p", "Data Saver", saverUrl, "", 480, false, true));
        }
        selectedQualityIndex = 0;
        activePlayUrl = qualityOptions.isEmpty() ? "" : qualityOptions.get(0).url;
        if (btnQuality != null) {
            if (qualityOptions.size() > 1) {
                btnQuality.setText("⚙ " + qualityOptions.get(0).shortLabel);
                btnQuality.setVisibility(View.VISIBLE);
            } else {
                btnQuality.setVisibility(View.GONE);
            }
        }
    }

    private List<String> buildAudioMediaLinesWithDefault() {
        if (resolvedAudioMediaLines.isEmpty()) return resolvedAudioMediaLines;
        if (lastAudioDisabled || !userLockedAudio) return resolvedAudioMediaLines;

        int preferredIdx = -1;
        Pattern namePattern = Pattern.compile("NAME=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
        String targetRaw = lastAudioTrackName != null ? lastAudioTrackName.trim().toLowerCase(Locale.US) : "";

        if (!targetRaw.isEmpty()) {
            for (int i = 0; i < resolvedAudioMediaLines.size(); i++) {
                Matcher nm = namePattern.matcher(resolvedAudioMediaLines.get(i));
                if (nm.find()) {
                    String lineName = nm.group(1).trim().toLowerCase(Locale.US);
                    if (lineName.equals(targetRaw) || targetRaw.contains(lineName) || lineName.contains(targetRaw)) {
                        preferredIdx = i;
                        break;
                    }
                }
            }
        }
        if (preferredIdx < 0 && lastAudioTrackIndex >= 0 && lastAudioTrackIndex < resolvedAudioMediaLines.size()) {
            preferredIdx = lastAudioTrackIndex;
        }
        if (preferredIdx < 0) return resolvedAudioMediaLines;

        List<String> updated = new ArrayList<>(resolvedAudioMediaLines.size());
        for (int i = 0; i < resolvedAudioMediaLines.size(); i++) {
            String line = resolvedAudioMediaLines.get(i);
            boolean isPref = (i == preferredIdx);
            String defVal = isPref ? "DEFAULT=YES" : "DEFAULT=NO";
            String autoVal = isPref ? "AUTOSELECT=YES" : "AUTOSELECT=NO";
            line = line.toUpperCase(Locale.US).contains("DEFAULT=")
                ? line.replaceAll("(?i)DEFAULT=(YES|NO)", defVal) : (line + "," + defVal);
            line = line.toUpperCase(Locale.US).contains("AUTOSELECT=")
                ? line.replaceAll("(?i)AUTOSELECT=(YES|NO)", autoVal) : (line + "," + autoVal);
            updated.add(line);
        }
        return updated;
    }

    private String buildLocalQualityPlaylist(QualityOption opt) {
        if (opt == null) return masterVideoUrl;
        if (opt.isDirect || resolvedAudioMediaLines.isEmpty()) return opt.url;

        boolean hasCustomAudio = (!lastAudioDisabled) && userLockedAudio && activeExternalAudioIndex < 0;
        if (opt.isAuto && !hasCustomAudio) return opt.url;
        if (!opt.isAuto && (opt.streamInfLine == null || opt.streamInfLine.isEmpty())) return opt.url;

        try {
            List<String> audioLines = buildAudioMediaLinesWithDefault();
            StringBuilder sb = new StringBuilder();
            sb.append("#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-INDEPENDENT-SEGMENTS\n");
            for (String audioLine : audioLines) sb.append(audioLine).append("\n");
            if (opt.isAuto) {
                for (QualityOption q : qualityOptions) {
                    if (!q.isAuto && q.streamInfLine != null && !q.streamInfLine.isEmpty()) {
                        sb.append(q.streamInfLine).append("\n").append(q.url).append("\n");
                    }
                }
            } else {
                sb.append(opt.streamInfLine).append("\n").append(opt.url).append("\n");
            }
            playlistToggle = (playlistToggle + 1) % 2;
            File outFile = new File(getCacheDir(), "jj_tv_selected_q_" + playlistToggle + ".m3u8");
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            return Uri.fromFile(outFile).toString();
        } catch (Exception e) {
            return opt.url;
        }
    }

    private void loadHlsQualitiesAsync(final String m3u8Url) {
        if (m3u8Url == null || !m3u8Url.toLowerCase(Locale.US).contains(".m3u8")) return;

        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(m3u8Url).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Referer", activeReferer);
                conn.setRequestProperty("Accept", "*/*");
                conn.setRequestProperty("User-Agent", activeUserAgent);
                if (conn.getResponseCode() != 200) return;

                List<String> lines = new ArrayList<>();
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = reader.readLine()) != null) lines.add(line.trim());
                }

                Pattern resPattern = Pattern.compile("RESOLUTION=(\\d+)x(\\d+)", Pattern.CASE_INSENSITIVE);
                Pattern namePattern = Pattern.compile("NAME=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
                Pattern uriPattern = Pattern.compile("URI=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
                URI baseUri = URI.create(m3u8Url);

                List<String> parsedAudioLines = new ArrayList<>();
                List<QualityOption> parsed = new ArrayList<>();
                Set<String> seenLabels = new HashSet<>();

                for (int i = 0; i < lines.size(); i++) {
                    String cur = lines.get(i);
                    if (cur.startsWith("#EXT-X-MEDIA:") && cur.toUpperCase(Locale.US).contains("TYPE=AUDIO")) {
                        Matcher um = uriPattern.matcher(cur);
                        if (um.find()) {
                            String absAudioUri = baseUri.resolve(um.group(1)).toString();
                            parsedAudioLines.add(cur.substring(0, um.start(1)) + absAudioUri + cur.substring(um.end(1)));
                        } else {
                            parsedAudioLines.add(cur);
                        }
                        continue;
                    }

                    if (cur.startsWith("#EXT-X-STREAM-INF:")) {
                        String nextUrl = "";
                        for (int j = i + 1; j < lines.size(); j++) {
                            String cand = lines.get(j);
                            if (!cand.isEmpty() && !cand.startsWith("#")) {
                                nextUrl = cand;
                                break;
                            }
                        }
                        if (nextUrl.isEmpty()) continue;

                        int width = 0, height = 0;
                        Matcher rm = resPattern.matcher(cur);
                        if (rm.find()) {
                            try {
                                width = Integer.parseInt(rm.group(1));
                                height = Integer.parseInt(rm.group(2));
                            } catch (Exception ignored) {}
                        }
                        int longSide = Math.max(width, height);
                        int shortSide = Math.min(width, height);
                        Matcher nm = namePattern.matcher(cur);
                        String rawName = nm.find() ? nm.group(1).trim() : "";
                        String lowName = rawName.toLowerCase(Locale.US);

                        String shortLabel, subLabel;
                        int sortRank;
                        if (longSide >= 3200 || shortSide >= 1800 || lowName.contains("4k") || lowName.contains("2160")) {
                            shortLabel = "4K UHD"; subLabel = "2160p"; sortRank = 2160;
                        } else if (longSide >= 1600 || shortSide >= 960 || lowName.contains("1080")) {
                            shortLabel = "Full HD"; subLabel = "1080p"; sortRank = 1080;
                        } else if (longSide >= 1100 || shortSide >= 650 || lowName.contains("720")) {
                            shortLabel = "HD"; subLabel = "720p"; sortRank = 720;
                        } else if (longSide >= 780 || shortSide >= 420 || lowName.contains("480")) {
                            shortLabel = "SD"; subLabel = "480p"; sortRank = 480;
                        } else if (longSide >= 580 || shortSide >= 300 || lowName.contains("360")) {
                            shortLabel = "Data Saver"; subLabel = "360p"; sortRank = 360;
                        } else if (longSide > 0) {
                            shortLabel = "Low"; subLabel = "240p"; sortRank = 240;
                        } else {
                            shortLabel = rawName.isEmpty() ? "SD" : rawName.replace("_", " ");
                            subLabel = "Stream";
                            sortRank = 100;
                        }

                        if (seenLabels.contains(shortLabel)) continue;
                        seenLabels.add(shortLabel);

                        String resolvedUrl = baseUri.resolve(nextUrl).toString();
                        parsed.add(new QualityOption(shortLabel, subLabel, resolvedUrl, cur, sortRank, false, false));
                    }
                }

                if (parsed.isEmpty()) return;
                Collections.sort(parsed, (a, b) -> Integer.compare(b.height, a.height));

                final List<QualityOption> finalList = new ArrayList<>();
                finalList.add(new QualityOption("Auto", "Recommended", m3u8Url, "", 99999, true, false));
                finalList.addAll(parsed);

                runOnUiThread(() -> {
                    if (isActivityFinished) return;
                    resolvedAudioMediaLines.clear();
                    resolvedAudioMediaLines.addAll(parsedAudioLines);
                    qualityOptions.clear();
                    qualityOptions.addAll(finalList);
                    selectedQualityIndex = 0;
                    if (btnQuality != null) {
                        btnQuality.setText("⚙ Auto");
                        btnQuality.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void showQualitySelectorDialog() {
        if (qualityOptions.isEmpty()) return;
        handler.removeCallbacks(hideControlsRunnable);

        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * density);
        int itemPadV = Math.round(11 * density);
        int itemPadH = Math.round(14 * density);

        GradientDrawable dialogBg = new GradientDrawable();
        dialogBg.setColor(Color.parseColor("#F00D111C"));
        dialogBg.setCornerRadius(16 * density);
        dialogBg.setStroke(Math.round(1.6f * density), Color.parseColor("#E50914"));

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackground(dialogBg);
        container.setPadding(pad, pad, pad, pad);

        TextView header = new TextView(this);
        header.setText("Video Quality");
        header.setTextColor(Color.WHITE);
        header.setTextSize(17f);
        header.setTypeface(null, Typeface.BOLD);
        header.setPadding(Math.round(6 * density), Math.round(2 * density), Math.round(6 * density), Math.round(10 * density));
        container.addView(header);

        View topDiv = new View(this);
        topDiv.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.round(1 * density)));
        topDiv.setBackgroundColor(Color.parseColor("#2A3245"));
        container.addView(topDiv);

        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Math.round(8 * density), 0, 0);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(container)
                .setOnDismissListener(d -> {
                    hideSystemUi();
                    scheduleHideControls();
                })
                .create();

        for (int i = 0; i < qualityOptions.size(); i++) {
            final int idx = i;
            final QualityOption opt = qualityOptions.get(i);
            final boolean isSelected = (idx == selectedQualityIndex);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Math.round(4 * density);
            row.setLayoutParams(rowLp);
            row.setPadding(itemPadH, itemPadV, itemPadH, itemPadV);

            if (isSelected) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setColor(Color.parseColor("#33E50914"));
                selBg.setCornerRadius(12 * density);
                row.setBackground(selBg);
            }

            row.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    GradientDrawable foc = new GradientDrawable();
                    foc.setColor(Color.parseColor("#E50914"));
                    foc.setCornerRadius(12 * density);
                    foc.setStroke(Math.round(2 * density), Color.WHITE);
                    v.setBackground(foc);
                } else if (isSelected) {
                    GradientDrawable selBg = new GradientDrawable();
                    selBg.setColor(Color.parseColor("#33E50914"));
                    selBg.setCornerRadius(12 * density);
                    v.setBackground(selBg);
                } else {
                    v.setBackground(null);
                }
            });

            TextView tvLeft = new TextView(this);
            tvLeft.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tvLeft.setText((isSelected ? "✓   " : "      ") + opt.shortLabel);
            tvLeft.setTextColor(Color.WHITE);
            tvLeft.setTextSize(15f);
            tvLeft.setTypeface(null, isSelected ? Typeface.BOLD : Typeface.NORMAL);

            TextView tvBadge = new TextView(this);
            tvBadge.setText(opt.subLabel);
            if (opt.isAuto) {
                GradientDrawable pillBg = new GradientDrawable();
                pillBg.setColor(Color.parseColor("#E50914"));
                pillBg.setCornerRadius(12 * density);
                tvBadge.setBackground(pillBg);
                tvBadge.setTextColor(Color.WHITE);
                tvBadge.setPadding(Math.round(10 * density), Math.round(3 * density), Math.round(10 * density), Math.round(3 * density));
                tvBadge.setTextSize(11f);
            } else {
                tvBadge.setTextColor(isSelected ? Color.parseColor("#FF4D5A") : Color.parseColor("#94A3B8"));
                tvBadge.setTextSize(12f);
            }
            tvBadge.setTypeface(null, Typeface.BOLD);

            row.addView(tvLeft);
            row.addView(tvBadge);

            row.setOnClickListener(v -> {
                dialog.dismiss();
                if (idx == selectedQualityIndex) return;
                long curPos = (mediaPlayer != null && mediaPlayer.getTime() > 0L)
                        ? mediaPlayer.getTime()
                        : getSavedWatchPosition();
                snapshotCurrentPlaybackState();
                selectedQualityIndex = idx;
                activePlayUrl = buildLocalQualityPlaylist(opt);
                if (btnQuality != null) btnQuality.setText("⚙ " + opt.shortLabel);
                showGestureHud("🎬 Quality: " + opt.shortLabel);
                playMediaFast(curPos, lastAudioTrackId, lastSpuTrackId, false);
            });

            list.addView(row);
        }

        scroll.addView(list);
        container.addView(scroll);

        dialog.show();
        if (list.getChildCount() > 0) {
            list.getChildAt(Math.max(0, selectedQualityIndex)).requestFocus();
        }
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawableResource(android.R.color.transparent);
            WindowManager.LayoutParams wlp = win.getAttributes();
            wlp.gravity = Gravity.END | Gravity.CENTER_VERTICAL;
            wlp.width = Math.round(340 * density);
            wlp.x = Math.round(22 * density);
            wlp.dimAmount = 0.25f;
            win.setAttributes(wlp);
        }
    }

    // ---------- Smart Track Language Detection + Zero Re-upload Override ----------
    private String matchLanguageKeyword(String text) {
        if (text == null || text.isEmpty()) return "";
        String clean = text.toLowerCase(Locale.US)
                .replace('_', ' ')
                .replace('.', ' ')
                .replace('-', ' ');
        String[][] patterns = {
            {"\\b(telugu|tel)\\b", "Telugu"},
            {"\\b(tamil|tam)\\b", "Tamil"},
            {"\\b(hindi|hin)\\b", "Hindi"},
            {"\\b(malayalam|mal)\\b", "Malayalam"},
            {"\\b(kannada|kan)\\b", "Kannada"},
            {"\\b(english|eng)\\b", "English"},
            {"\\b(japanese|jpn|jap)\\b", "Japanese"},
            {"\\b(korean|kor)\\b", "Korean"}
        };
        int earliestPos = Integer.MAX_VALUE;
        String bestLang = "";
        for (String[] pair : patterns) {
            Matcher m = Pattern.compile(pair[0]).matcher(clean);
            if (m.find() && m.start() < earliestPos) {
                earliestPos = m.start();
                bestLang = pair[1];
            }
        }
        return bestLang;
    }

    private String detectTrackLanguage(String raw) {
        if (raw == null || raw.isEmpty()) return "";

        Matcher explicitLang = Pattern.compile("language\\s*[:=-]\\s*([a-zA-Z]+)", Pattern.CASE_INSENSITIVE).matcher(raw);
        if (explicitLang.find()) {
            String lang = matchLanguageKeyword(explicitLang.group(1));
            if (!lang.isEmpty()) return lang;
        }

        Matcher endBracket = Pattern.compile("\\[([^\\[\\]+&,/]+)\\]\\s*$").matcher(raw);
        if (endBracket.find()) {
            String lang = matchLanguageKeyword(endBracket.group(1));
            if (!lang.isEmpty()) return lang;
        }

        String stripped = raw
                .replaceAll("\\[[^\\[\\]]*[+&/,][^\\[\\]]*\\]", " ")
                .replaceAll("\\([^()]*[+&/,][^()]*\\)", " ");
        return matchLanguageKeyword(stripped);
    }

    private String detectChannelBadge(String text) {
        if (text == null || text.isEmpty()) return "";
        String low = text.toLowerCase(Locale.US);
        if (low.contains("atmos") || low.contains("joc")) return "Atmos";
        if (low.contains("7.1") || low.contains("truehd") || low.contains("dts-hd")) return "7.1";
        if (low.contains("5.1") || low.contains("dd5") || low.contains("dd+5") || low.contains("eac3") || low.contains("ac3")) return "5.1";
        if (low.contains("2.0") || low.contains("stereo")) return "2.0";
        return "";
    }

    private String formatTrackLabel(MediaPlayer.TrackDescription tr, boolean isAudio, int fallbackNum) {
        if (tr == null || tr.id == -1) return "Disable";
        if (isAudio) {
            ExternalAudioTrack matchedExt = findExternalByAssignedId(tr.id);
            if (matchedExt != null) {
                String ch = detectChannelBadge(tr.name + " " + matchedExt.label);
                return (ch.isEmpty() || matchedExt.label.toLowerCase(Locale.US).contains(ch.toLowerCase(Locale.US)))
                        ? matchedExt.label
                        : (matchedExt.label + " (" + ch + ")");
            }
        }

        String raw = tr.name != null ? tr.name.trim() : "";

        if (isAudio && fallbackNum >= 1 && fallbackNum <= overrideAudioLabels.size()) {
            String custom = overrideAudioLabels.get(fallbackNum - 1);
            if (custom != null && !custom.isEmpty() && !"-".equals(custom)) {
                String ch = detectChannelBadge(raw);
                if (ch.isEmpty() || custom.contains("(")) {
                    return custom;
                }
                return custom + " (" + ch + ")";
            }
        }

        String lang = detectTrackLanguage(raw);
        if (!isAudio) {
            return !lang.isEmpty() ? lang : (fallbackNum == 1 ? "English" : ("Subtitle " + fallbackNum));
        }
        String ch = detectChannelBadge(raw);
        String base = lang.isEmpty() ? ("Audio " + fallbackNum) : lang;
        return ch.isEmpty() ? base : (base + " (" + ch + ")");
    }

    // ---------- UI Helpers ----------
    private void hideSystemUi() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            );
        } catch (Throwable ignored) {}
    }

    private void showBrandOverlay(String subText, boolean autoHide) {
        handler.removeCallbacks(showBufferingDelayedRunnable);
        if (loadingBrandContainer == null) return;
        if (tvLoadingSub != null && subText != null) tvLoadingSub.setText(subText);
        loadingBrandContainer.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideBrandAfterSeekRunnable);
        if (autoHide) handler.postDelayed(hideBrandAfterSeekRunnable, 1000);
    }

    private void hideBrandOverlay() {
        handler.removeCallbacks(showBufferingDelayedRunnable);
        handler.removeCallbacks(hideBrandAfterSeekRunnable);
        if (loadingBrandContainer != null) loadingBrandContainer.setVisibility(View.GONE);
    }

    private void showGestureHud(String text) {
        if (tvGestureHud == null) return;
        tvGestureHud.setText(text);
        tvGestureHud.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHudRunnable);
        handler.postDelayed(hideHudRunnable, 1100);
    }

    private void showControls() {
        if (controlsOverlay != null) {
            controlsOverlay.setVisibility(View.VISIBLE);
            controlsVisible = true;
        }
        scheduleHideControls();
    }

    private void cycleAspectRatio() {
        if (mediaPlayer == null) return;
        aspectMode = (aspectMode + 1) % scaleTypes.length;
        mediaPlayer.setVideoScale(scaleTypes[aspectMode]);
        showGestureHud(scaleNames[aspectMode]);
        scheduleHideControls();
    }

    private void scheduleHideControls() {
        handler.removeCallbacks(hideControlsRunnable);
        handler.postDelayed(hideControlsRunnable, 4500);
    }

    private String formatTime(long ms) {
        if (ms <= 0) return "0:00";
        long totalSec = ms / 1000;
        long hours = totalSec / 3600;
        long mins = (totalSec % 3600) / 60;
        long secs = totalSec % 60;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs);
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private int getCurrentSubSizeIndex() {
        for (int i = 0; i < SUB_SIZE_VALUES.length; i++) {
            if (SUB_SIZE_VALUES[i] == currentSubFontSize) return i;
        }
        return 1;
    }

    private MediaPlayer.TrackDescription findBestDolbyAudioTrack(MediaPlayer.TrackDescription[] tracks) {
        if (tracks == null) return null;
        MediaPlayer.TrackDescription firstValid = null;
        for (MediaPlayer.TrackDescription tr : tracks) {
            if (tr == null || tr.id == -1) continue;
            if (firstValid == null) firstValid = tr;
            String n = tr.name != null ? tr.name.toLowerCase(Locale.US) : "";
            if (n.contains("atmos") || n.contains("truehd") || n.contains("dts-hd") || n.contains("dts")
                    || n.contains("eac3") || n.contains("ddp") || n.contains("ac3")
                    || n.contains("dolby") || n.contains("7.1") || n.contains("5.1")) {
                return tr;
            }
        }
        return firstValid;
    }

    private MediaPlayer.TrackDescription findMatchingTrack(
            MediaPlayer.TrackDescription[] tracks,
            String targetName,
            int targetIndex,
            int fallbackId
    ) {
        if (tracks == null) return null;
        List<MediaPlayer.TrackDescription> valid = new ArrayList<>();
        for (MediaPlayer.TrackDescription tr : tracks) {
            if (tr.id != -1) valid.add(tr);
        }
        if (valid.isEmpty()) return null;

        String rawTarget = targetName != null ? targetName.trim().toLowerCase(Locale.US) : "";
        if (!rawTarget.isEmpty()) {
            for (MediaPlayer.TrackDescription tr : valid) {
                String trRaw = tr.name != null ? tr.name.trim().toLowerCase(Locale.US) : "";
                if (trRaw.equals(rawTarget)) return tr;
            }
        }
        if (targetIndex >= 0 && targetIndex < valid.size()) return valid.get(targetIndex);
        if (fallbackId != Integer.MIN_VALUE && fallbackId != -1) {
            for (MediaPlayer.TrackDescription tr : valid) {
                if (tr.id == fallbackId) return tr;
            }
        }
        return null;
    }

    private void tryRestoreAudioAndSubTracks() {
        if (mediaPlayer == null) return;
        try {
            if (!lastAudioDisabled && activeExternalAudioIndex >= 0 && activeExternalAudioIndex < externalAudioTracks.size()) {
                ExternalAudioTrack ext = externalAudioTracks.get(activeExternalAudioIndex);
                if (!ext.attached) {
                    activateExternalAudioTrack(activeExternalAudioIndex, false);
                } else if (hasTrackId(mediaPlayer.getAudioTracks(), ext.assignedTrackId)
                        && mediaPlayer.getAudioTrack() != ext.assignedTrackId) {
                    mediaPlayer.setAudioTrack(ext.assignedTrackId);
                    mediaPlayer.setAudioDelay(0L);
                }
                pendingAudioRestore = false;
            } else {
                MediaPlayer.TrackDescription[] aTracks = mediaPlayer.getAudioTracks();
                if (pendingAudioRestore) {
                    if (lastAudioDisabled) {
                        mediaPlayer.setAudioTrack(-1);
                        pendingAudioRestore = false;
                    } else if (userLockedAudio) {
                        MediaPlayer.TrackDescription matched = findMatchingTrack(
                                aTracks, lastAudioTrackName, lastAudioTrackIndex, pendingAudioId);
                        if (matched != null) {
                            if (mediaPlayer.getAudioTrack() != matched.id) mediaPlayer.setAudioTrack(matched.id);
                            mediaPlayer.setAudioDelay(0L);
                            lastAudioTrackId = matched.id;
                            pendingAudioRestore = false;
                        }
                    } else if (aTracks != null && aTracks.length > 0) {
                        if (mediaPlayer.getAudioTrack() <= 0) {
                            MediaPlayer.TrackDescription bestDolby = findBestDolbyAudioTrack(aTracks);
                            if (bestDolby != null) mediaPlayer.setAudioTrack(bestDolby.id);
                        }
                        mediaPlayer.setAudioDelay(0L);
                        pendingAudioRestore = false;
                    }
                } else if (!lastAudioDisabled && mediaPlayer.getAudioTrack() <= 0 && aTracks != null) {
                    MediaPlayer.TrackDescription matched = userLockedAudio
                            ? findMatchingTrack(aTracks, lastAudioTrackName, lastAudioTrackIndex, lastAudioTrackId)
                            : null;
                    if (matched == null) matched = findBestDolbyAudioTrack(aTracks);
                    if (matched != null) {
                        mediaPlayer.setAudioTrack(matched.id);
                        mediaPlayer.setAudioDelay(0L);
                    }
                }
            }

            if (pendingSpuRestore) {
                if (lastSpuDisabled) {
                    mediaPlayer.setSpuTrack(-1);
                    pendingSpuRestore = false;
                } else if (lastSpuTrackIndex >= 0 || !lastSpuTrackName.isEmpty()
                        || (pendingSpuId != Integer.MIN_VALUE && pendingSpuId != -1)) {
                    MediaPlayer.TrackDescription[] sTracks = mediaPlayer.getSpuTracks();
                    MediaPlayer.TrackDescription matchedSub = findMatchingTrack(
                            sTracks, lastSpuTrackName, lastSpuTrackIndex, pendingSpuId);
                    if (matchedSub != null) {
                        if (mediaPlayer.getSpuTrack() != matchedSub.id) mediaPlayer.setSpuTrack(matchedSub.id);
                        lastSpuTrackId = matchedSub.id;
                        pendingSpuRestore = false;
                    }
                } else {
                    pendingSpuRestore = false;
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---------- Crash-Proof LibVLC Engine (True Dolby Atmos / DD+ / DTS / DTS-HD / TrueHD) ----------
    private boolean ensureVlcEngine(boolean forceRecreate) {
        try {
            if (forceRecreate) {
                if (mediaPlayer != null) {
                    try { mediaPlayer.stop(); } catch (Throwable ignored) {}
                    try { mediaPlayer.detachViews(); } catch (Throwable ignored) {}
                    try { mediaPlayer.release(); } catch (Throwable ignored) {}
                    mediaPlayer = null;
                }
                if (libVLC != null) {
                    try { libVLC.release(); } catch (Throwable ignored) {}
                    libVLC = null;
                }
            }

            if (libVLC != null && mediaPlayer != null) return true;

            ArrayList<String> options = new ArrayList<>();
            options.add("--aout=audiotrack");
            options.add("--network-caching=1200");
            options.add("--file-caching=800");
            options.add("--http-reconnect");
            options.add("--freetype-rel-fontsize=" + currentSubFontSize);
            options.add("--sub-margin=45");
            if (dolbyPassthroughEnabled) {
                options.add("--spdif");
            } else {
                options.add("--audio-time-stretch");
            }

            try {
                libVLC = new LibVLC(this, options);
            } catch (Throwable fallbackErr) {
                ArrayList<String> safeOpts = new ArrayList<>();
                safeOpts.add("--aout=audiotrack");
                if (dolbyPassthroughEnabled) safeOpts.add("--spdif");
                libVLC = new LibVLC(this, safeOpts);
            }

            mediaPlayer = new MediaPlayer(libVLC);
            mediaPlayer.attachViews(videoLayout, null, false, false);
            mediaPlayer.setVideoScale(scaleTypes[aspectMode]);

            mediaPlayer.setEventListener(event -> runOnUiThread(() -> {
                if (isActivityFinished || mediaPlayer == null) return;
                try {
                    if (event.type == MediaPlayer.Event.Playing) {
                        hideBrandOverlay();
                        ensureMusicAudioHealthy();
                        if (speedIndex != 1) {
                            try { mediaPlayer.setRate(SPEED_VALUES[speedIndex]); } catch (Exception ignored) {}
                        }
                        if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
                        if (pendingResumeCheck) {
                            pendingResumeCheck = false;
                            if (pendingResumeMs > 2000L && mediaPlayer.getTime() < 2000L) {
                                mediaPlayer.setTime(pendingResumeMs, false);
                            }
                        }
                        tryRestoreAudioAndSubTracks();
                        handler.postDelayed(this::tryRestoreAudioAndSubTracks, 250);
                        handler.removeCallbacks(clearPendingTrackRestoreRunnable);
                        handler.postDelayed(clearPendingTrackRestoreRunnable, 2500);
                        scheduleHideControls();
                    } else if (event.type == MediaPlayer.Event.TimeChanged) {
                        if (loadingBrandContainer != null && loadingBrandContainer.getVisibility() == View.VISIBLE && mediaPlayer.isPlaying()) {
                            hideBrandOverlay();
                        }
                    } else if (event.type == MediaPlayer.Event.ESAdded) {
                        bindNewlyAttachedExternalTrackId();
                        tryRestoreAudioAndSubTracks();
                    } else if (event.type == MediaPlayer.Event.Paused) {
                        snapshotCurrentPlaybackState();
                        if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
                        showControls();
                    } else if (event.type == MediaPlayer.Event.Buffering) {
                        float pct = event.getBuffering();
                        if (pct >= 100f) {
                            hideBrandOverlay();
                            ensureMusicAudioHealthy();
                            tryRestoreAudioAndSubTracks();
                        } else {
                            int rounded = Math.round(pct);
                            pendingBufferText = rounded >= 5 ? ("Buffering " + rounded + "%") : "Buffering...";
                            if (loadingBrandContainer != null && loadingBrandContainer.getVisibility() == View.VISIBLE) {
                                if (tvLoadingSub != null) tvLoadingSub.setText(pendingBufferText);
                            } else {
                                handler.removeCallbacks(showBufferingDelayedRunnable);
                                handler.postDelayed(showBufferingDelayedRunnable, 450);
                            }
                        }
                    } else if (event.type == MediaPlayer.Event.EndReached) {
                        hideBrandOverlay();
                        clearWatchPosition();
                        if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
                        if (!seriesEpisodes.isEmpty() && currentEpisodeIndex >= 0 && currentEpisodeIndex + 1 < seriesEpisodes.size()) {
                            playAdjacentEpisode(1);
                        } else {
                            showControls();
                        }
                    } else if (event.type == MediaPlayer.Event.EncounteredError) {
                        snapshotCurrentPlaybackState();
                        hideBrandOverlay();
                        Toast.makeText(this, "Playback error. Try another server.", Toast.LENGTH_LONG).show();
                    }
                } catch (Throwable ignored) {}
            }));
            return true;
        } catch (Throwable t) {
            Toast.makeText(this, "VLC Engine Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void playMediaFast(long resumePositionMs, int restoreAudioId, int restoreSpuId, boolean forceRecreateEngine) {
        if (isVpnOrProxyOrSnifferActive()) {
            killForSecurity();
            return;
        }
        try {
            dpadSeekTargetMs = -1L;
            handler.removeCallbacks(commitDpadSeekRunnable);
            if (!ensureVlcEngine(forceRecreateEngine)) {
                finish();
                return;
            }
            resetExternalAudioAttachmentFlags();

            pendingResumeMs = resumePositionMs;
            pendingAudioId = restoreAudioId;
            pendingSpuId = restoreSpuId;
            pendingResumeCheck = true;
            pendingAudioRestore = true;
            pendingSpuRestore = true;

            handler.removeCallbacks(clearPendingTrackRestoreRunnable);

            String targetUrl = (activePlayUrl != null && !activePlayUrl.isEmpty()) ? activePlayUrl : masterVideoUrl;
            Media media = new Media(libVLC, Uri.parse(targetUrl));
            media.setHWDecoderEnabled(true, false);
            media.addOption(":network-caching=1200");
            media.addOption(":file-caching=800");
            media.addOption(":http-reconnect");
            media.addOption(":http-referrer=" + activeReferer);
            media.addOption(":http-user-agent=" + activeUserAgent);
            media.addOption(":freetype-rel-fontsize=" + currentSubFontSize);

            if (resumePositionMs > 2000L) {
                float startSec = resumePositionMs / 1000.0f;
                media.addOption(String.format(Locale.US, ":start-time=%.2f", startSec));
            }

            mediaPlayer.setMedia(media);
            media.release();

            showBrandOverlay(resumePositionMs > 2000L ? ("Resuming " + formatTime(resumePositionMs) + "...") : "Loading...", false);
            mediaPlayer.play();
        } catch (Throwable t) {
            Toast.makeText(this, "Stream Play Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (isVpnOrProxyOrSnifferActive()) {
            killForSecurity();
            return;
        }
        try {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            hideSystemUi();
            setContentView(R.layout.activity_vlc_player);

            Intent intent = getIntent();
            String hdUrl = normalizeStreamTarget(intent.getStringExtra(EXTRA_VIDEO_URL));
            String saverUrl = normalizeStreamTarget(intent.getStringExtra(EXTRA_SAVER_URL));
            String audioJson = intent.getStringExtra(EXTRA_AUDIO_TRACKS_JSON);
            String videoTitle = intent.getStringExtra(EXTRA_VIDEO_TITLE);
            String refExtra = intent.getStringExtra(EXTRA_REFERER);
            String uaExtra = intent.getStringExtra(EXTRA_USER_AGENT);
            seriesBaseTitle = intent.getStringExtra(EXTRA_SERIES_TITLE) != null
                    ? intent.getStringExtra(EXTRA_SERIES_TITLE).trim() : "";
            String epJson = intent.getStringExtra(EXTRA_SERIES_EPISODES_JSON);
            String curEpId = intent.getStringExtra(EXTRA_CURRENT_EPISODE_ID);

            if (refExtra != null && !refExtra.trim().isEmpty()) activeReferer = refExtra.trim();
            if (uaExtra != null && !uaExtra.trim().isEmpty()) activeUserAgent = uaExtra.trim();

            if (hdUrl.isEmpty() && saverUrl.isEmpty()) {
                Toast.makeText(this, "Invalid video URL", Toast.LENGTH_SHORT).show();
                finish();
                return;
            }
            if (videoTitle != null && !videoTitle.trim().isEmpty()) {
                movieDisplayTitle = videoTitle.trim();
            }
            resumePrefsKey = buildResumeKey(movieDisplayTitle);
            masterVideoUrl = !hdUrl.isEmpty() ? hdUrl : saverUrl;

            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            currentSubFontSize = prefs.getInt(KEY_SUB_SIZE, 16);
            dolbyPassthroughEnabled = prefs.getBoolean(KEY_DOLBY_PASSTHROUGH, true);

            audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

            videoLayout = findViewById(R.id.vlc_video_layout);
            controlsOverlay = findViewById(R.id.controls_overlay);
            loadingBrandContainer = findViewById(R.id.loading_brand_container);
            tvLoadingSub = findViewById(R.id.tv_loading_sub);
            tvGestureHud = findViewById(R.id.tv_gesture_hud);
            seekBar = findViewById(R.id.vlc_seekbar);
            tvCurrentTime = findViewById(R.id.tv_current_time);
            tvTotalTime = findViewById(R.id.tv_total_time);
            tvTitle = findViewById(R.id.tv_video_title);
            btnQuality = findViewById(R.id.btn_quality);
            btnPlayPause = findViewById(R.id.btn_play_pause);

            ImageButton btnBack = findViewById(R.id.btn_back);
            ImageButton btnTracks = findViewById(R.id.btn_tracks);
            ImageButton btnAspect = findViewById(R.id.btn_aspect);

            if (tvTitle != null) tvTitle.setText(movieDisplayTitle);

            setupDirectQualities(hdUrl, saverUrl);
            parseExternalAudioTracks(audioJson);
            parseSeriesEpisodes(epJson, curEpId);
            loadHlsQualitiesAsync(masterVideoUrl);

            if (btnQuality != null) {
                btnQuality.setOnClickListener(v -> {
                    showControls();
                    showQualitySelectorDialog();
                });
            }
            if (btnBack != null) {
                btnBack.setOnClickListener(v -> {
                    snapshotCurrentPlaybackState();
                    finish();
                });
            }
            if (btnTracks != null) {
                btnTracks.setOnClickListener(v -> {
                    showControls();
                    showSideBySideTracksDialog();
                });
            }
            if (btnPlayPause != null) {
                btnPlayPause.setOnClickListener(v -> {
                    togglePlayPause();
                    scheduleHideControls();
                });
            }
            if (btnAspect != null) {
                btnAspect.setOnClickListener(v -> cycleAspectRatio());
                btnAspect.setOnLongClickListener(v -> {
                    cyclePlaybackSpeed();
                    return true;
                });
            }

            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (fromUser) {
                        String t = formatTime(progress);
                        tvCurrentTime.setText(t);
                        showGestureHud("⏩ " + t);
                        // On Android TV D-pad, onStartTrackingTouch/onStopTrackingTouch are NOT fired!
                        // Debounce and commit the seek directly.
                        if (!isUserSeeking) {
                            dpadSeekTargetMs = progress;
                            handler.removeCallbacks(hideControlsRunnable);
                            handler.removeCallbacks(commitDpadSeekRunnable);
                            handler.postDelayed(commitDpadSeekRunnable, 350);
                        }
                    }
                }
                @Override
                public void onStartTrackingTouch(SeekBar sb) {
                    isUserSeeking = true;
                    handler.removeCallbacks(hideControlsRunnable);
                    handler.removeCallbacks(commitDpadSeekRunnable);
                }
                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                    isUserSeeking = false;
                    dpadSeekTargetMs = -1L;
                    if (mediaPlayer != null) safeSeekTo(sb.getProgress());
                    scheduleHideControls();
                }
            });

            long savedPos = getSavedWatchPosition();
            playMediaFast(savedPos, Integer.MIN_VALUE, Integer.MIN_VALUE, true);

            handler.post(progressUpdater);
            scheduleHideControls();
        } catch (Throwable t) {
            Toast.makeText(this, "Player Init Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) return;
        if (dpadSeekTargetMs >= 0L) {
            handler.removeCallbacks(commitDpadSeekRunnable);
            long target = dpadSeekTargetMs;
            dpadSeekTargetMs = -1L;
            safeSeekTo(target);
            return;
        }
        if (mediaPlayer.isPlaying()) {
            snapshotCurrentPlaybackState();
            mediaPlayer.pause();
            if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
        } else {
            ensureMusicAudioHealthy();
            mediaPlayer.play();
            if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
        }
    }

    // ---------- Side-by-Side Audio (+ Dolby/DTS Passthrough + Extra Audio) & Subtitles ----------
    private void showSideBySideTracksDialog() {
        if (mediaPlayer == null) return;
        handler.removeCallbacks(hideControlsRunnable);

        MediaPlayer.TrackDescription[] audioTracks = mediaPlayer.getAudioTracks();
        MediaPlayer.TrackDescription[] spuTracks = mediaPlayer.getSpuTracks();

        float density = getResources().getDisplayMetrics().density;
        int pad = Math.round(16 * density);
        int itemPadV = Math.round(10 * density);
        int itemPadH = Math.round(12 * density);

        GradientDrawable dialogBg = new GradientDrawable();
        dialogBg.setColor(Color.parseColor("#F00D0F14"));
        dialogBg.setCornerRadius(16 * density);
        dialogBg.setStroke(Math.round(1.6f * density), Color.parseColor("#E50914"));

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setBackground(dialogBg);
        container.setPadding(pad, pad, pad, pad);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(container)
                .setOnDismissListener(d -> {
                    hideSystemUi();
                    scheduleHideControls();
                })
                .create();

        // Left Column: Dolby/DTS Passthrough + Audio
        LinearLayout leftCol = new LinearLayout(this);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        leftCol.setPadding(0, 0, Math.round(10 * density), 0);

        TextView audioHeader = new TextView(this);
        audioHeader.setText("Audio");
        audioHeader.setTextColor(Color.WHITE);
        audioHeader.setTextSize(16f);
        audioHeader.setTypeface(null, Typeface.BOLD);
        audioHeader.setPadding(itemPadH, Math.round(4 * density), itemPadH, Math.round(8 * density));
        leftCol.addView(audioHeader);

        TextView passRow = new TextView(this);
        passRow.setFocusable(true);
        passRow.setFocusableInTouchMode(true);
        passRow.setText("🔊 Dolby / DTS Passthrough: " + (dolbyPassthroughEnabled ? "ON" : "OFF"));
        passRow.setTextColor(Color.WHITE);
        passRow.setTextSize(13.5f);
        passRow.setTypeface(null, Typeface.BOLD);
        passRow.setPadding(itemPadH, itemPadV, itemPadH, itemPadV);
        GradientDrawable passBg = new GradientDrawable();
        passBg.setColor(dolbyPassthroughEnabled ? Color.parseColor("#CC7F050B") : Color.parseColor("#22FFFFFF"));
        passBg.setCornerRadius(10 * density);
        passRow.setBackground(passBg);
        passRow.setOnClickListener(v -> {
            snapshotCurrentPlaybackState();
            dolbyPassthroughEnabled = !dolbyPassthroughEnabled;
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_DOLBY_PASSTHROUGH, dolbyPassthroughEnabled)
                    .apply();
            long pos = (mediaPlayer != null && mediaPlayer.getTime() > 0L)
                    ? mediaPlayer.getTime() : getSavedWatchPosition();
            Toast.makeText(this, "Dolby / DTS Passthrough: " + (dolbyPassthroughEnabled ? "ON" : "OFF"), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            playMediaFast(pos, lastAudioTrackId, lastSpuTrackId, true);
        });
        leftCol.addView(passRow);

        ScrollView audioScroll = new ScrollView(this);
        LinearLayout audioList = new LinearLayout(this);
        audioList.setOrientation(LinearLayout.VERTICAL);
        audioList.setPadding(0, Math.round(6 * density), 0, 0);

        int currentAudioId = mediaPlayer.getAudioTrack();

        TextView disableAudioRow = buildTvTrackRow("Disable", currentAudioId == -1 && activeExternalAudioIndex < 0, itemPadH, itemPadV, density);
        disableAudioRow.setOnClickListener(v -> {
            activeExternalAudioIndex = -1;
            pendingSlaveTrackIndex = -1;
            userLockedAudio = true;
            lastAudioDisabled = true;
            lastAudioTrackId = -1;
            mediaPlayer.setAudioTrack(-1);
            dialog.dismiss();
        });
        audioList.addView(disableAudioRow);

        int aNum = 1;
        if (audioTracks != null) {
            for (MediaPlayer.TrackDescription tr : audioTracks) {
                if (tr.id == -1 || findExternalByAssignedId(tr.id) != null) continue;
                final int trackId = tr.id;
                final String label = formatTrackLabel(tr, true, aNum++);
                boolean selected = (activeExternalAudioIndex < 0) && (tr.id == currentAudioId);
                TextView row = buildTvTrackRow(label, selected, itemPadH, itemPadV, density);
                row.setOnClickListener(v -> {
                    activeExternalAudioIndex = -1;
                    pendingSlaveTrackIndex = -1;
                    userLockedAudio = true;
                    pendingAudioRestore = false;
                    captureTrackSelection(audioTracks, trackId, true);
                    mediaPlayer.setAudioTrack(trackId);
                    mediaPlayer.setAudioDelay(0L);
                    ensureMusicAudioHealthy();
                    showGestureHud("🔊 " + label);
                    dialog.dismiss();
                });
                audioList.addView(row);
            }
        }

        for (int i = 0; i < externalAudioTracks.size(); i++) {
            final int extIdx = i;
            ExternalAudioTrack ext = externalAudioTracks.get(i);
            boolean selected = (activeExternalAudioIndex == extIdx)
                    || (ext.attached && ext.assignedTrackId == currentAudioId);
            TextView row = buildTvTrackRow("🔊 " + ext.label, selected, itemPadH, itemPadV, density);
            row.setOnClickListener(v -> {
                activateExternalAudioTrack(extIdx, true);
                dialog.dismiss();
            });
            audioList.addView(row);
        }

        audioScroll.addView(audioList);
        leftCol.addView(audioScroll);

        View divider = new View(this);
        divider.setLayoutParams(new LinearLayout.LayoutParams(Math.round(1 * density), ViewGroup.LayoutParams.MATCH_PARENT));
        divider.setBackgroundColor(Color.parseColor("#2A2F3D"));

        // Right Column: Subtitles + Size Slider
        LinearLayout rightCol = new LinearLayout(this);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rightCol.setPadding(Math.round(10 * density), 0, 0, 0);

        TextView subHeader = new TextView(this);
        subHeader.setText("Subtitles");
        subHeader.setTextColor(Color.WHITE);
        subHeader.setTextSize(16f);
        subHeader.setTypeface(null, Typeface.BOLD);
        subHeader.setPadding(itemPadH, Math.round(4 * density), itemPadH, Math.round(8 * density));
        rightCol.addView(subHeader);

        ScrollView subScroll = new ScrollView(this);
        LinearLayout subList = new LinearLayout(this);
        subList.setOrientation(LinearLayout.VERTICAL);

        int currentSpuId = mediaPlayer.getSpuTrack();
        TextView disableSubRow = buildTvTrackRow("Disable", currentSpuId == -1, itemPadH, itemPadV, density);
        disableSubRow.setOnClickListener(v -> {
            pendingSpuRestore = false;
            lastSpuDisabled = true;
            lastSpuTrackId = -1;
            mediaPlayer.setSpuTrack(-1);
            dialog.dismiss();
        });
        subList.addView(disableSubRow);

        int sNum = 1;
        if (spuTracks != null) {
            for (MediaPlayer.TrackDescription tr : spuTracks) {
                if (tr.id == -1) continue;
                final int spuId = tr.id;
                final String label = formatTrackLabel(tr, false, sNum++);
                TextView row = buildTvTrackRow(label, tr.id == currentSpuId, itemPadH, itemPadV, density);
                row.setOnClickListener(v -> {
                    pendingSpuRestore = false;
                    captureTrackSelection(spuTracks, spuId, false);
                    mediaPlayer.setSpuTrack(spuId);
                    showGestureHud("💬 " + label);
                    dialog.dismiss();
                });
                subList.addView(row);
            }
        }
        subScroll.addView(subList);
        rightCol.addView(subScroll);

        int initIdx = getCurrentSubSizeIndex();
        LinearLayout sizeHeaderRow = new LinearLayout(this);
        sizeHeaderRow.setOrientation(LinearLayout.HORIZONTAL);
        sizeHeaderRow.setPadding(itemPadH, Math.round(12 * density), itemPadH, Math.round(2 * density));

        TextView sizeTitle = new TextView(this);
        sizeTitle.setText("Subtitle Size");
        sizeTitle.setTextColor(Color.parseColor("#94A3B8"));
        sizeTitle.setTextSize(12f);
        sizeTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sizeValueTv = new TextView(this);
        sizeValueTv.setText(SUB_SIZE_LABELS[initIdx]);
        sizeValueTv.setTextColor(Color.parseColor("#FF4D5A"));
        sizeValueTv.setTextSize(12f);
        sizeValueTv.setTypeface(null, Typeface.BOLD);

        sizeHeaderRow.addView(sizeTitle);
        sizeHeaderRow.addView(sizeValueTv);
        rightCol.addView(sizeHeaderRow);

        SeekBar sizeSlider = new SeekBar(this);
        sizeSlider.setMax(SUB_SIZE_VALUES.length - 1);
        sizeSlider.setProgress(initIdx);
        sizeSlider.setProgressTintList(ColorStateList.valueOf(Color.parseColor("#E50914")));
        sizeSlider.setThumbTintList(ColorStateList.valueOf(Color.parseColor("#E50914")));
        sizeSlider.setProgressBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#55FFFFFF")));
        sizeSlider.setPadding(itemPadH, Math.round(4 * density), itemPadH, Math.round(4 * density));
        rightCol.addView(sizeSlider);

        container.addView(leftCol);
        container.addView(divider);
        container.addView(rightCol);

        sizeSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (progress >= 0 && progress < SUB_SIZE_LABELS.length) {
                    sizeValueTv.setText(SUB_SIZE_LABELS[progress]);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                int idx = sb.getProgress();
                int newSize = SUB_SIZE_VALUES[idx];
                if (currentSubFontSize != newSize) {
                    snapshotCurrentPlaybackState();
                    currentSubFontSize = newSize;
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putInt(KEY_SUB_SIZE, newSize).apply();
                    long pos = (mediaPlayer != null && mediaPlayer.getTime() > 0L)
                            ? mediaPlayer.getTime() : getSavedWatchPosition();
                    if (!qualityOptions.isEmpty() && selectedQualityIndex >= 0 && selectedQualityIndex < qualityOptions.size()) {
                        activePlayUrl = buildLocalQualityPlaylist(qualityOptions.get(selectedQualityIndex));
                    }
                    Toast.makeText(VlcPlayerActivity.this, "Subtitle Size: " + SUB_SIZE_LABELS[idx], Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    playMediaFast(pos, lastAudioTrackId, lastSpuTrackId, true);
                }
            }
        });

        dialog.show();
        passRow.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
    }

    private TextView buildTvTrackRow(String label, boolean selected, int padH, int padV, float density) {
        TextView tv = new TextView(this);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        tv.setText((selected ? "✓  " : "    ") + label);
        tv.setTextSize(14f);
        tv.setTextColor(selected ? Color.WHITE : Color.parseColor("#C5CCD8"));
        tv.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        tv.setPadding(padH, padV, padH, padV);

        tv.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                GradientDrawable foc = new GradientDrawable();
                foc.setColor(Color.parseColor("#E50914"));
                foc.setCornerRadius(10 * density);
                foc.setStroke(Math.round(2 * density), Color.WHITE);
                v.setBackground(foc);
            } else {
                v.setBackground(null);
            }
        });
        return tv;
    }

    @Override
    public void onBackPressed() {
        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) {
            handler.removeCallbacks(hideControlsRunnable);
            controlsOverlay.setVisibility(View.GONE);
            controlsVisible = false;
            hideSystemUi();
            return;
        }
        snapshotCurrentPlaybackState();
        super.onBackPressed();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (mediaPlayer != null) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                if (controlsOverlay != null && controlsOverlay.getVisibility() != View.VISIBLE) {
                    togglePlayPause();
                    showControls();
                    return true;
                }
                if (seekBar != null && seekBar.hasFocus()) {
                    togglePlayPause();
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) {
                ensureMusicAudioHealthy();
                mediaPlayer.play();
                if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                snapshotCurrentPlaybackState();
                mediaPlayer.pause();
                if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                if (controlsOverlay == null || controlsOverlay.getVisibility() != View.VISIBLE) {
                    seekBy(10000L);
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                if (controlsOverlay == null || controlsOverlay.getVisibility() != View.VISIBLE) {
                    seekBy(-10000L);
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) {
                playAdjacentEpisode(1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
                playAdjacentEpisode(-1);
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onPause() {
        super.onPause();
        snapshotCurrentPlaybackState();
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            pausedByLifecycle = true;
            mediaPlayer.pause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isVpnOrProxyOrSnifferActive()) {
            killForSecurity();
            return;
        }
        hideSystemUi();
        ensureMusicAudioHealthy();
        if (isActivityFinished) return;

        long resumePos = getSavedWatchPosition();
        if (mediaPlayer == null || libVLC == null || (pausedByLifecycle && mediaPlayer.getLength() <= 0L)) {
            pausedByLifecycle = false;
            if (!qualityOptions.isEmpty() && selectedQualityIndex >= 0 && selectedQualityIndex < qualityOptions.size()) {
                activePlayUrl = buildLocalQualityPlaylist(qualityOptions.get(selectedQualityIndex));
            }
            playMediaFast(resumePos, lastAudioTrackId, lastSpuTrackId, false);
            return;
        }

        try {
            mediaPlayer.detachViews();
            mediaPlayer.attachViews(videoLayout, null, false, false);
            mediaPlayer.setVideoScale(scaleTypes[aspectMode]);
            if (speedIndex != 1) mediaPlayer.setRate(SPEED_VALUES[speedIndex]);
            if (resumePos > 3000L && Math.abs(mediaPlayer.getTime() - resumePos) > 4000L) {
                safeSeekTo(resumePos);
            }
            pendingAudioRestore = true;
            pendingSpuRestore = true;
            tryRestoreAudioAndSubTracks();
            if (pausedByLifecycle || !mediaPlayer.isPlaying()) mediaPlayer.play();
        } catch (Throwable e) {
            playMediaFast(resumePos, lastAudioTrackId, lastSpuTrackId, true);
        }
        pausedByLifecycle = false;
    }

    @Override
    protected void onStop() {
        super.onStop();
        snapshotCurrentPlaybackState();
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) {}
            pausedByLifecycle = true;
        }
    }

    @Override
    protected void onDestroy() {
        isActivityFinished = true;
        snapshotCurrentPlaybackState();
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (mediaPlayer != null) {
            try { mediaPlayer.detachViews(); } catch (Throwable ignored) {}
            try { mediaPlayer.release(); } catch (Throwable ignored) {}
            mediaPlayer = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Throwable ignored) {}
            libVLC = null;
        }
    }
}
