package com.example.compressor;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.media.*;
import android.media.MediaCodec.BufferInfo;
import java.nio.ByteBuffer;
import java.util.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.transformer.*;
import java.io.*;
import java.nio.file.Files;

public class MainActivity extends Activity {
    private final int[] rates = {1, 2, 3, 4, 6, 10};
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Uri video;
    private long seconds;
    private Spinner spinner;
    private TextView info;
    private Button pick, start, trim;
    private EditText times;
    private VideoView preview;
    private MediaPlayer player;
    private SeekBar bar;
    private TextView clock;
    private int target = -1, mark = -1;
    private Transformer transformer;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 120, 32, 48);
        pick = new Button(this);
        pick.setText("Video select korun");
        spinner = new Spinner(this);
        String[] labels = new String[rates.length];
        for (int i = 0; i < rates.length; i++) labels[i] = rates[i] + " Mbps";
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, labels));
        spinner.setSelection(2);
        info = new TextView(this);
        info.setTextSize(18);
        start = new Button(this);
        start.setText("Compress");
        start.setEnabled(false);
        times = new EditText(this);
        times.setHint("Trim: je ongsho rakhben\n00:10-05:00\n20:00-32:30");
        times.setMinLines(3);
        trim = new Button(this);
        trim.setText("Lossless trim");
        trim.setEnabled(false);
        trim.setOnClickListener(v -> trim());
        preview = new VideoView(this);
        clock = new TextView(this);
        bar = new SeekBar(this);
        LinearLayout jump = row(
                button("-5s", () -> seek(position() - 5000)), button("-1s", () -> seek(position() - 1000)),
                button("Play", () -> { if (preview.isPlaying()) preview.pause(); else preview.start(); }),
                button("+1s", () -> seek(position() + 1000)), button("+5s", () -> seek(position() + 5000)));
        LinearLayout marks = row(
                button("Shuru", () -> {
                    mark = position() / 1000;
                    info.setText("Shuru: " + time(mark) + ", ebar sesh e giye Sesh chapun");
                }),
                button("Sesh", () -> {
                    int end = (position() + 999) / 1000;
                    if (mark < 0 || end <= mark) { info.setText("Age Shuru chapun"); return; }
                    String old = times.getText().toString().trim();
                    times.setText((old.isEmpty() ? "" : old + "\n") + time(mark) + "-" + time(end));
                    info.setText("Ongsho jog holo");
                    mark = -1;
                }));
        box.addView(pick);
        box.addView(preview, new LinearLayout.LayoutParams(-1, (int) (220 * getResources().getDisplayMetrics().density)));
        for (View v : new View[]{clock, bar, jump, marks, info, times, trim, spinner, start}) box.addView(v);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);

        preview.setOnPreparedListener(mp -> {
            player = mp;
            bar.setMax(mp.getDuration());
            mp.setOnSeekCompleteListener(done -> target = -1);
            seek(0);
        });
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int value, boolean user) { if (user) seek(value); }
            public void onStartTrackingTouch(SeekBar b) { preview.pause(); }
            public void onStopTrackingTouch(SeekBar b) { }
        });
        tick();

        pick.setOnClickListener(v -> startActivityForResult(
                new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*")
                        .addCategory(Intent.CATEGORY_OPENABLE), 1));
        start.setOnClickListener(v -> compress());
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { estimate(); }
            public void onNothingSelected(AdapterView<?> p) { }
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        video = data.getData();
        player = null;
        target = -1;
        mark = -1;
        times.setText("");
        preview.setVideoURI(video);
        try {
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            r.setDataSource(this, video);
            seconds = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) / 1000;
            r.release();
            start.setEnabled(true);
            trim.setEnabled(true);
            estimate();
        } catch (Exception e) {
            info.setText("Video porte parchi na: " + e.getMessage());
        }
    }

    private void estimate() {
        if (video == null) return;
        long mb = (long) ((rates[spinner.getSelectedItemPosition()] + 0.13) * seconds / 8);
        info.setText("Andaj size: " + mb + " MB");
    }

    private void busy(boolean on) {
        pick.setEnabled(!on);
        start.setEnabled(!on);
        spinner.setEnabled(!on);
        trim.setEnabled(!on);
        times.setEnabled(!on);
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void compress() {
        File temp = new File(getCacheDir(), "out.mp4");
        temp.delete();
        VideoEncoderSettings settings = new VideoEncoderSettings.Builder()
                .setBitrate(rates[spinner.getSelectedItemPosition()] * 1_000_000).build();
        transformer = new Transformer.Builder(this)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setEncoderFactory(new DefaultEncoderFactory.Builder(this)
                        .setRequestedVideoEncoderSettings(settings).build())
                .addListener(new Transformer.Listener() {
                    @Override
                    public void onCompleted(Composition c, ExportResult r) { save(temp); }

                    @Override
                    public void onError(Composition c, ExportResult r, ExportException e) {
                        transformer = null;
                        busy(false);
                        info.setText("Error: " + e.getMessage());
                    }
                }).build();
        preview.pause();
        busy(true);
        transformer.start(MediaItem.fromUri(video), temp.getAbsolutePath());
        progress();
    }

    private void progress() {
        if (transformer == null) return;
        ProgressHolder holder = new ProgressHolder();
        if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE)
            info.setText("Cholche... " + holder.progress + "%");
        handler.postDelayed(this::progress, 500);
    }

    private void save(File temp) {
        transformer = null;
        info.setText("Save hocche...");
        new Thread(() -> {
            String message;
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, "small_" + System.currentTimeMillis() + ".mp4");
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Compressor");
                Uri out = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                try (OutputStream stream = getContentResolver().openOutputStream(out)) {
                    Files.copy(temp.toPath(), stream);
                }
                message = "Done: " + temp.length() / 1_000_000 + " MB\nMovies/Compressor folder e ache";
                temp.delete();
            } catch (Exception e) {
                message = "Save error: " + e.getMessage();
            }
            String text = message;
            runOnUiThread(() -> { busy(false); info.setText(text); });
        }).start();
    }

    private long micros(String text) {
        long total = 0;
        for (String piece : text.trim().split(":")) total = total * 60 + Long.parseLong(piece);
        return total * 1_000_000;
    }

    private void trim() {
        List<long[]> ranges = new ArrayList<>();
        try {
            for (String line : times.getText().toString().split("\n")) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("-");
                long[] range = {micros(p[0]), micros(p[1])};
                if (range[1] <= range[0]) throw new IllegalArgumentException();
                ranges.add(range);
            }
        } catch (Exception e) {
            ranges.clear();
        }
        if (ranges.isEmpty()) {
            info.setText("Time thik kore likhun, jemon 00:10-05:00");
            return;
        }
        preview.pause();
        busy(true);
        info.setText("Trim hocche...");
        File temp = new File(getCacheDir(), "out.mp4");
        temp.delete();
        new Thread(() -> {
            try {
                copyRanges(ranges, temp);
                runOnUiThread(() -> save(temp));
            } catch (Exception e) {
                runOnUiThread(() -> { busy(false); info.setText("Trim error: " + e.getMessage()); });
            }
        }).start();
    }

    // encode chara sample copy; cut keyframe theke shuru hoy
    private void copyRanges(List<long[]> ranges, File out) throws Exception {
        MediaMuxer muxer = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        MediaMetadataRetriever meta = new MediaMetadataRetriever();
        meta.setDataSource(this, video);
        String rotation = meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
        meta.release();
        if (rotation != null) muxer.setOrientationHint(Integer.parseInt(rotation));

        MediaExtractor probe = new MediaExtractor();
        probe.setDataSource(this, video, null);
        Map<Integer, Integer> tracks = new HashMap<>();
        int videoTrack = -1;
        for (int i = 0; i < probe.getTrackCount(); i++) {
            MediaFormat format = probe.getTrackFormat(i);
            String mime = format.getString(MediaFormat.KEY_MIME);
            if (!mime.startsWith("video/") && !mime.startsWith("audio/")) continue;
            if (mime.startsWith("video/")) videoTrack = i;
            tracks.put(i, muxer.addTrack(format));
        }
        probe.release();
        muxer.start();

        ByteBuffer buffer = ByteBuffer.allocate(8 * 1024 * 1024);
        BufferInfo bi = new BufferInfo();
        Map<Integer, Long> last = new HashMap<>();
        long offset = 0;
        for (long[] range : ranges) {
            MediaExtractor ex = new MediaExtractor();
            ex.setDataSource(this, video, null);
            long base = range[0];
            if (videoTrack >= 0) {
                ex.selectTrack(videoTrack);
                ex.seekTo(range[0], MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                base = ex.getSampleTime();
            }
            for (int t : tracks.keySet()) if (t != videoTrack) ex.selectTrack(t);
            ex.seekTo(base, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            Set<Integer> done = new HashSet<>();
            long max = offset;
            while (done.size() < tracks.size()) {
                int size = ex.readSampleData(buffer, 0);
                if (size < 0) break;
                int track = ex.getSampleTrackIndex();
                long time = ex.getSampleTime();
                if (time >= range[1]) done.add(track);
                else if (time >= base) {
                    long pts = offset + time - base;
                    // audio time pichone gele muxer error dey
                    if (track == videoTrack || pts > last.getOrDefault(track, -1L)) {
                        int flags = (ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                                ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                        bi.set(0, size, pts, flags);
                        muxer.writeSampleData(tracks.get(track), buffer, bi);
                        last.put(track, pts);
                        max = Math.max(max, pts);
                    }
                }
                ex.advance();
            }
            ex.release();
            offset = max + 33_000;
        }
        muxer.stop();
        muxer.release();
    }

    private int position() {
        return target >= 0 ? target : preview.getCurrentPosition();
    }

    // SEEK_CLOSEST: keyframe na holeo thik jaygay jay
    private void seek(int ms) {
        if (player == null) return;
        target = Math.max(0, Math.min(ms, player.getDuration()));
        player.seekTo(target, MediaPlayer.SEEK_CLOSEST);
        bar.setProgress(target);
    }

    private String time(int sec) {
        return String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, sec / 60 % 60, sec % 60);
    }

    private void tick() {
        if (player != null) {
            bar.setProgress(position());
            clock.setText(time(position() / 1000) + " / " + time(player.getDuration() / 1000));
        }
        handler.postDelayed(this::tick, 300);
    }

    private Button button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private LinearLayout row(Button... buttons) {
        LinearLayout line = new LinearLayout(this);
        for (Button b : buttons) line.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return line;
    }
}
