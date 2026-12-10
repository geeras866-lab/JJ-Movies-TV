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

    private FrameLayout osdOverlay;
    private LinearLayout bufferingCard;
    private TextView bufferingText;
    private TextView titleView;
    private TextView curTimeView;
    private TextView totalTimeView;
    private SeekBar seekBar;

    private TextView btnBack;
    private TextView btnTracks;
    private TextView btnPlayPause;
    private TextView btnQuality;
    private TextView btnAspect;

    private String originalUrl = "";
    private String videoTitle = "JJ Movies TV";

    private final MediaPlayer.ScaleType[] scaleTypes = new MediaPlayer.ScaleType[]{
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN,
            MediaPlayer.ScaleType.SURFACE_FILL,
            MediaPlayer.ScaleType.SURFACE_16_9,
            MediaPlayer.ScaleType.SURFACE_ORIGINAL
    };
    private final String[] scaleLabels = new String[]{"Fit", "Zoom", "Fill", "16:9", "Original"};
    private int currentScaleIdx = 0;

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

        // Video Surface
        videoLayout = new VLCVideoLayout(this);
        root.addView(videoLayout, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Center JJ MOVIES Buffering Card
        bufferingCard = new LinearLayout(this);
        bufferingCard.setOrientation(LinearLayout.VERTICAL);
        bufferingCard.setGravity(Gravity.CENTER);
        bufferingCard.setPadding(52, 36, 52, 36);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.parseColor("#E611141C"));
        cardBg.setCornerRadius(28f);
        cardBg.setStroke(2, Color.parseColor("#66E50914"));
        bufferingCard.setBackground(cardBg);

        ProgressBar spinner = new ProgressBar(this);
        spinner.getIndeterminateDrawable().setTint(Color.parseColor("#E50914"));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(90, 90);
        spLp.bottomMargin = 16;
        bufferingCard.addView(spinner, spLp);

        TextView brandTxt = new TextView(this);
        brandTxt.setText("J J  M O V I E S");
        brandTxt.setTextColor(Color.parseColor("#CBD5E1"));
        brandTxt.setTextSize(13);
        brandTxt.setTypeface(null, Typeface.BOLD);
        bufferingCard.addView(brandTxt);

        bufferingText = new TextView(this);
        bufferingText.setText("Buffering 0%");
        bufferingText.setTextColor(Color.parseColor("#FF6B00"));
        bufferingText.setTextSize(12);
        bufferingText.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams btLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        btLp.topMargin = 6;
        bufferingCard.addView(bufferingText, btLp);

        FrameLayout.LayoutParams bcLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(bufferingCard, bcLp);

        // OSD Overlay
        osdOverlay = new FrameLayout(this);
        osdOverlay.setBackgroundColor(Color.parseColor("#55000000"));

        // Top Bar (Back Arrow + Centered Title)
        FrameLayout topBar = new FrameLayout(this);
        topBar.setPadding(42, 32, 42, 20);

        btnBack = makeIconButton("←", 22, v -> finish());
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL);
        topBar.addView(btnBack, backLp);

        titleView = new TextView(this);
        titleView.setText(videoTitle);
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(20);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        topBar.addView(titleView, titleLp);

        osdOverlay.addView(topBar, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Bottom Controls Container
        LinearLayout bottomBox = new LinearLayout(this);
        bottomBox.setOrientation(LinearLayout.VERTICAL);
        bottomBox.setPadding(48, 20, 48, 34);

        // Seek Row: curTime + SeekBar + totalTime
        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setOrientation(LinearLayout.HORIZONTAL);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);

        curTimeView = new TextView(this);
        curTimeView.setText("0:00");
        curTimeView.setTextColor(Color.WHITE);
        curTimeView.setTextSize(13);
        seekRow.addView(curTimeView);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setFocusable(false);
        seekBar.getProgressDrawable().setTint(Color.parseColor("#FF6B00"));
        seekBar.getThumb().setTint(Color.parseColor("#FF6B00"));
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
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.setMargins(20, 0, 20, 0);
        seekRow.addView(seekBar, sbLp);

        totalTimeView = new TextView(this);
        totalTimeView.setText("0:00");
        totalTimeView.setTextColor(Color.WHITE);
        totalTimeView.setTextSize(13);
        seekRow.addView(totalTimeView);

        bottomBox.addView(seekRow);

        // Bottom Action Row: Left (Tracks) | Center (Play/Pause) | Right (Quality + Fit)
        FrameLayout actionRow = new FrameLayout(this);
        LinearLayout.LayoutParams arLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        arLp.topMargin = 18;
        actionRow.setLayoutParams(arLp);

        btnTracks = makeIconButton("🔊 Audio / Sub", 14, v -> showTracksMenu());
        FrameLayout.LayoutParams trLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL);
        actionRow.addView(btnTracks, trLp);

        btnPlayPause = makeCirclePlayButton(v -> togglePlayPause());
        FrameLayout.LayoutParams ppLp = new FrameLayout.LayoutParams(124, 124, Gravity.CENTER);
        actionRow.addView(btnPlayPause, ppLp);

        LinearLayout rightGroup = new LinearLayout(this);
        rightGroup.setOrientation(LinearLayout.HORIZONTAL);
        rightGroup.setGravity(Gravity.CENTER_VERTICAL);

        btnQuality = makeIconButton("⚙ Auto", 14, v -> showQualityDialog());
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        qLp.rightMargin = 14;
        rightGroup.addView(btnQuality, qLp);

        btnAspect = makeIconButton("⛶ Fit", 14, v -> cycleAspectRatio());
        rightGroup.addView(btnAspect);

        FrameLayout.LayoutParams rgLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL);
        actionRow.addView(rightGroup, rgLp);

        bottomBox.addView(actionRow);

        osdOverlay.addView(bottomBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        root.addView(osdOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);
        btnPlayPause.requestFocus();
    }

    private TextView makeIconButton(String text, float textSizeSp, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(textSizeSp);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(26, 14, 26, 14);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        applyPillStyle(tv, false);

        tv.setOnFocusChangeListener((v, hasFocus) -> {
            applyPillStyle(tv, hasFocus);
            if (hasFocus) scheduleHideOsd();
        });
        tv.setOnClickListener(v -> {
            scheduleHideOsd();
            listener.onClick(v);
        });
        return tv;
    }

    private void applyPillStyle(TextView tv, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(24f);
        if (focused) {
            bg.setColor(Color.parseColor("#E50914"));
            bg.setStroke(4, Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#33FFFFFF"));
            bg.setStroke(2, Color.parseColor("#55FFFFFF"));
        }
        tv.setBackground(bg);
    }

    private TextView makeCirclePlayButton(View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText("⏸");
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(26);
        tv.setGravity(Gravity.CENTER);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        applyCircleStyle(tv, true);

        tv.setOnFocusChangeListener((v, hasFocus) -> {
            applyCircleStyle(tv, hasFocus);
            if (hasFocus) scheduleHideOsd();
        });
        tv.setOnClickListener(v -> {
            scheduleHideOsd();
            listener.onClick(v);
        });
        return tv;
    }

    private void applyCircleStyle(TextView tv, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (focused) {
            bg.setColor(Color.parseColor("#E50914"));
            bg.setStroke(5, Color.WHITE);
        } else {
            bg.setColor(Color.parseColor("#66000000"));
            bg.setStroke(4, Color.WHITE);
        }
        tv.setBackground(bg);
    }

    private void initVlc() {
        ArrayList<String> args = new ArrayList<>();
        args.add("--no-drop-late-frames");
        args.add("--no-skip-frames");
        args.add("--network-caching=2500");
        args.add("--spdif"); // Dolby Atmos / 5.1 passthrough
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
                    int pct = Math.round(event.getBuffering());
                    runOnUiThread(() -> {
                        if (pct >= 100) {
                            bufferingCard.setVisibility(View.GONE);
                        } else {
                            bufferingCard.setVisibility(View.VISIBLE);
                            bufferingText.setText("Buffering " + pct + "%");
                        }
                    });
                    break;
                case MediaPlayer.Event.Playing:
                    runOnUiThread(() -> {
                        bufferingCard.setVisibility(View.GONE);
                        btnPlayPause.setText("⏸");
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
                    runOnUiThread(() -> btnPlayPause.setText("▶"));
                    break;
                case MediaPlayer.Event.EndReached:
                    runOnUiThread(this::finish);
                    break;
                case MediaPlayer.Event.EncounteredError:
                    runOnUiThread(() -> {
                        bufferingCard.setVisibility(View.GONE);
                        Toast.makeText(this, "Playback error. Try another quality.", Toast.LENGTH_LONG).show();
                    });
                    break;
            }
        });
    }

    private void startPlayback(String mediaUriOrPath, long resumeMs) {
        if (mediaPlayer == null) return;
        bufferingCard.setVisibility(View.VISIBLE);
        bufferingText.setText("Buffering 0%");
        pendingSeekMs = resumeMs;

        Media media = mediaUriOrPath.startsWith("/")
                ? new Media(libVLC, mediaUriOrPath)
                : new Media(libVLC, Uri.parse(mediaUriOrPath));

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

    // ---------- Parse HLS master.m3u8 for Quality Selector ----------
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

                        String label;
                        Matcher nm = namePat.matcher(line);
                        if (nm.find()) {
                            label = nm.group(1).replace("_", " ");
                        } else {
                            Matcher rm = resPat.matcher(line);
                            label = rm.find() ? (rm.group(1) + "p") : ("Quality " + found.size());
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
                    });
                }
            } catch (Exception ignored) {}
        }).start();
    }

    private void showQualityDialog() {
        if (hlsQualities.size() <= 1) {
            Toast.makeText(this, "Single quality stream (Original HD)", Toast.LENGTH_SHORT).show();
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
                    btnQuality.setText("⚙ " + q.label);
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

    private void showTracksMenu() {
        String[] options = new String[]{"🔊 Audio Track", "💬 Subtitles", "⚙ Video Quality"};
        new AlertDialog.Builder(this)
                .setTitle("Player Tracks")
                .setItems(options, (d, which) -> {
                    if (which == 0) showAudioDialog();
                    else if (which == 1) showSubtitleDialog();
                    else showQualityDialog();
                })
                .show();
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

    private void cycleAspectRatio() {
        if (mediaPlayer == null) return;
        currentScaleIdx = (currentScaleIdx + 1) % scaleTypes.length;
        mediaPlayer.setVideoScale(scaleTypes[currentScaleIdx]);
        btnAspect.setText("⛶ " + scaleLabels[currentScaleIdx]);
        Toast.makeText(this, "Aspect: " + scaleLabels[currentScaleIdx], Toast.LENGTH_SHORT).show();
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
            curTimeView.setText(formatMs(cur));
            totalTimeView.setText(formatMs(len));
        }
    }

    private String formatMs(long ms) {
        long sec = Math.max(0, ms / 1000);
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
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
