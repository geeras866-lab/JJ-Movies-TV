package com.jj.movies.tv;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class VlcPlayerActivity extends AppCompatActivity {

    public static final String EXTRA_URL = "video_url";
    public static final String EXTRA_TITLE = "video_title";

    private LibVLC libVLC;
    private MediaPlayer mediaPlayer;
    private VLCVideoLayout videoLayout;

    private LinearLayout osdOverlay;
    private ProgressBar loadingSpinner;
    private TextView titleView;
    private TextView timeView;
    private SeekBar seekBar;
    private Button btnRew, btnPlayPause, btnFwd, btnQuality, btnAudio, btnSub;

    private String originalUrl = "";
    private String videoTitle = "JJ Movies TV";

    // HLS Quality variants parsed from master.m3u8
    private static class HlsQuality {
        String label;
        String streamInfLine;
        String variantUrl;
        HlsQuality(String label, String streamInfLine, String variantUrl) {
            this.label = label;
            this.streamInfLine = streamInfLine;
            this.variantUrl = variantUrl;
        }
    }

    private final List<String> hlsAudioMediaLines = new ArrayList<>();
    private final List<HlsQuality> hlsQualities = new ArrayList<>();
    private int selectedQualityIndex = 0; // 0 = Auto
    private int pendingAudioTrackId = -1;
    private long pendingSeekMs = -1;

    private boolean isOsdVisible = true;
    private boolean isSeeking = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideOsdRunnable = this::hideOsd;
    private final Runnable progressRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);

        originalUrl = getIntent().getStringExtra(EXTRA_URL);
        if (originalUrl == null) originalUrl = getIntent().getStringExtra("url");
        videoTitle = getIntent().getStringExtra(EXTRA_TITLE);
        if (videoTitle == null) videoTitle = getIntent().getStringExtra("title");
        if (videoTitle == null || videoTitle.trim().isEmpty()) videoTitle = "JJ Movies TV";

        if (originalUrl == null || originalUrl.trim().isEmpty()) {
            Toast.makeText(this, "Invalid stream URL", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        buildPlayerUi();
        initVlc();
        startPlayback(originalUrl, 0);

        if (originalUrl.toLowerCase(Locale.US).contains(".m3u8")) {
            fetchHlsQualitiesAsync(originalUrl);
        }
    }

    private void buildPlayerUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        videoLayout = new VLCVideoLayout(this);
        root.addView(videoLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        loadingSpinner = new ProgressBar(this);
        FrameLayout.LayoutParams spParams = new FrameLayout.LayoutParams(120, 120, Gravity.CENTER);
        root.addView(loadingSpinner, spParams);

        osdOverlay = new LinearLayout(this);
        osdOverlay.setOrientation(LinearLayout.VERTICAL);
        osdOverlay.setGravity(Gravity.BOTTOM);
        osdOverlay.setPadding(48, 36, 48, 36);
        osdOverlay.setBackgroundColor(Color.parseColor("#88000000"));

        // Top Title
        titleView = new TextView(this);
        titleView.setText(videoTitle);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(22);
        titleView.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        osdOverlay.addView(titleView, titleParams);

        // Time + SeekBar
        timeView = new TextView(this);
        timeView.setText("00:00 / 00:00");
        timeView.setTextColor(Color.LTGRAY);
        timeView.setTextSize(14);
        osdOverlay.addView(timeView);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(false);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && mediaPlayer != null && mediaPlayer.getLength() > 0) {
                    long pos = (mediaPlayer.getLength() * progress) / 1000L;
                    mediaPlayer.setTime(pos);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { isSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) { isSeeking = false; scheduleHideOsd(); }
        });
        LinearLayout.LayoutParams sbParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbParams.setMargins(0, 8, 0, 18);
        osdOverlay.addView(seekBar, sbParams);

        // Control Buttons Row
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER_VERTICAL);

        btnRew = makeTvButton("⏪ -10s", v -> seekBy(-10000));
        btnPlayPause = makeTvButton("⏸ Pause", v -> togglePlayPause());
        btnFwd = makeTvButton("⏩ +10s", v -> seekBy(10000));
        btnQuality = makeTvButton("🎚 Quality: Auto", v -> showQualityDialog());
        btnAudio = makeTvButton("🔊 Audio", v -> showAudioDialog());
        btnSub = makeTvButton("💬 Subtitles", v -> showSubtitleDialog());

        btnQuality.setVisibility(View.GONE); // Shown automatically when HLS qualities load

        btnRow.addView(btnRew);
        btnRow.addView(btnPlayPause);
        btnRow.addView(btnFwd);
        btnRow.addView(btnQuality);
        btnRow.addView(btnAudio);
        btnRow.addView(btnSub);

        osdOverlay.addView(btnRow);
        root.addView(osdOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        btnPlayPause.requestFocus();
    }

    private Button makeTvButton(String text, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
        b.setPadding(26, 14, 26, 14);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 14, 0);
        b.setLayoutParams(lp);

        applyButtonStyle(b, false);
        b.setOnFocusChangeListener((v, hasFocus) -> {
            applyButtonStyle(b, hasFocus);
            if (hasFocus) scheduleHideOsd();
        });
        b.setOnClickListener(v -> {
            scheduleHideOsd();
            listener.onClick(v);
        });
        return b;
    }

    private void applyButtonStyle(Button b, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(14f);
        if (focused) {
            bg.setColor(Color.parseColor("#E50914"));
            bg.setStroke(4, Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#33FFFFFF"));
            bg.setStroke(2, Color.parseColor("#55FFFFFF"));
        }
        b.setBackground(bg);
    }

    private void initVlc() {
        ArrayList<String> args = new ArrayList<>();
        args.add("--no-drop-late-frames");
        args.add("--no-skip-frames");
        args.add("--network-caching=2500");
        args.add("--spdif"); // Dolby Atmos / AC3 / EAC3 passthrough
        args.add("--audio-time-stretch");

        libVLC = new LibVLC(this, args);
        mediaPlayer = new MediaPlayer(libVLC);
        mediaPlayer.attachViews(videoLayout, null, false, false);
        try {
            mediaPlayer.setAudioDigitalOutputEnabled(true);
        } catch (Throwable ignored) {}

        mediaPlayer.setEventListener(event -> {
            switch (event.type) {
                case MediaPlayer.Event.Buffering:
                    float pct = event.getBuffering();
                    runOnUiThread(() -> loadingSpinner.setVisibility(pct >= 100f ? View.GONE : View.VISIBLE));
                    break;
                case MediaPlayer.Event.Playing:
                    runOnUiThread(() -> {
                        loadingSpinner.setVisibility(View.GONE);
                        btnPlayPause.setText("⏸ Pause");
                        if (pendingSeekMs > 0) {
                            mediaPlayer.setTime(pendingSeekMs);
                            pendingSeekMs = -1;
                        }
                        if (pendingAudioTrackId != -1) {
                            mediaPlayer.setAudioTrack(pendingAudioTrackId);
                            pendingAudioTrackId = -1;
                        }
                    });
                    break;
                case MediaPlayer.Event.Paused:
                    runOnUiThread(() -> btnPlayPause.setText("▶ Play"));
                    break;
                case MediaPlayer.Event.EndReached:
                    runOnUiThread(this::finish);
                    break;
                case MediaPlayer.Event.EncounteredError:
                    runOnUiThread(() -> {
                        loadingSpinner.setVisibility(View.GONE);
                        Toast.makeText(this, "Playback error. Try another quality or server.", Toast.LENGTH_LONG).show();
                    });
                    break;
            }
        });
    }

    private void startPlayback(String mediaUriOrPath, long resumeMs) {
        if (mediaPlayer == null) return;
        loadingSpinner.setVisibility(View.VISIBLE);
        pendingSeekMs = resumeMs;

        Media media;
        if (mediaUriOrPath.startsWith("/")) {
            media = new Media(libVLC, mediaUriOrPath);
        } else {
            media = new Media(libVLC, Uri.parse(mediaUriOrPath));
        }
        media.setHWDecoderEnabled(true, false);
        media.addOption(":network-caching=2500");
        media.addOption(":http-referrer=https://jj-movies.pages.dev/");

        mediaPlayer.setMedia(media);
        media.release();
        mediaPlayer.play();

        handler.removeCallbacks(progressRunnable);
        handler.post(progressRunnable);
        showOsd();
    }

    // ---------- Parse master.m3u8 for Quality Levels (Preserves Separate Audio) ----------
    private void fetchHlsQualitiesAsync(String masterUrl) {
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(masterUrl).openConnection();
                conn.setRequestProperty("Referer", "https://jj-movies.pages.dev/");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                if (conn.getResponseCode() != 200) return;

                List<String> lines = new ArrayList<>();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) lines.add(line.trim());
                }

                URL baseUrl = new URL(masterUrl);
                List<String> audioLines = new ArrayList<>();
                List<HlsQuality> found = new ArrayList<>();
                found.add(new HlsQuality("Auto", "", masterUrl));

                Pattern uriPat = Pattern.compile("URI=\"([^\"]+)\"");
                Pattern namePat = Pattern.compile("NAME=\"([^\"]+)\"");
                Pattern resPat = Pattern.compile("RESOLUTION=\\d+x(\\d+)");

                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (line.startsWith("#EXT-X-MEDIA:TYPE=AUDIO")) {
                        Matcher m = uriPat.matcher(line);
                        if (m.find()) {
                            String absAudio = new URL(baseUrl, m.group(1)).toString();
                            audioLines.add(m.replaceFirst("URI=\"" + absAudio + "\""));
                        } else {
                            audioLines.add(line);
                        }
                    } else if (line.startsWith("#EXT-X-STREAM-INF:") && i + 1 < lines.size()) {
                        String nextLine = lines.get(i + 1);
                        if (nextLine.isEmpty() || nextLine.startsWith("#")) continue;

                        String label = "";
                        Matcher nm = namePat.matcher(line);
                        if (nm.find()) {
                            label = nm.group(1).replace("_", " ");
                        } else {
                            Matcher rm = resPat.matcher(line);
                            if (rm.find()) label = rm.group(1) + "p";
                            else label = "Quality " + found.size();
                        }
                        String absVariant = new URL(baseUrl, nextLine).toString();
                        found.add(new HlsQuality(label, line, absVariant));
                    }
                }

                if (found.size() > 1) {
                    runOnUiThread(() -> {
                        hlsAudioMediaLines.clear();
                        hlsAudioMediaLines.addAll(audioLines);
                        hlsQualities.clear();
                        hlsQualities.addAll(found);
                        btnQuality.setVisibility(View.VISIBLE);
                    });
                }
            } catch (Exception ignored) {}
        }).start();
    }

    private void showQualityDialog() {
        if (hlsQualities.isEmpty()) {
            Toast.makeText(this, "Only single quality available", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[hlsQualities.size()];
        for (int i = 0; i < hlsQualities.size(); i++) {
            labels[i] = hlsQualities.get(i).label;
        }

        new AlertDialog.Builder(this)
                .setTitle("Select Video Quality")
                .setSingleChoiceItems(labels, selectedQualityIndex, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == selectedQualityIndex) return;
                    selectedQualityIndex = which;
                    HlsQuality q = hlsQualities.get(which);
                    btnQuality.setText("🎚 Quality: " + q.label);
                    switchHlsQuality(q);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void switchHlsQuality(HlsQuality q) {
        long curPos = mediaPlayer != null ? mediaPlayer.getTime() : 0;
        pendingAudioTrackId = mediaPlayer != null ? mediaPlayer.getAudioTrack() : -1;

        if ("Auto".equals(q.label)) {
            startPlayback(originalUrl, curPos);
            return;
        }

        try {
            // Create a local master playlist with ONLY the chosen video quality + all shared audio tracks
            StringBuilder sb = new StringBuilder();
            sb.append("#EXTM3U\n#EXT-X-VERSION:4\n#EXT-X-INDEPENDENT-SEGMENTS\n");
            for (String audioLine : hlsAudioMediaLines) {
                sb.append(audioLine).append("\n");
            }
            sb.append(q.streamInfLine).append("\n");
            sb.append(q.variantUrl).append("\n");

            File localM3u8 = new File(getCacheDir(), "jj_selected_quality.m3u8");
            try (FileOutputStream fos = new FileOutputStream(localM3u8)) {
                fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            }
            startPlayback(localM3u8.getAbsolutePath(), curPos);
        } catch (Exception e) {
            Toast.makeText(this, "Quality switch failed", Toast.LENGTH_SHORT).show();
        }
    }

    private void showAudioDialog() {
        if (mediaPlayer == null) return;
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getAudioTracks();
        if (tracks == null || tracks.length == 0) {
            Toast.makeText(this, "No audio tracks found", Toast.LENGTH_SHORT).show();
            return;
        }
        int curId = mediaPlayer.getAudioTrack();
        String[] names = new String[tracks.length];
        int checked = 0;
        for (int i = 0; i < tracks.length; i++) {
            names[i] = tracks[i].name;
            if (tracks[i].id == curId) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Audio Track")
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    mediaPlayer.setAudioTrack(tracks[which].id);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showSubtitleDialog() {
        if (mediaPlayer == null) return;
        MediaPlayer.TrackDescription[] tracks = mediaPlayer.getSpuTracks();
        if (tracks == null || tracks.length == 0) {
            Toast.makeText(this, "No subtitles found", Toast.LENGTH_SHORT).show();
            return;
        }
        int curId = mediaPlayer.getSpuTrack();
        String[] names = new String[tracks.length];
        int checked = 0;
        for (int i = 0; i < tracks.length; i++) {
            names[i] = tracks[i].name;
            if (tracks[i].id == curId) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Subtitles")
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    mediaPlayer.setSpuTrack(tracks[which].id);
                    dialog.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void togglePlayPause() {
        if (mediaPlayer == null) return;
        if (mediaPlayer.isPlaying()) mediaPlayer.pause();
        else mediaPlayer.play();
    }

    private void seekBy(long deltaMs) {
        if (mediaPlayer == null) return;
        long len = mediaPlayer.getLength();
        long target = Math.max(0, mediaPlayer.getTime() + deltaMs);
        if (len > 0) target = Math.min(len, target);
        mediaPlayer.setTime(target);
        updateProgress();
    }

    private void updateProgress() {
        if (mediaPlayer == null || isSeeking) return;
        long len = mediaPlayer.getLength();
        long cur = mediaPlayer.getTime();
        if (len > 0) {
            seekBar.setProgress((int) ((cur * 1000L) / len));
            timeView.setText(formatMs(cur) + " / " + formatMs(len));
        }
    }

    private String formatMs(long ms) {
        long sec = Math.max(0, ms / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private void showOsd() {
        isOsdVisible = true;
        osdOverlay.setVisibility(View.VISIBLE);
        scheduleHideOsd();
    }

    private void hideOsd() {
        isOsdVisible = false;
        osdOverlay.setVisibility(View.GONE);
    }

    private void scheduleHideOsd() {
        handler.removeCallbacks(hideOsdRunnable);
        handler.postDelayed(hideOsdRunnable, 5000);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int code = event.getKeyCode();
            if (code == KeyEvent.KEYCODE_BACK) {
                if (isOsdVisible) {
                    hideOsd();
                    return true;
                }
                finish();
                return true;
            }
            if (!isOsdVisible) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
                    seekBy(-10000);
                    showOsd();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    seekBy(10000);
                    showOsd();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                    togglePlayPause();
                    showOsd();
                    return true;
                }
                if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
                    showOsd();
                    btnPlayPause.requestFocus();
                    return true;
                }
            } else {
                scheduleHideOsd();
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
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
        super.onDestroy();
    }
}
