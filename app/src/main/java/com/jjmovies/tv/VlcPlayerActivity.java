package com.jjmovies.tv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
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
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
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
    public static final String EXTRA_EPISODES_JSON = "episodes_json";
    public static final String EXTRA_CURRENT_EP_ID = "current_ep_id";
    public static final String EXTRA_REFERER = "video_referer";
    public static final String EXTRA_USER_AGENT = "video_ua";

    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";
    private static final String DEFAULT_REFERRER = "https://jj-movies.pages.dev/";

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private VLCVideoLayout videoLayout;
    private AudioManager audioManager;
    private AudioFocusRequest audioFocusRequest;

    private RelativeLayout controlsOverlay, tracksOverlay, episodesOverlay, resumeOverlay;
    private LinearLayout loadingBox, qualityTracksContainer, audioTracksContainer, subtitleTracksContainer;
    private LinearLayout seasonTabsContainer, episodesListContainer;
    private SeekBar seekBar, subtitleSizeSeekBar;
    private TextView tvCurrentTime, tvTotalTime, tvTitle, tvBufferingText, tvSubtitleSizeVal, tvErrorBanner;
    private TextView tvResumeTitle, tvResumeSubtitle, tvEpisodesHeader, tvSeekHud;
    private Button btnResumeContinue, btnResumeRestart, btnEpisodes;
    private ImageButton btnPlayPause, btnTracks;

    private SharedPreferences playerPrefs;
    private SharedPreferences resumePrefs;
    private String resumeKey = "";
    private long pendingResumeMs = 0L;

    private String masterVideoUrl = "";
    private String activePlaybackUrl = "";
    private String activeReferer = DEFAULT_REFERRER;
    private String activeUserAgent = DEFAULT_UA;
    private String movieDisplayTitle = "JJ Movies TV";
    private String seriesTitle = "";
    private String currentEpId = "";

    private boolean dolbyPassthroughEnabled = true;
    private int subtitleSizeIndex = 1;
    private final String[] subSizeLabels = { "Small", "Normal", "Large", "Extra Large" };
    private final String[] subRelValues = { "24", "18", "14", "10" };

    private static class EpisodeItem {
        String id;
        int season;
        int episode;
        String title;
        String stream1;
        String stream2;
    }

    private static class QualityOption {
        final String label;
        final String url;
        final String streamInfLine;
        final int height;
        final boolean isAuto;
        final boolean isDirect;

        QualityOption(String label, String url, String streamInfLine, int height, boolean isAuto, boolean isDirect) {
            this.label = label;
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

    private final List<EpisodeItem> seriesEpisodes = new ArrayList<>();
    private final List<QualityOption> qualityOptions = new ArrayList<>();
    private final List<String> hlsAudioMediaLines = new ArrayList<>();
    private final List<ExternalAudioTrack> externalAudioTracks = new ArrayList<>();
    private final Set<Integer> trackIdsBeforeSlave = new HashSet<>();

    private int activeSeasonNum = 1;
    private int selectedQualityIndex = 0;
    private int playlistToggle = 0;
    private int activeExternalAudioIndex = -1;
    private int pendingSlaveTrackIndex = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isActivityFinished = false;
    private boolean isUserSeeking = false;
    private boolean controlsVisible = true;
    private boolean audioTrackInitialized = false;
    private boolean userDisabledAudio = false;
    private String userSelectedAudioName = "";
    private int userSelectedAudioIndex = -1;
    private boolean isSwitchingEpisode = false;
    private int aspectMode = 0;

    // Debounced smooth D-pad seek state
    private int dpadSeekStreak = 0;
    private int lastSeekKeyCode = 0;
    private long lastSeekEventMs = 0L;
    private long pendingSeekTargetMs = -1L;
    private long pendingSeekDeltaTotalMs = 0L;
    private long seekSettleUntilMs = 0L;
    private boolean isSeekDebouncing = false;

    private final MediaPlayer.ScaleType[] scaleTypes = {
        MediaPlayer.ScaleType.SURFACE_BEST_FIT,
        MediaPlayer.ScaleType.SURFACE_FILL,
        MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
        MediaPlayer.ScaleType.SURFACE_16_9
    };
    private final String[] scaleNames = { "Best Fit", "Fill Screen", "Zoom / Crop", "16:9" };

    private final Runnable hideControlsRunnable = () -> {
        if (controlsOverlay != null && mediaPlayer != null && mediaPlayer.isPlaying()
                && !isTracksOpen() && !isEpisodesOpen() && !isResumeOpen() && !isSeekDebouncing) {
            controlsOverlay.setVisibility(View.GONE);
            controlsVisible = false;
            hideSystemUi();
        }
    };

    private final Runnable hideSeekHudRunnable = () -> {
        if (tvSeekHud != null) tvSeekHud.setVisibility(View.GONE);
    };

    private final Runnable commitSeekRunnable = () -> {
        isSeekDebouncing = false;
        if (mediaPlayer != null && pendingSeekTargetMs >= 0L) {
            long target = pendingSeekTargetMs;
            pendingSeekTargetMs = -1L;
            pendingSeekDeltaTotalMs = 0L;
            seekSettleUntilMs = System.currentTimeMillis() + 900L;
            safeSeekTo(target);
        }
        handler.removeCallbacks(hideSeekHudRunnable);
        handler.postDelayed(hideSeekHudRunnable, 900L);
        scheduleHideControls();
    };

    private final Runnable progressUpdater = new Runnable() {
        @Override
        public void run() {
            boolean seekLocked = isUserSeeking || isSeekDebouncing || System.currentTimeMillis() < seekSettleUntilMs;
            if (!isActivityFinished && !seekLocked && !isResumeOpen() && mediaPlayer != null) {
                long total = mediaPlayer.getLength();
                long current = mediaPlayer.getTime();
                if (total > 0) {
                    clearErrorMessage();
                    seekBar.setMax((int) total);
                    seekBar.setProgress((int) Math.max(0, current));
                    tvCurrentTime.setText(formatTime(current));
                    tvTotalTime.setText(formatTime(total));
                    saveCurrentProgress(current, total);
                }
                if (!userDisabledAudio && mediaPlayer.isPlaying() && (!audioTrackInitialized || mediaPlayer.getAudioTrack() <= 0)) {
                    ensureActiveAudioTrack();
                }
            }
            if (!isActivityFinished) {
                handler.postDelayed(this, 500);
            }
        }
    };

    private void attachSeekHudOverlay() {
        if (controlsOverlay == null) return;
        ViewGroup parent = (ViewGroup) controlsOverlay.getParent();
        if (!(parent instanceof RelativeLayout)) return;

        float density = getResources().getDisplayMetrics().density;
        tvSeekHud = new TextView(this);
        tvSeekHud.setTextColor(Color.WHITE);
        tvSeekHud.setTextSize(17f);
        tvSeekHud.setTypeface(null, Typeface.BOLD);
        tvSeekHud.setGravity(Gravity.CENTER);
        tvSeekHud.setPadding(Math.round(24 * density), Math.round(12 * density), Math.round(24 * density), Math.round(12 * density));

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.parseColor("#E60D111C"));
        pillBg.setCornerRadius(999 * density);
        pillBg.setStroke(Math.round(1.6f * density), Color.parseColor("#CCE50914"));
        tvSeekHud.setBackground(pillBg);
        tvSeekHud.setVisibility(View.GONE);

        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
            RelativeLayout.LayoutParams.WRAP_CONTENT,
            RelativeLayout.LayoutParams.WRAP_CONTENT
        );
        lp.addRule(RelativeLayout.CENTER_HORIZONTAL);
        lp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
        lp.bottomMargin = Math.round(140 * density);
        parent.addView(tvSeekHud, lp);
    }

    private void showSeekHud(String text) {
        if (tvSeekHud == null) return;
        tvSeekHud.setText(text);
        tvSeekHud.setVisibility(View.VISIBLE);
        tvSeekHud.bringToFront();
        handler.removeCallbacks(hideSeekHudRunnable);
    }

    private void requestCinemaAudioFocus() {
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build();
                audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build();
                audioManager.requestAudioFocus(audioFocusRequest);
            } else {
                audioManager.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Throwable ignored) {}
    }

    private void abandonCinemaAudioFocus() {
        if (audioManager == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                audioManager.abandonAudioFocus(null);
            }
        } catch (Throwable ignored) {}
    }

    private String normalizeStreamTarget(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty()) return "";
        int qIdx = s.indexOf('?');
        String pathPart = qIdx >= 0 ? s.substring(0, qIdx) : s;
        String queryPart = qIdx >= 0 ? s.substring(qIdx) : "";
        pathPart = pathPart.replace(" ", "%20").replace("(", "%28").replace(")", "%29");
        return pathPart + queryPart;
    }

    // ---------- Safe Seek (Prevents External Audio Desync) ----------
    private void safeSeekTo(long targetMs) {
        if (mediaPlayer == null) return;
        long total = mediaPlayer.getLength();
        long clamped = Math.max(0L, targetMs);
        if (total > 0L) clamped = Math.min(total, clamped);

        if (activeExternalAudioIndex >= 0) {
            boolean wasPlaying = mediaPlayer.isPlaying();
            if (wasPlaying) mediaPlayer.pause();
            mediaPlayer.setTime(clamped, false);
            saveCurrentProgress(clamped, total);
            if (wasPlaying) {
                handler.postDelayed(() -> {
                    if (mediaPlayer != null && !isActivityFinished) {
                        mediaPlayer.setAudioDelay(0L);
                        mediaPlayer.play();
                    }
                }, 150);
            }
        } else {
            mediaPlayer.setTime(clamped, false);
            saveCurrentProgress(clamped, total);
        }
    }

    // ---------- External Audio Slave Helpers ----------
    private void parseExternalAudioTracks(String jsonStr) {
        externalAudioTracks.clear();
        activeExternalAudioIndex = -1;
        pendingSlaveTrackIndex = -1;
        if (jsonStr == null || jsonStr.trim().isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String url = normalizeStreamTarget(obj.optString("url", ""));
                if (url.isEmpty()) continue;
                String label = obj.optString("label", "").trim();
                if (label.isEmpty()) label = "Audio " + (i + 1);
                externalAudioTracks.add(new ExternalAudioTrack(label, url));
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
        userDisabledAudio = false;
        userSelectedAudioName = ext.label;

        MediaPlayer.TrackDescription[] currentTracks = mediaPlayer.getAudioTracks();
        if (ext.attached && hasTrackId(currentTracks, ext.assignedTrackId)) {
            mediaPlayer.setAudioTrack(ext.assignedTrackId);
            mediaPlayer.setAudioDelay(0L);
            if (showFeedback) Toast.makeText(this, "🔊 Audio: " + ext.label, Toast.LENGTH_SHORT).show();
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
            if (showFeedback) Toast.makeText(this, "🔊 Loading " + ext.label + "...", Toast.LENGTH_SHORT).show();
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 450);
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 1200);
            handler.postDelayed(this::bindNewlyAttachedExternalTrackId, 2400);
        } catch (Exception e) {
            pendingSlaveTrackIndex = -1;
            if (showFeedback) Toast.makeText(this, "Audio load failed: " + ext.label, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------- Direct HD/480p & HLS Quality Helpers ----------
    private void setupQualityList(String hdUrl, String saverUrl) {
        qualityOptions.clear();
        hlsAudioMediaLines.clear();
        if (!hdUrl.isEmpty()) {
            qualityOptions.add(new QualityOption("Auto (HD • Dolby)", hdUrl, "", 1080, true, true));
        }
        if (!saverUrl.isEmpty() && !saverUrl.equals(hdUrl)) {
            qualityOptions.add(new QualityOption("Data Saver (480p)", saverUrl, "", 480, false, true));
        }
        selectedQualityIndex = 0;
        masterVideoUrl = qualityOptions.isEmpty() ? "" : qualityOptions.get(0).url;
        activePlaybackUrl = masterVideoUrl;
    }

    private void fetchHlsQualitiesAsync(final String m3u8Url) {
        if (m3u8Url == null || !m3u8Url.toLowerCase(Locale.US).contains(".m3u8")) return;
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(m3u8Url).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(9000);
                conn.setReadTimeout(9000);
                conn.setRequestProperty("User-Agent", activeUserAgent);
                conn.setRequestProperty("Referer", activeReferer);
                conn.setRequestProperty("Accept", "*/*");
                if (conn.getResponseCode() != 200) return;

                List<String> lines = new ArrayList<>();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) lines.add(line.trim());
                }

                URI baseUri = URI.create(m3u8Url);
                List<String> audioLines = new ArrayList<>();
                List<QualityOption> parsed = new ArrayList<>();
                Set<String> seenLabels = new HashSet<>();

                Pattern uriPat = Pattern.compile("URI=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
                Pattern namePat = Pattern.compile("NAME=\"([^\"]+)\"", Pattern.CASE_INSENSITIVE);
                Pattern resPat = Pattern.compile("RESOLUTION=(\\d+)x(\\d+)", Pattern.CASE_INSENSITIVE);

                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (line.startsWith("#EXT-X-MEDIA:") && line.toUpperCase(Locale.US).contains("TYPE=AUDIO")) {
                        Matcher m = uriPat.matcher(line);
                        if (m.find()) {
                            String absAudio = baseUri.resolve(m.group(1)).toString();
                            audioLines.add(line.substring(0, m.start(1)) + absAudio + line.substring(m.end(1)));
                        } else {
                            audioLines.add(line);
                        }
                    } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
                        String nextLine = "";
                        for (int j = i + 1; j < lines.size(); j++) {
                            String cand = lines.get(j);
                            if (!cand.isEmpty() && !cand.startsWith("#")) {
                                nextLine = cand;
                                break;
                            }
                        }
                        if (nextLine.isEmpty()) continue;

                        int w = 0, h = 0;
                        Matcher rm = resPat.matcher(line);
                        if (rm.find()) {
                            try {
                                w = Integer.parseInt(rm.group(1));
                                h = Integer.parseInt(rm.group(2));
                            } catch (Exception ignored) {}
                        }
                        int longSide = Math.max(w, h);
                        int shortSide = Math.min(w, h);
                        Matcher nm = namePat.matcher(line);
                        String rawName = nm.find() ? nm.group(1).trim() : "";

                        String label;
                        int rank;
                        if (longSide >= 3200 || shortSide >= 1800) { label = "4K UHD (2160p)"; rank = 2160; }
                        else if (longSide >= 1600 || shortSide >= 960) { label = "Full HD (1080p)"; rank = 1080; }
                        else if (longSide >= 1100 || shortSide >= 650) { label = "HD (720p)"; rank = 720; }
                        else if (longSide >= 780 || shortSide >= 420) { label = "SD (480p)"; rank = 480; }
                        else if (longSide >= 580 || shortSide >= 300) { label = "Data Saver (360p)"; rank = 360; }
                        else { label = rawName.isEmpty() ? ("Quality " + (parsed.size() + 1)) : rawName.replace("_", " "); rank = 240; }

                        if (seenLabels.contains(label)) continue;
                        seenLabels.add(label);

                        String absVariant = baseUri.resolve(nextLine).toString();
                        parsed.add(new QualityOption(label, absVariant, line, rank, false, false));
                    }
                }

                if (!parsed.isEmpty()) {
                    Collections.sort(parsed, (a, b) -> Integer.compare(b.height, a.height));
                    List<QualityOption> finalList = new ArrayList<>();
                    finalList.add(new QualityOption("Auto (Recommended)", m3u8Url, "", 99999, true, false));
                    finalList.addAll(parsed);
                    runOnUiThread(() -> {
                        if (isActivityFinished) return;
                        hlsAudioMediaLines.clear();
                        hlsAudioMediaLines.addAll(audioLines);
                        qualityOptions.clear();
                        qualityOptions.addAll(finalList);
                        selectedQualityIndex = 0;
                        if (isTracksOpen()) populateTracksColumns();
                    });
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }

    private void switchQuality(int index) {
        if (index < 0 || index >= qualityOptions.size()) return;
        if (index == selectedQualityIndex) {
            closeTracksPanel();
            return;
        }
        selectedQualityIndex = index;
        QualityOption q = qualityOptions.get(index);
        long curPos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
        closeTracksPanel();

        if (q.isDirect || q.isAuto || hlsAudioMediaLines.isEmpty()) {
            activePlaybackUrl = q.url;
        } else {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-INDEPENDENT-SEGMENTS\n");
                for (String audioLine : hlsAudioMediaLines) sb.append(audioLine).append("\n");
                sb.append(q.streamInfLine).append("\n").append(q.url).append("\n");
                playlistToggle = (playlistToggle + 1) % 2;
                File localM3u8 = new File(getCacheDir(), "jj_tv_q_" + playlistToggle + ".m3u8");
                try (FileOutputStream fos = new FileOutputStream(localM3u8)) {
                    fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
                }
                activePlaybackUrl = localM3u8.getAbsolutePath();
            } catch (Exception e) {
                activePlaybackUrl = q.url;
            }
        }

        Toast.makeText(this, "🎬 " + q.label, Toast.LENGTH_SHORT).show();
        initVlcEngine(curPos);
    }

    private void showErrorMessage(String msg) {
        if (msg == null || msg.trim().isEmpty()) return;
        if (loadingBox != null) loadingBox.setVisibility(View.GONE);
        if (tvErrorBanner != null) {
            tvErrorBanner.setText(msg);
            tvErrorBanner.setVisibility(View.VISIBLE);
            tvErrorBanner.bringToFront();
        }
    }

    private void clearErrorMessage() {
        if (tvErrorBanner != null) {
            tvErrorBanner.setText("");
            tvErrorBanner.setVisibility(View.GONE);
        }
    }

    // ---------- Series Episodes Panel ----------
    private void parseEpisodesPayload(String jsonStr) {
        seriesEpisodes.clear();
        if (jsonStr == null || jsonStr.trim().isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(jsonStr);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                EpisodeItem item = new EpisodeItem();
                item.id = o.optString("id", "");
                item.season = o.optInt("season", 1);
                item.episode = o.optInt("episode", 1);
                item.title = o.optString("title", "");
                item.stream1 = o.optString("stream1", "");
                item.stream2 = o.optString("stream2", "");
                if (!item.stream1.isEmpty() || !item.stream2.isEmpty()) {
                    seriesEpisodes.add(item);
                }
            }
        } catch (Exception ignored) {}

        if (!seriesEpisodes.isEmpty()) {
            activeSeasonNum = seriesEpisodes.get(0).season;
            for (EpisodeItem ep : seriesEpisodes) {
                if (!currentEpId.isEmpty() && ep.id.equals(currentEpId)) {
                    activeSeasonNum = ep.season;
                    break;
                }
            }
            if (btnEpisodes != null) btnEpisodes.setVisibility(View.VISIBLE);
        }
    }

    private int findCurrentEpisodeIndex() {
        if (seriesEpisodes.isEmpty()) return -1;
        if (!currentEpId.isEmpty()) {
            for (int i = 0; i < seriesEpisodes.size(); i++) {
                if (seriesEpisodes.get(i).id.equals(currentEpId)) return i;
            }
        }
        return 0;
    }

    private String fetchJsonUrl(String targetUrl) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(targetUrl).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", DEFAULT_UA);
            conn.setRequestProperty("Referer", DEFAULT_REFERRER);
            conn.setRequestProperty("X-Requested-With", "JJMovies");
            if (conn.getResponseCode() == 200) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                return sb.toString();
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return "";
    }

    private void playEpisodeItem(EpisodeItem ep) {
        if (ep == null || isSwitchingEpisode) return;
        isSwitchingEpisode = true;
        closeEpisodesPanel();

        String prefix = !seriesTitle.isEmpty() ? seriesTitle : movieDisplayTitle;
        movieDisplayTitle = prefix + " • S" + ep.season + " • Episode " + ep.episode;
        currentEpId = ep.id;
        activeSeasonNum = ep.season;
        if (tvTitle != null) tvTitle.setText(movieDisplayTitle);
        resumeKey = "pos_" + movieDisplayTitle.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "_");

        if (loadingBox != null) {
            loadingBox.setVisibility(View.VISIBLE);
            if (tvBufferingText != null) tvBufferingText.setText("Loading Episode " + ep.episode + "...");
        }

        new Thread(() -> {
            String hdUrl = "";
            String saverUrl = "";
            String audioJson = "[]";
            try {
                String r1 = fetchJsonUrl(DEFAULT_REFERRER + "api/get-token?episode_id=" + Uri.encode(ep.id) + "&server=1&part=1");
                if (!r1.isEmpty()) hdUrl = new JSONObject(r1).optString("url", "");

                String r2 = fetchJsonUrl(DEFAULT_REFERRER + "api/get-token?episode_id=" + Uri.encode(ep.id) + "&server=1&part=2");
                if (!r2.isEmpty()) saverUrl = new JSONObject(r2).optString("url", "");

                String ra = fetchJsonUrl(DEFAULT_REFERRER + "api/get-token?episode_id=" + Uri.encode(ep.id) + "&server=audio");
                if (!ra.isEmpty()) {
                    JSONArray arr = new JSONObject(ra).optJSONArray("tracks");
                    if (arr != null) audioJson = arr.toString();
                }
            } catch (Exception ignored) {}

            final String fHd = normalizeStreamTarget(hdUrl);
            final String fSd = normalizeStreamTarget(saverUrl);
            final String fAud = audioJson;
            runOnUiThread(() -> {
                isSwitchingEpisode = false;
                if (isActivityFinished) return;
                if (fHd.isEmpty() && fSd.isEmpty()) {
                    Toast.makeText(VlcPlayerActivity.this, "Unable to load episode stream", Toast.LENGTH_SHORT).show();
                    return;
                }
                activeReferer = DEFAULT_REFERRER;
                activeUserAgent = DEFAULT_UA;
                setupQualityList(fHd, fSd);
                parseExternalAudioTracks(fAud);
                fetchHlsQualitiesAsync(masterVideoUrl);
                initVlcEngine(0L);
                showControls();
            });
        }).start();
    }

    private void playNextEpisodeIfAvailable(boolean autoAdvance) {
        int idx = findCurrentEpisodeIndex();
        if (idx >= 0 && idx + 1 < seriesEpisodes.size()) {
            EpisodeItem nextEp = seriesEpisodes.get(idx + 1);
            if (autoAdvance) {
                Toast.makeText(this, "Playing Next: S" + nextEp.season + " E" + nextEp.episode, Toast.LENGTH_SHORT).show();
            }
            playEpisodeItem(nextEp);
        } else if (!autoAdvance) {
            Toast.makeText(this, "No more episodes in this series", Toast.LENGTH_SHORT).show();
        }
    }

    private void openEpisodesPanel() {
        if (episodesOverlay == null || seriesEpisodes.isEmpty()) return;
        handler.removeCallbacks(hideControlsRunnable);
        if (tvEpisodesHeader != null) {
            tvEpisodesHeader.setText(!seriesTitle.isEmpty() ? seriesTitle : "Episodes");
        }
        renderEpisodesPanelContent();
        episodesOverlay.setVisibility(View.VISIBLE);
    }

    private void closeEpisodesPanel() {
        if (episodesOverlay != null) episodesOverlay.setVisibility(View.GONE);
        if (btnEpisodes != null && btnEpisodes.getVisibility() == View.VISIBLE) btnEpisodes.requestFocus();
        else if (btnPlayPause != null) btnPlayPause.requestFocus();
        scheduleHideControls();
    }

    private void renderEpisodesPanelContent() {
        if (seasonTabsContainer == null || episodesListContainer == null) return;
        seasonTabsContainer.removeAllViews();
        episodesListContainer.removeAllViews();

        Set<Integer> seasonsSet = new HashSet<>();
        for (EpisodeItem ep : seriesEpisodes) seasonsSet.add(ep.season);
        List<Integer> seasons = new ArrayList<>(seasonsSet);
        Collections.sort(seasons);
        if (!seasons.contains(activeSeasonNum) && !seasons.isEmpty()) activeSeasonNum = seasons.get(0);

        for (final Integer sNum : seasons) {
            Button sBtn = new Button(this);
            boolean isCurSeason = (sNum == activeSeasonNum);
            sBtn.setText("Season " + sNum);
            sBtn.setAllCaps(false);
            sBtn.setTextColor(Color.WHITE);
            sBtn.setTextSize(13f);
            sBtn.setTypeface(null, isCurSeason ? Typeface.BOLD : Typeface.NORMAL);
            sBtn.setBackgroundResource(R.drawable.bg_resume_btn);
            sBtn.setPadding(24, 10, 24, 10);
            sBtn.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = 12;
            sBtn.setLayoutParams(lp);
            sBtn.setOnClickListener(v -> {
                activeSeasonNum = sNum;
                renderEpisodesPanelContent();
            });
            seasonTabsContainer.addView(sBtn);
        }

        View firstEpFocus = null;
        for (final EpisodeItem ep : seriesEpisodes) {
            if (ep.season != activeSeasonNum) continue;
            boolean isPlayingNow = (!currentEpId.isEmpty() && currentEpId.equals(ep.id));
            String label = (isPlayingNow ? "▶ " : "") + "Episode " + ep.episode
                + (ep.title != null && !ep.title.isEmpty() ? "  •  " + ep.title : "");
            TextView row = createTrackRowView(label, isPlayingNow);
            row.setOnClickListener(v -> playEpisodeItem(ep));
            episodesListContainer.addView(row);
            if (isPlayingNow || firstEpFocus == null) firstEpFocus = row;
        }
        if (firstEpFocus != null) firstEpFocus.requestFocus();
    }

    private void saveCurrentProgress(long currentMs, long totalMs) {
        if (resumePrefs == null || resumeKey.isEmpty() || totalMs <= 0) return;
        if (currentMs > 15000L && currentMs < (totalMs - 30000L)) {
            resumePrefs.edit().putLong(resumeKey, currentMs).apply();
        } else if (currentMs >= (totalMs - 30000L)) {
            resumePrefs.edit().remove(resumeKey).apply();
        }
    }

    // ---------- Highest-Priority True Dolby Auto Track Selection ----------
    private int scoreDolbyTrack(String rawName) {
        if (rawName == null) return 0;
        String n = rawName.toLowerCase(Locale.US);
        if (n.contains("atmos") || n.contains("joc")) return 5;
        if (n.contains("truehd") || n.contains("dts-hd") || n.contains("mlp")) return 4;
        if (n.contains("eac3") || n.contains("ec-3") || n.contains("ddp") || n.contains("dd+")) return 3;
        if (n.contains("ac3") || n.contains("ac-3") || n.contains("dolby") || n.contains("dts")) return 2;
        if (n.contains("7.1") || n.contains("5.1")) return 1;
        return 0;
    }

    private void ensureActiveAudioTrack() {
        if (mediaPlayer == null || userDisabledAudio) return;

        if (activeExternalAudioIndex >= 0 && activeExternalAudioIndex < externalAudioTracks.size()) {
            ExternalAudioTrack ext = externalAudioTracks.get(activeExternalAudioIndex);
            if (!ext.attached) {
                activateExternalAudioTrack(activeExternalAudioIndex, false);
            } else if (hasTrackId(mediaPlayer.getAudioTracks(), ext.assignedTrackId)
                    && mediaPlayer.getAudioTrack() != ext.assignedTrackId) {
                mediaPlayer.setAudioTrack(ext.assignedTrackId);
                mediaPlayer.setAudioDelay(0L);
            }
            audioTrackInitialized = true;
            return;
        }

        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getAudioTracks();
        if (tracks == null || tracks.length == 0) return;

        int cur = mediaPlayer.getAudioTrack();
        int validIdx = 0, matchedByName = -1, matchedByIndex = -1, bestDolbyId = -1, bestDolbyScore = 0, firstValidId = -1;

        for (MediaPlayer.TrackDescription td : tracks) {
            if (td == null || td.id == -1) continue;
            if (firstValidId == -1) firstValidId = td.id;

            String cleanLabel = formatTrackLabel(td, true, validIdx + 1);
            if (!userSelectedAudioName.isEmpty() && cleanLabel.equalsIgnoreCase(userSelectedAudioName)) {
                matchedByName = td.id;
            }
            if (userSelectedAudioIndex >= 0 && validIdx == userSelectedAudioIndex) {
                matchedByIndex = td.id;
            }

            int score = scoreDolbyTrack(td.name);
            if (score > bestDolbyScore) {
                bestDolbyScore = score;
                bestDolbyId = td.id;
            }
            validIdx++;
        }

        int targetId = matchedByName != -1 ? matchedByName
            : (matchedByIndex != -1 ? matchedByIndex
            : (bestDolbyId != -1 ? bestDolbyId : firstValidId));

        if (targetId != -1 && cur != targetId) {
            mediaPlayer.setAudioTrack(targetId);
            mediaPlayer.setAudioDelay(0L);
        }
        audioTrackInitialized = true;
    }

    private boolean isTracksOpen() { return tracksOverlay != null && tracksOverlay.getVisibility() == View.VISIBLE; }
    private boolean isEpisodesOpen() { return episodesOverlay != null && episodesOverlay.getVisibility() == View.VISIBLE; }
    private boolean isResumeOpen() { return resumeOverlay != null && resumeOverlay.getVisibility() == View.VISIBLE; }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        );
    }

    private void showControls() {
        if (controlsOverlay != null) {
            controlsOverlay.setVisibility(View.VISIBLE);
            controlsVisible = true;
            if (!isTracksOpen() && !isEpisodesOpen() && !isResumeOpen() && btnPlayPause != null && getCurrentFocus() == null) {
                btnPlayPause.requestFocus();
            }
        }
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

    // ---------- Clean Track Labels ----------
    private String matchSingleLangKeyword(String segment) {
        if (segment == null || segment.isEmpty()) return "";
        String low = segment.toLowerCase(Locale.US).trim();
        if (low.contains("telugu") || Pattern.compile("\\b(tel)\\b").matcher(low).find()) return "Telugu";
        if (low.contains("tamil") || Pattern.compile("\\b(tam)\\b").matcher(low).find()) return "Tamil";
        if (low.contains("hindi") || Pattern.compile("\\b(hin)\\b").matcher(low).find()) return "Hindi";
        if (low.contains("malayalam") || Pattern.compile("\\b(mal)\\b").matcher(low).find()) return "Malayalam";
        if (low.contains("kannada") || Pattern.compile("\\b(kan)\\b").matcher(low).find()) return "Kannada";
        if (low.contains("english") || Pattern.compile("\\b(eng)\\b").matcher(low).find()) return "English";
        if (low.contains("japanese") || Pattern.compile("\\b(jpn|jap)\\b").matcher(low).find()) return "Japanese";
        if (low.contains("korean") || Pattern.compile("\\b(kor)\\b").matcher(low).find()) return "Korean";
        return "";
    }

    private String detectTrackLanguage(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher endBracket = Pattern.compile("\\[([^\\[\\]]+)\\]\\s*$").matcher(raw);
        if (endBracket.find()) {
            String lang = matchSingleLangKeyword(endBracket.group(1));
            if (!lang.isEmpty()) return lang;
        }
        String low = raw.toLowerCase(Locale.US);
        String[][] langs = {
            {"telugu", "Telugu"}, {"tamil", "Tamil"}, {"hindi", "Hindi"},
            {"malayalam", "Malayalam"}, {"kannada", "Kannada"}, {"english", "English"},
            {"japanese", "Japanese"}, {"korean", "Korean"}
        };
        int bestPos = -1;
        String bestLang = "";
        for (String[] pair : langs) {
            int pos = low.lastIndexOf(pair[0]);
            if (pos > bestPos) {
                bestPos = pos;
                bestLang = pair[1];
            }
        }
        return bestLang;
    }

    private String detectChannelBadge(String text) {
        if (text == null || text.isEmpty()) return "";
        String low = text.toLowerCase(Locale.US);
        if (low.contains("atmos") || low.contains("joc")) return "Atmos";
        if (low.contains("7.1") || low.contains("truehd") || low.contains("dts-hd")) return "7.1";
        if (low.contains("eac3") || low.contains("ddp") || low.contains("dd+")) return "DD+ 5.1";
        if (low.contains("5.1") || low.contains("dd5") || low.contains("ac3")) return "5.1";
        if (low.contains("2.0") || low.contains("stereo")) return "2.0";
        return "";
    }

    private String formatTrackLabel(MediaPlayer.TrackDescription tr, boolean isAudio, int trackNum) {
        if (tr == null || tr.id == -1) return "Disable";
        if (isAudio) {
            ExternalAudioTrack matchedExt = findExternalByAssignedId(tr.id);
            if (matchedExt != null) {
                String ch = detectChannelBadge(tr.name + " " + matchedExt.label);
                return ch.isEmpty() ? matchedExt.label : (matchedExt.label + " (" + ch + ")");
            }
        }
        String raw = tr.name != null ? tr.name.trim() : "";
        String lang = detectTrackLanguage(raw);
        if (!isAudio) return !lang.isEmpty() ? lang : (trackNum == 1 ? "English" : ("Subtitle " + trackNum));
        String ch = detectChannelBadge(raw);
        String base = lang.isEmpty() ? ("Audio " + trackNum) : lang;
        return ch.isEmpty() ? base : (base + " (" + ch + ")");
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();
        requestCinemaAudioFocus();
        setContentView(R.layout.activity_vlc_player);

        String hdUrl = normalizeStreamTarget(getIntent().getStringExtra(EXTRA_VIDEO_URL));
        String saverUrl = normalizeStreamTarget(getIntent().getStringExtra(EXTRA_SAVER_URL));
        String audioJson = getIntent().getStringExtra(EXTRA_AUDIO_TRACKS_JSON);
        String titleExtra = getIntent().getStringExtra(EXTRA_VIDEO_TITLE);
        String refExtra = getIntent().getStringExtra(EXTRA_REFERER);
        String uaExtra = getIntent().getStringExtra(EXTRA_USER_AGENT);

        if (refExtra != null && !refExtra.trim().isEmpty()) activeReferer = refExtra.trim();
        if (uaExtra != null && !uaExtra.trim().isEmpty()) activeUserAgent = uaExtra.trim();
        if (titleExtra != null && !titleExtra.trim().isEmpty()) movieDisplayTitle = titleExtra.trim();

        seriesTitle = getIntent().getStringExtra(EXTRA_SERIES_TITLE);
        if (seriesTitle == null) seriesTitle = "";
        currentEpId = getIntent().getStringExtra(EXTRA_CURRENT_EP_ID);
        if (currentEpId == null) currentEpId = "";
        String episodesJson = getIntent().getStringExtra(EXTRA_EPISODES_JSON);

        videoLayout = findViewById(R.id.vlc_video_layout);
        controlsOverlay = findViewById(R.id.controls_overlay);
        tracksOverlay = findViewById(R.id.tracks_overlay);
        episodesOverlay = findViewById(R.id.episodes_overlay);
        resumeOverlay = findViewById(R.id.resume_overlay);
        loadingBox = findViewById(R.id.vlc_loading_box);
        tvBufferingText = findViewById(R.id.tv_buffering_text);
        tvErrorBanner = findViewById(R.id.tv_error_banner);
        seekBar = findViewById(R.id.vlc_seekbar);
        tvCurrentTime = findViewById(R.id.tv_current_time);
        tvTotalTime = findViewById(R.id.tv_total_time);
        tvTitle = findViewById(R.id.tv_video_title);
        btnPlayPause = findViewById(R.id.btn_play_pause);
        btnTracks = findViewById(R.id.btn_tracks);
        btnEpisodes = findViewById(R.id.btn_episodes);
        tvEpisodesHeader = findViewById(R.id.tv_episodes_header);
        seasonTabsContainer = findViewById(R.id.season_tabs_container);
        episodesListContainer = findViewById(R.id.episodes_list_container);
        qualityTracksContainer = findViewById(R.id.quality_tracks_container);
        audioTracksContainer = findViewById(R.id.audio_tracks_container);
        subtitleTracksContainer = findViewById(R.id.subtitle_tracks_container);
        tvSubtitleSizeVal = findViewById(R.id.tv_subtitle_size_val);
        subtitleSizeSeekBar = findViewById(R.id.subtitle_size_seekbar);
        tvResumeTitle = findViewById(R.id.tv_resume_title);
        tvResumeSubtitle = findViewById(R.id.tv_resume_subtitle);
        btnResumeContinue = findViewById(R.id.btn_resume_continue);
        btnResumeRestart = findViewById(R.id.btn_resume_restart);

        ImageButton btnBack = findViewById(R.id.btn_back);
        ImageButton btnAspect = findViewById(R.id.btn_aspect);

        attachSeekHudOverlay();
        if (seekBar != null) seekBar.setKeyProgressIncrement(10000);

        if (tvTitle != null) tvTitle.setText(movieDisplayTitle);
        parseEpisodesPayload(episodesJson);
        setupQualityList(hdUrl, saverUrl);
        parseExternalAudioTracks(audioJson);
        fetchHlsQualitiesAsync(masterVideoUrl);

        if (activePlaybackUrl.isEmpty()) {
            showErrorMessage("Invalid or empty video URL");
            handler.postDelayed(this::finish, 2500);
            return;
        }

        playerPrefs = getSharedPreferences("jj_tv_player", MODE_PRIVATE);
        resumePrefs = getSharedPreferences("jj_tv_resume_pos", MODE_PRIVATE);
        resumeKey = "pos_" + movieDisplayTitle.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "_");
        subtitleSizeIndex = Math.max(0, Math.min(3, playerPrefs.getInt("sub_size_idx", 1)));
        dolbyPassthroughEnabled = playerPrefs.getBoolean("dolby_passthrough", true);

        if (tvSubtitleSizeVal != null) tvSubtitleSizeVal.setText(subSizeLabels[subtitleSizeIndex]);
        if (subtitleSizeSeekBar != null) subtitleSizeSeekBar.setProgress(subtitleSizeIndex);

        long savedPos = resumePrefs.getLong(resumeKey, 0L);
        if (savedPos > 15000L && resumeOverlay != null) {
            pendingResumeMs = savedPos;
            loadingBox.setVisibility(View.GONE);
            controlsOverlay.setVisibility(View.GONE);
            controlsVisible = false;
            if (tvResumeTitle != null) tvResumeTitle.setText(movieDisplayTitle);
            if (tvResumeSubtitle != null) tvResumeSubtitle.setText("Stopped at " + formatTime(savedPos));
            if (btnResumeContinue != null) btnResumeContinue.setText("▶ Continue (" + formatTime(savedPos) + ")");
            resumeOverlay.setVisibility(View.VISIBLE);
            if (btnResumeContinue != null) btnResumeContinue.requestFocus();
        } else {
            initVlcEngine(0L);
            scheduleHideControls();
        }

        handler.post(progressUpdater);

        if (btnResumeContinue != null) {
            btnResumeContinue.setOnClickListener(v -> {
                resumeOverlay.setVisibility(View.GONE);
                loadingBox.setVisibility(View.VISIBLE);
                initVlcEngine(pendingResumeMs);
                showControls();
            });
        }
        if (btnResumeRestart != null) {
            btnResumeRestart.setOnClickListener(v -> {
                resumeOverlay.setVisibility(View.GONE);
                resumePrefs.edit().remove(resumeKey).apply();
                pendingResumeMs = 0L;
                loadingBox.setVisibility(View.VISIBLE);
                initVlcEngine(0L);
                showControls();
            });
        }

        if (btnBack != null) btnBack.setOnClickListener(v -> finish());
        if (btnTracks != null) btnTracks.setOnClickListener(v -> openTracksPanel());
        if (btnEpisodes != null) btnEpisodes.setOnClickListener(v -> openEpisodesPanel());
        if (tracksOverlay != null) tracksOverlay.setOnClickListener(v -> closeTracksPanel());
        if (episodesOverlay != null) episodesOverlay.setOnClickListener(v -> closeEpisodesPanel());
        if (btnPlayPause != null) {
            btnPlayPause.setOnClickListener(v -> { togglePlayPause(); scheduleHideControls(); });
            if (!isResumeOpen()) btnPlayPause.requestFocus();
        }
        if (btnAspect != null) {
            btnAspect.setOnClickListener(v -> {
                aspectMode = (aspectMode + 1) % scaleTypes.length;
                if (mediaPlayer != null) mediaPlayer.setVideoScale(scaleTypes[aspectMode]);
                Toast.makeText(this, scaleNames[aspectMode], Toast.LENGTH_SHORT).show();
                scheduleHideControls();
            });
        }

        if (subtitleSizeSeekBar != null) {
            subtitleSizeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    int idx = Math.max(0, Math.min(3, progress));
                    if (tvSubtitleSizeVal != null) tvSubtitleSizeVal.setText(subSizeLabels[idx]);
                }
                @Override public void onStartTrackingTouch(SeekBar sb) {}
                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                    int idx = Math.max(0, Math.min(3, sb.getProgress()));
                    if (idx != subtitleSizeIndex) {
                        subtitleSizeIndex = idx;
                        playerPrefs.edit().putInt("sub_size_idx", idx).apply();
                        long pos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
                        initVlcEngine(pos);
                    }
                }
            });
        }

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && isUserSeeking) tvCurrentTime.setText(formatTime(progress));
            }
            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                isUserSeeking = true;
                handler.removeCallbacks(hideControlsRunnable);
            }
            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                isUserSeeking = false;
                if (mediaPlayer != null && mediaPlayer.getLength() > 0) {
                    seekSettleUntilMs = System.currentTimeMillis() + 900L;
                    safeSeekTo(sb.getProgress());
                }
                scheduleHideControls();
            }
        });
    }

    private void initVlcEngine(long resumePositionMs) {
        int prevSpu = mediaPlayer != null ? mediaPlayer.getSpuTrack() : -2;
        audioTrackInitialized = false;
        isSeekDebouncing = false;
        pendingSeekTargetMs = -1L;
        pendingSeekDeltaTotalMs = 0L;
        handler.removeCallbacks(commitSeekRunnable);
        clearErrorMessage();
        resetExternalAudioAttachmentFlags();

        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
            try { mediaPlayer.detachViews(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }

        ArrayList<String> options = new ArrayList<>();
        options.add("--aout=audiotrack");
        if (dolbyPassthroughEnabled) {
            options.add("--spdif");
        }
        options.add("--avcodec-hw=any");
        options.add("--no-audio-time-stretch");
        options.add("--no-drop-late-frames");
        options.add("--no-skip-frames");
        options.add("--network-caching=1800");
        options.add("--clock-jitter=0");
        options.add("--file-caching=800");
        options.add("--http-reconnect");
        options.add("--freetype-rel-fontsize=" + subRelValues[subtitleSizeIndex]);

        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);

        try {
            mediaPlayer.setAudioDigitalOutputEnabled(dolbyPassthroughEnabled);
        } catch (Throwable ignored) {}

        final long targetResume = resumePositionMs;
        final boolean[] seekApplied = { false };

        mediaPlayer.setEventListener(event -> runOnUiThread(() -> {
            if (isActivityFinished || mediaPlayer == null) return;
            if (event.type == MediaPlayer.Event.Playing) {
                loadingBox.setVisibility(View.GONE);
                btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
                if (!dolbyPassthroughEnabled) {
                    mediaPlayer.setVolume(100);
                }
                if (!userDisabledAudio) ensureActiveAudioTrack();
                if (targetResume > 2000L && !seekApplied[0]) {
                    seekApplied[0] = true;
                    handler.postDelayed(() -> {
                        if (mediaPlayer != null && !isActivityFinished) {
                            long syncPos = Math.abs(mediaPlayer.getTime() - targetResume) > 3000L
                                    ? targetResume
                                    : mediaPlayer.getTime();
                            mediaPlayer.setTime(syncPos, false);
                            mediaPlayer.setAudioDelay(0L);
                            if (!userDisabledAudio) ensureActiveAudioTrack();
                            if (prevSpu != -2) mediaPlayer.setSpuTrack(prevSpu);
                        }
                    }, 350);
                }
                scheduleHideControls();
            } else if (event.type == MediaPlayer.Event.ESAdded) {
                bindNewlyAttachedExternalTrackId();
                if (!userDisabledAudio) ensureActiveAudioTrack();
            } else if (event.type == MediaPlayer.Event.Paused) {
                btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
                showControls();
            } else if (event.type == MediaPlayer.Event.EndReached) {
                if (resumePrefs != null && !resumeKey.isEmpty()) resumePrefs.edit().remove(resumeKey).apply();
                if (!seriesEpisodes.isEmpty()) playNextEpisodeIfAvailable(true);
                else finish();
            } else if (event.type == MediaPlayer.Event.Buffering) {
                float buf = event.getBuffering();
                if (buf >= 100f) {
                    loadingBox.setVisibility(View.GONE);
                } else {
                    loadingBox.setVisibility(View.VISIBLE);
                    if (tvBufferingText != null) tvBufferingText.setText("Buffering " + Math.max(0, (int) buf) + "%");
                }
            } else if (event.type == MediaPlayer.Event.EncounteredError) {
                showErrorMessage("Playback error. Try switching quality or server.");
            }
        }));

        try {
            Media media = activePlaybackUrl.startsWith("/")
                ? new Media(libVLC, activePlaybackUrl)
                : new Media(libVLC, Uri.parse(activePlaybackUrl));
            media.setHWDecoderEnabled(true, false);
            if (dolbyPassthroughEnabled) {
                media.addOption(":spdif");
            }
            media.addOption(":network-caching=1800");
            media.addOption(":file-caching=800");
            media.addOption(":http-reconnect");
            media.addOption(":http-user-agent=" + activeUserAgent);
            media.addOption(":http-referrer=" + activeReferer);
            media.addOption(":freetype-rel-fontsize=" + subRelValues[subtitleSizeIndex]);
            if (resumePositionMs > 2000L) {
                media.addOption(String.format(Locale.US, ":start-time=%.2f", resumePositionMs / 1000.0f));
            }
            mediaPlayer.setMedia(media);
            media.release();
            mediaPlayer.play();
        } catch (Exception ex) {
            showErrorMessage("Media Init Error: " + ex.getMessage());
        }
    }

    private void openTracksPanel() {
        if (tracksOverlay == null) return;
        handler.removeCallbacks(hideControlsRunnable);
        populateTracksColumns();
        tracksOverlay.setVisibility(View.VISIBLE);
    }

    private void closeTracksPanel() {
        if (tracksOverlay != null) tracksOverlay.setVisibility(View.GONE);
        if (btnTracks != null) btnTracks.requestFocus();
        scheduleHideControls();
    }

    private TextView createTrackRowView(String label, boolean isSelected) {
        TextView tv = new TextView(this);
        tv.setText((isSelected ? "✓  " : "     ") + label);
        tv.setTextColor(isSelected ? Color.WHITE : Color.parseColor("#CBD5E1"));
        tv.setTextSize(14f);
        tv.setTypeface(null, isSelected ? Typeface.BOLD : Typeface.NORMAL);
        tv.setBackgroundResource(R.drawable.bg_track_item);
        tv.setPadding(20, 20, 20, 20);
        tv.setFocusable(true);
        tv.setClickable(true);
        return tv;
    }

    private void populateTracksColumns() {
        if (mediaPlayer == null || audioTracksContainer == null || subtitleTracksContainer == null) return;

        View firstQualityFocus = null;
        if (qualityTracksContainer != null) {
            qualityTracksContainer.removeAllViews();
            for (int i = 0; i < qualityOptions.size(); i++) {
                final int idx = i;
                boolean selected = (idx == selectedQualityIndex);
                TextView row = createTrackRowView(qualityOptions.get(i).label, selected);
                row.setOnClickListener(v -> switchQuality(idx));
                qualityTracksContainer.addView(row);
                if (selected || firstQualityFocus == null) firstQualityFocus = row;
            }
        }

        audioTracksContainer.removeAllViews();

        TextView dolbyToggleRow = createTrackRowView(
            dolbyPassthroughEnabled ? "🔊 Dolby Passthrough: ON" : "🔊 Dolby Passthrough: OFF (PCM)",
            dolbyPassthroughEnabled
        );
        dolbyToggleRow.setTextColor(dolbyPassthroughEnabled ? Color.parseColor("#FBBF24") : Color.parseColor("#94A3B8"));
        dolbyToggleRow.setOnClickListener(v -> {
            dolbyPassthroughEnabled = !dolbyPassthroughEnabled;
            if (playerPrefs != null) {
                playerPrefs.edit().putBoolean("dolby_passthrough", dolbyPassthroughEnabled).apply();
            }
            long curPos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
            closeTracksPanel();
            Toast.makeText(
                this,
                dolbyPassthroughEnabled ? "🔊 True Dolby Passthrough: ON" : "Audio: PCM Decode Mode",
                Toast.LENGTH_SHORT
            ).show();
            initVlcEngine(curPos);
        });
        audioTracksContainer.addView(dolbyToggleRow);

        int currentAudioId = mediaPlayer.getAudioTrack();
        TextView audioDisable = createTrackRowView("Disable", currentAudioId == -1 && activeExternalAudioIndex < 0);
        audioDisable.setOnClickListener(v -> {
            activeExternalAudioIndex = -1;
            pendingSlaveTrackIndex = -1;
            userDisabledAudio = true;
            userSelectedAudioName = "";
            userSelectedAudioIndex = -1;
            mediaPlayer.setAudioTrack(-1);
            populateTracksColumns();
        });
        audioTracksContainer.addView(audioDisable);

        View firstAudioFocus = dolbyToggleRow;
        MediaPlayer.TrackDescription[] audioTracks = mediaPlayer.getAudioTracks();
        int aIdx = 1;
        if (audioTracks != null) {
            for (MediaPlayer.TrackDescription td : audioTracks) {
                if (td.id == -1 || findExternalByAssignedId(td.id) != null) continue;
                final int trackPos = aIdx - 1;
                final String cleanLabel = formatTrackLabel(td, true, aIdx++);
                boolean selected = (activeExternalAudioIndex < 0) && (td.id == currentAudioId);
                TextView row = createTrackRowView(cleanLabel, selected);
                final int trackId = td.id;
                row.setOnClickListener(v -> {
                    activeExternalAudioIndex = -1;
                    pendingSlaveTrackIndex = -1;
                    userDisabledAudio = false;
                    userSelectedAudioName = cleanLabel;
                    userSelectedAudioIndex = trackPos;
                    mediaPlayer.setAudioTrack(trackId);
                    mediaPlayer.setAudioDelay(0L);
                    populateTracksColumns();
                });
                audioTracksContainer.addView(row);
                if (selected) firstAudioFocus = row;
            }
        }

        for (int i = 0; i < externalAudioTracks.size(); i++) {
            final int extIdx = i;
            ExternalAudioTrack ext = externalAudioTracks.get(i);
            boolean selected = (activeExternalAudioIndex == extIdx)
                    || (ext.attached && ext.assignedTrackId == currentAudioId);
            TextView row = createTrackRowView("🔊 " + ext.label, selected);
            row.setOnClickListener(v -> {
                activateExternalAudioTrack(extIdx, true);
                closeTracksPanel();
            });
            audioTracksContainer.addView(row);
            if (selected) firstAudioFocus = row;
        }

        subtitleTracksContainer.removeAllViews();
        int currentSpuId = mediaPlayer.getSpuTrack();
        TextView subDisable = createTrackRowView("Disable", currentSpuId == -1);
        subDisable.setOnClickListener(v -> {
            mediaPlayer.setSpuTrack(-1);
            populateTracksColumns();
        });
        subtitleTracksContainer.addView(subDisable);

        MediaPlayer.TrackDescription[] spuTracks = mediaPlayer.getSpuTracks();
        int sIdx = 1;
        if (spuTracks != null) {
            for (MediaPlayer.TrackDescription td : spuTracks) {
                if (td.id == -1) continue;
                String cleanLabel = formatTrackLabel(td, false, sIdx++);
                boolean selected = (td.id == currentSpuId);
                TextView row = createTrackRowView(cleanLabel, selected);
                final int spuId = td.id;
                row.setOnClickListener(v -> {
                    mediaPlayer.setSpuTrack(spuId);
                    populateTracksColumns();
                });
                subtitleTracksContainer.addView(row);
            }
        }

        View focusTarget = firstQualityFocus != null ? firstQualityFocus : firstAudioFocus;
        if (focusTarget != null) focusTarget.requestFocus();
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) return;
        if (mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
            btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
        } else {
            mediaPlayer.play();
            btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
        }
    }

    private long computeStepMs(int keyCode, KeyEvent event) {
        long now = System.currentTimeMillis();
        if (keyCode == lastSeekKeyCode && (now - lastSeekEventMs) < 900L) dpadSeekStreak++;
        else dpadSeekStreak = 1;
        lastSeekKeyCode = keyCode;
        lastSeekEventMs = now;
        if (event.getRepeatCount() >= 6 || dpadSeekStreak >= 8) return 60000L;
        if (event.getRepeatCount() >= 3 || dpadSeekStreak >= 4) return 30000L;
        return 10000L;
    }

    // Smooth accumulative seek: moves SeekBar + HUD instantly and commits once after 420ms
    private void performSeekStep(int keyCode, KeyEvent event, int direction) {
        if (mediaPlayer == null) return;
        long length = mediaPlayer.getLength();
        long stepMs = computeStepMs(keyCode, event);

        if (!isSeekDebouncing || pendingSeekTargetMs < 0L) {
            pendingSeekTargetMs = Math.max(0L, mediaPlayer.getTime());
            pendingSeekDeltaTotalMs = 0L;
        }

        long delta = direction * stepMs;
        long nextTarget = pendingSeekTargetMs + delta;
        if (nextTarget < 0L) nextTarget = 0L;
        if (length > 0L && nextTarget > length - 2000L) nextTarget = Math.max(0L, length - 2000L);

        pendingSeekDeltaTotalMs += (nextTarget - pendingSeekTargetMs);
        pendingSeekTargetMs = nextTarget;
        isSeekDebouncing = true;

        if (!controlsVisible && controlsOverlay != null) {
            controlsOverlay.setVisibility(View.VISIBLE);
            controlsVisible = true;
            if (seekBar != null) seekBar.requestFocus();
        }
        handler.removeCallbacks(hideControlsRunnable);

        if (length > 0L && seekBar != null) {
            seekBar.setMax((int) length);
            seekBar.setProgress((int) pendingSeekTargetMs);
            if (tvCurrentTime != null) tvCurrentTime.setText(formatTime(pendingSeekTargetMs));
            if (tvTotalTime != null) tvTotalTime.setText(formatTime(length));
        }

        long absSec = Math.abs(pendingSeekDeltaTotalMs) / 1000L;
        String deltaText = (pendingSeekDeltaTotalMs >= 0L ? "⏩ +" : "⏪ -") + absSec + "s";
        showSeekHud(deltaText + "  •  " + formatTime(pendingSeekTargetMs));

        handler.removeCallbacks(commitSeekRunnable);
        handler.postDelayed(commitSeekRunnable, 420L);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int keyCode = event.getKeyCode();
        int action = event.getAction();

        if (isResumeOpen()) {
            if (action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                finish();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if (isEpisodesOpen()) {
            if (action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                closeEpisodesPanel();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }
        if (isTracksOpen()) {
            if (action == KeyEvent.ACTION_DOWN && (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE)) {
                closeTracksPanel();
                return true;
            }
            return super.dispatchKeyEvent(event);
        }

        if (mediaPlayer != null) {
            boolean isRightSeekKey = (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
            boolean isLeftSeekKey = (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND);
            boolean isDirectMediaSeek = (keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND);

            // Intercept BEFORE SeekBar's broken native key increment ever runs
            if (isRightSeekKey || isLeftSeekKey) {
                boolean shouldSeek = isDirectMediaSeek || !controlsVisible || getCurrentFocus() == seekBar || isSeekDebouncing;
                if (shouldSeek) {
                    if (action == KeyEvent.ACTION_DOWN) {
                        performSeekStep(keyCode, event, isRightSeekKey ? +1 : -1);
                    }
                    return true;
                }
                if (action == KeyEvent.ACTION_DOWN) {
                    scheduleHideControls();
                }
            }

            if (action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    togglePlayPause();
                    showControls();
                    return true;
                }
                if (controlsVisible && getCurrentFocus() == seekBar
                        && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) {
                    if (isSeekDebouncing && pendingSeekTargetMs >= 0L) {
                        handler.removeCallbacks(commitSeekRunnable);
                        commitSeekRunnable.run();
                    } else {
                        togglePlayPause();
                    }
                    scheduleHideControls();
                    return true;
                }
                if (!controlsVisible) {
                    if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                        showControls();
                        if (btnPlayPause != null) btnPlayPause.requestFocus();
                        return true;
                    }
                    if (keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_MENU) {
                        openTracksPanel();
                        return true;
                    }
                } else {
                    if (keyCode == KeyEvent.KEYCODE_MENU) {
                        openTracksPanel();
                        return true;
                    }
                    scheduleHideControls();
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mediaPlayer != null) {
            saveCurrentProgress(mediaPlayer.getTime(), mediaPlayer.getLength());
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
        isActivityFinished = true;
        abandonCinemaAudioFocus();
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        if (mediaPlayer != null) {
            try { mediaPlayer.detachViews(); } catch (Exception ignored) {}
            try { mediaPlayer.release(); } catch (Exception ignored) {}
            mediaPlayer = null;
        }
        if (libVLC != null) {
            try { libVLC.release(); } catch (Exception ignored) {}
            libVLC = null;
        }
    }
}
