package com.jjmovies.tv;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;

public class VlcPlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO_URL = "video_url";
    public static final String EXTRA_VIDEO_TITLE = "video_title";
    private static final String MOBILE_UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    private static final String SITE_REFERRER = "https://jj-movies.pages.dev/";

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private VLCVideoLayout videoLayout;

    private RelativeLayout controlsOverlay, tracksOverlay, resumeOverlay;
    private LinearLayout loadingBox, audioTracksContainer, subtitleTracksContainer;
    private SeekBar seekBar, subtitleSizeSeekBar;
    private TextView tvCurrentTime, tvTotalTime, tvTitle, tvBufferingText, tvSubtitleSizeVal, tvErrorBanner;
    private TextView tvResumeTitle, tvResumeSubtitle;
    private Button btnResumeContinue, btnResumeRestart;
    private ImageButton btnPlayPause, btnTracks;

    private SharedPreferences resumePrefs;
    private String resumeKey = "";
    private long pendingResumeMs = 0L;

    private String rawVideoUrl = "";
    private String safeVideoUrl = "";
    private String movieDisplayTitle = "JJ Movies TV";
    private int subtitleSizeIndex = 1;
    private final String[] subSizeLabels = { "Small", "Normal", "Large", "Extra Large" };
    private final String[] subRelValues = { "24", "18", "14", "10" };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean isUserSeeking = false;
    private boolean controlsVisible = true;
    private boolean audioTrackInitialized = false;
    private boolean hasStartedPlaying = false;
    private boolean progressSeen = false;
    private boolean probeRunning = false;
    private int aspectMode = 0;

    private int dpadSeekStreak = 0;
    private int lastSeekKeyCode = 0;
    private long lastSeekEventMs = 0L;

    private final MediaPlayer.ScaleType[] scaleTypes = {
        MediaPlayer.ScaleType.SURFACE_BEST_FIT,
        MediaPlayer.ScaleType.SURFACE_FILL,
        MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
        MediaPlayer.ScaleType.SURFACE_16_9
    };
    private final String[] scaleNames = { "Best Fit", "Fill Screen", "Zoom / Crop", "16:9" };

    private final Runnable hideControlsRunnable = () -> {
        if (controlsOverlay != null && mediaPlayer != null && mediaPlayer.isPlaying() && !isTracksOpen() && !isResumeOpen()) {
            controlsOverlay.setVisibility(View.GONE);
            controlsVisible = false;
            hideSystemUi();
        }
    };

    private final Runnable stuckAtZeroCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || progressSeen) return;
            long len = mediaPlayer != null ? mediaPlayer.getLength() : 0L;
            long cur = mediaPlayer != null ? mediaPlayer.getTime() : 0L;
            if (len > 0L || cur > 0L) {
                progressSeen = true;
                clearErrorMessage();
                return;
            }
            if (tvBufferingText != null && loadingBox != null && loadingBox.getVisibility() == View.VISIBLE) {
                tvBufferingText.setText("Loading stream...");
            }
            handler.postDelayed(this, 18000L);
        }
    };

    private final Runnable progressUpdater = new Runnable() {
        @Override
        public void run() {
            if (!isUserSeeking && !isResumeOpen() && mediaPlayer != null) {
                long total = mediaPlayer.getLength();
                long current = mediaPlayer.getTime();
                if (total > 0) {
                    hasStartedPlaying = true;
                    progressSeen = true;
                    clearErrorMessage();
                    seekBar.setMax((int) total);
                    seekBar.setProgress((int) Math.max(0, current));
                    tvCurrentTime.setText(formatTime(current));
                    tvTotalTime.setText(formatTime(total));
                    saveCurrentProgress(current, total);
                }
                if (!audioTrackInitialized && mediaPlayer.isPlaying()) {
                    ensureActiveAudioTrack();
                }
            }
            handler.postDelayed(this, 500);
        }
    };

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

    private void probeStreamStatus(final String reason) {
        if (probeRunning || safeVideoUrl == null || safeVideoUrl.isEmpty()) return;
        probeRunning = true;
        final String target = safeVideoUrl;
        new Thread(() -> {
            String result;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(target).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("User-Agent", MOBILE_UA);
                conn.setRequestProperty("Referer", SITE_REFERRER);
                conn.setRequestProperty("Range", "bytes=0-1023");
                int code = conn.getResponseCode();
                String type = conn.getContentType();
                String ranges = conn.getHeaderField("Accept-Ranges");
                String len = conn.getHeaderField("Content-Length");
                result = "HTTP " + code
                    + " | " + (type != null ? type : "no content-type")
                    + (ranges != null ? " | ranges: " + ranges : " | no Accept-Ranges")
                    + (len != null ? " | " + len + " bytes" : "");
                if (code != 200 && code != 206) {
                    result = reason + " -> " + result + "\nServer is blocking/rejecting the request";
                } else if (type != null && type.toLowerCase(Locale.US).contains("text/html")) {
                    result = reason + " -> " + result + "\nGot a web page, not a video";
                } else {
                    result = "";
                }
            } catch (Exception e) {
                result = reason + " -> Network error: " + e.getClass().getSimpleName()
                    + (e.getMessage() != null ? " (" + e.getMessage() + ")" : "");
            } finally {
                if (conn != null) conn.disconnect();
            }
            final String out = result;
            runOnUiThread(() -> {
                probeRunning = false;
                if (!isFinishing() && !progressSeen && out != null && !out.isEmpty()) {
                    showErrorMessage(out);
                }
            });
        }).start();
    }

    private String normalizeStreamTarget(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty()) return "";
        int qIdx = s.indexOf('?');
        String pathPart = qIdx >= 0 ? s.substring(0, qIdx) : s;
        String queryPart = qIdx >= 0 ? s.substring(qIdx) : "";
        pathPart = pathPart.replace(" ", "%20");
        return pathPart + queryPart;
    }

    private void saveCurrentProgress(long currentMs, long totalMs) {
        if (resumePrefs == null || resumeKey.isEmpty() || totalMs <= 0) return;
        if (currentMs > 15000L && currentMs < (totalMs - 30000L)) {
            resumePrefs.edit().putLong(resumeKey, currentMs).apply();
        } else if (currentMs >= (totalMs - 30000L)) {
            resumePrefs.edit().remove(resumeKey).apply();
        }
    }

    private void ensureActiveAudioTrack() {
        if (mediaPlayer == null) return;
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getAudioTracks();
        if (tracks != null && tracks.length > 0) {
            int cur = mediaPlayer.getAudioTrack();
            int bestTrackId = -1;
            int firstValidId = -1;

            for (MediaPlayer.TrackDescription td : tracks) {
                if (td == null || td.id == -1) continue;
                if (firstValidId == -1) firstValidId = td.id;
                String n = td.name != null ? td.name.toLowerCase(Locale.US) : "";
                if (n.contains("truehd") || n.contains("atmos") || n.contains("eac3") || n.contains("ddp") || n.contains("ac3") || n.contains("dolby") || n.contains("5.1")) {
                    bestTrackId = td.id;
                    break;
                }
            }

            if (bestTrackId != -1) {
                if (cur != bestTrackId) {
                    mediaPlayer.setAudioTrack(bestTrackId);
                }
            } else if (cur <= 0 && firstValidId != -1) {
                mediaPlayer.setAudioTrack(firstValidId);
            }
            audioTrackInitialized = true;
        }
    }

    private boolean isTracksOpen() {
        return tracksOverlay != null && tracksOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean isResumeOpen() {
        return resumeOverlay != null && resumeOverlay.getVisibility() == View.VISIBLE;
    }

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
            if (!isTracksOpen() && !isResumeOpen() && btnPlayPause != null && getCurrentFocus() == null) {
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
        if (hours > 0) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, mins, secs);
        }
        return String.format(Locale.US, "%d:%02d", mins, secs);
    }

    private String cleanRipperTags(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        s = s.replaceAll("(?i)\\b(team\\s*movies|1tamilmv|tamilmv|tamilrockers|movierulz|bolly4u|katmoviehd|vegamovies|uhdmovies|olamovies|filmyzilla|desiremovies|hdhub4u|mkvcinemas|ssrmovies|worldfree4u|telly|hon3y|psa|yify|rarbg|flux|ntb|cmrg|qxr|utr|tigole)\\b", " ");
        s = s.replaceAll("(?i)(www\\.[a-z0-9.-]+|@[a-z0-9_]+|t\\.me/\\S+)", " ");
        s = s.replaceAll("(?i)^track\\s*\\d+\\s*[-:|]?\\s*", "");
        s = s.replaceAll("\\[\\s*\\]", "").replaceAll("\\(\\s*\\)", "");
        s = s.replaceAll("\\s*-\\s*-\\s*", " - ");
        s = s.replaceAll("^[\\s\\-:|]+|[\\s\\-:|]+$", "");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    private String formatAudioTrackLabel(String raw, int fallbackNum) {
        String cleaned = cleanRipperTags(raw);
        cleaned = cleaned.replaceAll("(?i)^jj\\s*[-:|]?\\s*", "").trim();
        if (cleaned.isEmpty()) {
            cleaned = "TrueHD / Dolby Audio " + fallbackNum;
        }
        return "JJ - " + cleaned;
    }

    private String formatSubtitleTrackLabel(String raw, int fallbackNum) {
        String cleaned = cleanRipperTags(raw);
        cleaned = cleaned.replaceAll("(?i)^jj\\s*[-:|]?\\s*", "").trim();
        String safeMovie = movieDisplayTitle != null ? movieDisplayTitle.trim() : "Movie";
        if (!safeMovie.isEmpty() && cleaned.toLowerCase(Locale.US).startsWith(safeMovie.toLowerCase(Locale.US))) {
            cleaned = cleaned.substring(safeMovie.length()).replaceAll("^[\\s\\-:|]+", "").trim();
        }
        if (cleaned.isEmpty()) {
            return "JJ - " + safeMovie;
        }
        return "JJ - " + safeMovie + " - " + cleaned;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemUi();
        setContentView(R.layout.activity_vlc_player);

        rawVideoUrl = getIntent().getStringExtra(EXTRA_VIDEO_URL);
        if (rawVideoUrl == null || rawVideoUrl.trim().isEmpty()) {
            rawVideoUrl = getIntent().getStringExtra("VIDEO_URL");
        }
        String titleExtra = getIntent().getStringExtra(EXTRA_VIDEO_TITLE);
        if (titleExtra == null || titleExtra.trim().isEmpty()) {
            titleExtra = getIntent().getStringExtra("VIDEO_TITLE");
        }
        if (titleExtra != null && !titleExtra.trim().isEmpty()) {
            movieDisplayTitle = titleExtra.trim();
        }

        videoLayout = findViewById(R.id.vlc_video_layout);
        controlsOverlay = findViewById(R.id.controls_overlay);
        tracksOverlay = findViewById(R.id.tracks_overlay);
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

        if (tvTitle != null) tvTitle.setText(movieDisplayTitle);

        if (rawVideoUrl == null || rawVideoUrl.trim().isEmpty()) {
            showErrorMessage("Invalid or empty video URL");
            handler.postDelayed(this::finish, 2500);
            return;
        }

        safeVideoUrl = normalizeStreamTarget(rawVideoUrl);

        SharedPreferences prefs = getSharedPreferences("jj_tv_player", MODE_PRIVATE);
        resumePrefs = getSharedPreferences("jj_tv_resume_pos", MODE_PRIVATE);
        resumeKey = "pos_" + movieDisplayTitle.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "_");
        subtitleSizeIndex = Math.max(0, Math.min(3, prefs.getInt("sub_size_idx", 1)));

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
        if (tracksOverlay != null) tracksOverlay.setOnClickListener(v -> closeTracksPanel());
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
                @Override
                public void onStartTrackingTouch(SeekBar sb) {}
                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                    int idx = Math.max(0, Math.min(3, sb.getProgress()));
                    if (idx != subtitleSizeIndex) {
                        subtitleSizeIndex = idx;
                        prefs.edit().putInt("sub_size_idx", idx).apply();
                        long pos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
                        initVlcEngine(pos);
                    }
                }
            });
        }

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) {
                    tvCurrentTime.setText(formatTime(progress));
                    if (mediaPlayer != null && mediaPlayer.getLength() > 0) {
                        mediaPlayer.setTime(progress);
                    }
                }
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
                    mediaPlayer.setTime(sb.getProgress());
                }
                scheduleHideControls();
            }
        });
    }

    private void initVlcEngine(long resumePositionMs) {
        int prevAudio = mediaPlayer != null ? mediaPlayer.getAudioTrack() : -2;
        int prevSpu = mediaPlayer != null ? mediaPlayer.getSpuTrack() : -2;
        audioTrackInitialized = false;
        hasStartedPlaying = false;
        progressSeen = false;
        clearErrorMessage();
        handler.removeCallbacks(stuckAtZeroCheckRunnable);

        if (mediaPlayer != null) {
            mediaPlayer.stop();
            mediaPlayer.detachViews();
            mediaPlayer.release();
            mediaPlayer = null;
        }
        if (libVLC != null) {
            libVLC.release();
            libVLC = null;
        }

        ArrayList<String> options = new ArrayList<>();
        options.add("--audio-time-stretch");
        options.add("--audio-resampler=soxr");
        options.add("--network-caching=3000");
        options.add("--file-caching=1500");
        options.add("--http-reconnect");
        options.add("--freetype-rel-fontsize=" + subRelValues[subtitleSizeIndex]);

        libVLC = new LibVLC(this, options);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);

        final long targetResume = resumePositionMs;
        final boolean[] seekApplied = { false };

        mediaPlayer.setEventListener(event -> runOnUiThread(() -> {
            if (event.type == MediaPlayer.Event.Playing) {
                hasStartedPlaying = true;
                loadingBox.setVisibility(View.GONE);
                btnPlayPause.setImageResource(R.drawable.ic_vlc_pause);
                ensureActiveAudioTrack();
                if (targetResume > 0L && !seekApplied[0]) {
                    seekApplied[0] = true;
                    mediaPlayer.setTime(targetResume);
                    if (prevAudio != -2) mediaPlayer.setAudioTrack(prevAudio);
                    if (prevSpu != -2) mediaPlayer.setSpuTrack(prevSpu);
                }
                scheduleHideControls();
            } else if (event.type == MediaPlayer.Event.Paused) {
                btnPlayPause.setImageResource(R.drawable.ic_vlc_play);
                showControls();
            } else if (event.type == MediaPlayer.Event.Buffering) {
                float buf = event.getBuffering();
                if (buf >= 100f) {
                    loadingBox.setVisibility(View.GONE);
                } else {
                    loadingBox.setVisibility(View.VISIBLE);
                    if (tvBufferingText != null) {
                        tvBufferingText.setText("Buffering " + Math.max(0, (int) buf) + "%");
                    }
                }
            } else if (event.type == MediaPlayer.Event.EncounteredError) {
                handler.removeCallbacks(stuckAtZeroCheckRunnable);
                showErrorMessage("VLC Error: stream failed - checking server...");
                probeStreamStatus("VLC Error");
            }
        }));

        try {
            Media media = new Media(libVLC, Uri.parse(safeVideoUrl));
            media.setHWDecoderEnabled(true, true);
            media.addOption(":network-caching=3000");
            media.addOption(":http-reconnect");
            media.addOption(":http-user-agent=" + MOBILE_UA);
            media.addOption(":http-referrer=" + SITE_REFERRER);
            media.addOption(":freetype-rel-fontsize=" + subRelValues[subtitleSizeIndex]);
            mediaPlayer.setMedia(media);
            media.release();

            mediaPlayer.play();
            handler.postDelayed(stuckAtZeroCheckRunnable, 18000L);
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
        if (tracksOverlay != null) {
            tracksOverlay.setVisibility(View.GONE);
        }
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
        tv.setPadding(24, 22, 24, 22);
        tv.setFocusable(true);
        tv.setClickable(true);
        return tv;
    }

    private void populateTracksColumns() {
        if (mediaPlayer == null || audioTracksContainer == null || subtitleTracksContainer == null) return;

        audioTracksContainer.removeAllViews();
        int currentAudioId = mediaPlayer.getAudioTrack();
        TextView audioDisable = createTrackRowView("Disable", currentAudioId == -1);
        audioDisable.setOnClickListener(v -> {
            mediaPlayer.setAudioTrack(-1);
            populateTracksColumns();
        });
        audioTracksContainer.addView(audioDisable);

        View firstFocusTarget = audioDisable;
        MediaPlayer.TrackDescription[] audioTracks = mediaPlayer.getAudioTracks();
        int aIdx = 1;
        if (audioTracks != null) {
            for (MediaPlayer.TrackDescription td : audioTracks) {
                if (td.id == -1) continue;
                String cleanLabel = formatAudioTrackLabel(td.name, aIdx++);
                boolean selected = (td.id == currentAudioId);
                TextView row = createTrackRowView(cleanLabel, selected);
                final int trackId = td.id;
                row.setOnClickListener(v -> {
                    mediaPlayer.setAudioTrack(trackId);
                    populateTracksColumns();
                });
                audioTracksContainer.addView(row);
                if (selected) firstFocusTarget = row;
            }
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
                String cleanLabel = formatSubtitleTrackLabel(td.name, sIdx++);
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

        if (firstFocusTarget != null) {
            firstFocusTarget.requestFocus();
        }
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
        if (keyCode == lastSeekKeyCode && (now - lastSeekEventMs) < 900L) {
            dpadSeekStreak++;
        } else {
            dpadSeekStreak = 1;
        }
        lastSeekKeyCode = keyCode;
        lastSeekEventMs = now;

        if (event.getRepeatCount() >= 5 || dpadSeekStreak >= 6) return 60000L;
        if (event.getRepeatCount() >= 2 || dpadSeekStreak >= 3) return 30000L;
        return 10000L;
    }

    private void performSeekStep(int keyCode, KeyEvent event, int direction) {
        if (mediaPlayer == null) return;
        long stepMs = computeStepMs(keyCode, event);
        long curTime = Math.max(0L, mediaPlayer.getTime());
        long length = mediaPlayer.getLength();
        long target = curTime + (direction * stepMs);
        if (target < 0L) target = 0L;
        if (length > 0L && target > length) target = Math.max(0L, length - 2000L);

        mediaPlayer.setTime(target);
        if (length > 0L) {
            seekBar.setMax((int) length);
            seekBar.setProgress((int) target);
            tvCurrentTime.setText(formatTime(target));
            tvTotalTime.setText(formatTime(length));
        }

        long sec = stepMs / 1000L;
        String prefix = direction > 0 ? "+" : "-";
        Toast.makeText(this, prefix + sec + "s (" + formatTime(target) + ")", Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (isResumeOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                finish();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        if (isTracksOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
                closeTracksPanel();
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        if (mediaPlayer != null) {
            if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                togglePlayPause();
                showControls();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
                if (controlsVisible && getCurrentFocus() == seekBar) {
                    performSeekStep(keyCode, event, +1);
                    scheduleHideControls();
                    return true;
                }
                if (!controlsVisible) {
                    performSeekStep(keyCode, event, +1);
                    return true;
                }
                scheduleHideControls();
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
                if (controlsVisible && getCurrentFocus() == seekBar) {
                    performSeekStep(keyCode, event, -1);
                    scheduleHideControls();
                    return true;
                }
                if (!controlsVisible) {
                    performSeekStep(keyCode, event, -1);
                    return true;
                }
                scheduleHideControls();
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
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onStop() {
        super.onStop();
        handler.removeCallbacks(stuckAtZeroCheckRunnable);
        if (mediaPlayer != null) {
            saveCurrentProgress(mediaPlayer.getTime(), mediaPlayer.getLength());
            try { mediaPlayer.stop(); } catch (Exception ignored) {}
        }
    }

    @Override
    protected void onDestroy() {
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
