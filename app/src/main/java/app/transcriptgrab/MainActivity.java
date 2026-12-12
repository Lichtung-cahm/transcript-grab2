package app.transcriptgrab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.yausername.youtubedl_android.YoutubeDL;
import com.yausername.youtubedl_android.YoutubeDLRequest;
import com.yausername.youtubedl_android.YoutubeDLResponse;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_SAVE = 1001;
    private static final String PREFS = "settings";
    private static final String KEY_LAST_UPDATE = "last_update_check";
    private static final long AUTO_UPDATE_INTERVAL_MS = 3L * 24 * 60 * 60 * 1000;
    private static final String BUNDLED_YTDLP = "2025.11.12（内置）";
    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s<>\"'，。、）)]+");

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private EditText urlInput;
    private Button extractBtn, pickBtn, copyBtn, shareBtn, saveBtn, updateBtn;
    private ProgressBar progress;
    private TextView statusText, transcriptText, versionText;

    // 只在后台线程读写
    private volatile boolean libReady = false;
    private volatile String libError = null;

    // 只在主线程读写
    private int pendingTasks = 0;
    private String currentUrl = null;
    private String currentTitle = "";
    private List<TrackPicker.Track> currentTracks = new ArrayList<>();
    private String transcript = null;

    /** 直接展示给用户的错误，不需要再加工。 */
    private static final class UserFacingException extends Exception {
        UserFacingException(String msg) {
            super(msg);
        }
    }

    private static final class VideoInfo {
        String title = "";
        String language = null;
        Map<String, String> manual = new LinkedHashMap<>();
        Map<String, String> automatic = new LinkedHashMap<>();
    }

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        urlInput = findViewById(R.id.url_input);
        extractBtn = findViewById(R.id.btn_extract);
        pickBtn = findViewById(R.id.btn_pick);
        copyBtn = findViewById(R.id.btn_copy);
        shareBtn = findViewById(R.id.btn_share);
        saveBtn = findViewById(R.id.btn_save);
        updateBtn = findViewById(R.id.btn_update);
        progress = findViewById(R.id.progress);
        statusText = findViewById(R.id.status_text);
        transcriptText = findViewById(R.id.transcript_text);
        versionText = findViewById(R.id.version_text);

        extractBtn.setOnClickListener(v -> onExtractClicked());
        pickBtn.setOnClickListener(v -> onPickClicked());
        copyBtn.setOnClickListener(v -> onCopyClicked());
        shareBtn.setOnClickListener(v -> onShareClicked());
        saveBtn.setOnClickListener(v -> onSaveClicked());
        updateBtn.setOnClickListener(v -> onUpdateClicked());

        setResultButtonsEnabled(false);
        submit(this::initLibrary);

        if (savedInstanceState == null) {
            handleIntent(getIntent());
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }

    // ---------------------------------------------------------------- 入口：分享 / 粘贴

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String text = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            text = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            text = intent.getData().toString();
        }
        if (text == null) return;
        String url = extractUrl(text);
        if (url == null) {
            toast("分享的内容里没找到链接");
            return;
        }
        urlInput.setText(url);
        startExtract(url);
    }

    private void onExtractClicked() {
        String text = urlInput.getText().toString().trim();
        if (text.isEmpty()) {
            text = readClipboard();
        }
        String url = extractUrl(text);
        if (url == null) {
            toast("请先粘贴 YouTube 链接");
            return;
        }
        urlInput.setText(url);
        startExtract(url);
    }

    private static String extractUrl(String text) {
        if (text == null) return null;
        Matcher m = URL_PATTERN.matcher(text);
        return m.find() ? m.group() : null;
    }

    private String readClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) return "";
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return "";
        CharSequence cs = clip.getItemAt(0).coerceToText(this);
        return cs == null ? "" : cs.toString();
    }

    // ---------------------------------------------------------------- 后台任务

    /** 解压内置的 Python 和 yt-dlp；然后按需自动更新 yt-dlp（YouTube 经常改版，旧版很快会失效）。 */
    private void initLibrary() {
        postStatus("正在初始化（首次启动要十几秒）…");
        try {
            YoutubeDL.getInstance().init(getApplicationContext());
            libReady = true;
        } catch (Throwable e) {
            libError = String.valueOf(e.getMessage());
            postStatus("初始化失败：" + libError);
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        long last = prefs.getLong(KEY_LAST_UPDATE, 0L);
        if (System.currentTimeMillis() - last > AUTO_UPDATE_INTERVAL_MS) {
            updateYtDlp();
        } else {
            postStatus("就绪。在 YouTube 里点「分享」选本应用，或粘贴链接后点「提取」。");
        }
        postVersion();
    }

    /** 只在后台线程调用。启动时初始化失败的话，这里再试一次。 */
    private void ensureReady() throws UserFacingException {
        if (libReady) return;
        try {
            YoutubeDL.getInstance().init(getApplicationContext());
            libReady = true;
        } catch (Throwable e) {
            libError = String.valueOf(e.getMessage());
            throw new UserFacingException("组件初始化失败：" + libError);
        }
    }

    private void updateYtDlp() {
        postStatus("正在检查 yt-dlp 更新…");
        String msg;
        try {
            YoutubeDL.UpdateStatus st = YoutubeDL.getInstance()
                    .updateYoutubeDL(getApplicationContext(), YoutubeDL.UpdateChannel._STABLE);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_UPDATE, System.currentTimeMillis()).apply();
            msg = st == YoutubeDL.UpdateStatus.DONE
                    ? "yt-dlp 已更新到 " + ytDlpVersion() + "。可以开始提取了。"
                    : "yt-dlp 已是最新版。可以开始提取了。";
        } catch (Throwable e) {
            msg = "yt-dlp 更新失败，先用当前版本。请确认代理对本应用生效后再点「更新 yt-dlp」。\n"
                    + tail(String.valueOf(e.getMessage()), 200);
        }
        postStatus(msg);
        postVersion();
    }

    private void startExtract(String url) {
        setResultButtonsEnabled(false);
        transcript = null;
        transcriptText.setText("");
        submit(() -> {
            try {
                ensureReady();
                postStatus("正在读取字幕列表…");
                VideoInfo info = fetchInfo(url);
                List<TrackPicker.Track> tracks = TrackPicker.build(info.manual, info.automatic, info.language);
                if (tracks.isEmpty()) {
                    throw new UserFacingException("这个视频没有任何字幕（连 YouTube 自动生成的也没有），没法提取文字稿。");
                }
                main.post(() -> {
                    currentUrl = url;
                    currentTitle = info.title;
                    currentTracks = tracks;
                });
                downloadTrack(url, info.title, tracks.get(0));
            } catch (Throwable e) {
                postError(e);
            }
        });
    }

    private void startDownload(TrackPicker.Track track) {
        final String url = currentUrl;
        final String title = currentTitle;
        if (url == null) return;
        submit(() -> {
            try {
                ensureReady();
                downloadTrack(url, title, track);
            } catch (Throwable e) {
                postError(e);
            }
        });
    }

    private VideoInfo fetchInfo(String url) throws Exception {
        YoutubeDLRequest req = new YoutubeDLRequest(url);
        req.addOption("-J");
        req.addOption("--no-playlist");
        req.addOption("--ignore-no-formats-error");
        req.addOption("--no-warnings");
        YoutubeDLResponse resp = YoutubeDL.getInstance().execute(req, null, null);
        return parseInfo(resp.getOut());
    }

    private static VideoInfo parseInfo(String out) throws Exception {
        String json = out == null ? "" : out.trim();
        // 正常情况下标准输出只有一行 JSON；保险起见取最后一个以 { 开头的行
        if (!json.startsWith("{")) {
            String[] lines = json.split("\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                if (lines[i].trim().startsWith("{")) {
                    json = lines[i].trim();
                    break;
                }
            }
        }
        if (!json.startsWith("{")) {
            throw new UserFacingException("没拿到视频信息，链接可能不对。");
        }
        JSONObject root = new JSONObject(json);
        VideoInfo info = new VideoInfo();
        info.title = root.optString("title", "");
        info.language = root.isNull("language") ? null : root.optString("language", null);
        info.manual = trackNames(root.optJSONObject("subtitles"));
        info.automatic = trackNames(root.optJSONObject("automatic_captions"));
        return info;
    }

    private static Map<String, String> trackNames(JSONObject obj) {
        Map<String, String> map = new LinkedHashMap<>();
        if (obj == null) return map;
        Iterator<String> keys = obj.keys();
        while (keys.hasNext()) {
            String lang = keys.next();
            String name = "";
            JSONArray formats = obj.optJSONArray(lang);
            if (formats != null && formats.length() > 0) {
                JSONObject first = formats.optJSONObject(0);
                if (first != null) name = first.optString("name", "");
            }
            map.put(lang, name);
        }
        return map;
    }

    private void downloadTrack(String url, String title, TrackPicker.Track track) throws Exception {
        postStatus("正在下载字幕：" + track.label() + " …");
        File dir = new File(getCacheDir(), "subs");
        deleteRecursive(dir);
        if (!dir.mkdirs() && !dir.isDirectory()) {
            throw new UserFacingException("没法创建临时目录");
        }

        YoutubeDLRequest req = new YoutubeDLRequest(url);
        req.addOption("--skip-download");
        req.addOption("--no-playlist");
        req.addOption("--ignore-no-formats-error");
        req.addOption("--no-warnings");
        req.addOption(track.auto ? "--write-auto-subs" : "--write-subs");
        req.addOption("--sub-langs", regexEscape(track.lang));
        req.addOption("--sub-format", "vtt/srt/best");
        req.addOption("-o", new File(dir, "sub.%(ext)s").getAbsolutePath());
        YoutubeDL.getInstance().execute(req, null, null);

        File file = findSubtitleFile(dir);
        if (file == null) {
            throw new UserFacingException("yt-dlp 没生成字幕文件。可以点「换字幕轨」试另一条，或点「更新 yt-dlp」后重试。");
        }
        String text = SubtitleText.toPlainText(readFile(file));
        if (text.isEmpty()) {
            throw new UserFacingException("字幕文件是空的，换一条字幕轨试试。");
        }

        StringBuilder sb = new StringBuilder();
        if (title != null && !title.isEmpty()) sb.append(title).append('\n');
        sb.append(url).append('\n');
        sb.append("字幕：").append(track.label()).append("\n\n");
        sb.append(text);
        final String full = sb.toString();
        final int chars = text.length();

        main.post(() -> {
            transcript = full;
            transcriptText.setText(full);
            setResultButtonsEnabled(true);
            statusText.setText("完成：" + chars + " 字。可以复制、分享或保存。");
        });
    }

    private static File findSubtitleFile(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return null;
        File fallback = null;
        for (String ext : new String[]{".vtt", ".srt"}) {
            for (File f : files) {
                if (f.getName().endsWith(ext)) return f;
            }
        }
        for (File f : files) {
            if (f.isFile() && f.length() > 0) {
                fallback = f;
                break;
            }
        }
        return fallback;
    }

    /** --sub-langs 按正则匹配，把语言代码里可能出现的特殊字符转义。 */
    private static String regexEscape(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') sb.append(c);
            else sb.append('\\').append(c);
        }
        return sb.toString();
    }

    // ---------------------------------------------------------------- 按钮

    private void onPickClicked() {
        if (currentTracks == null || currentTracks.isEmpty()) {
            toast("先提取一次，才知道有哪些字幕");
            return;
        }
        String[] labels = new String[currentTracks.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = currentTracks.get(i).label();
        new AlertDialog.Builder(this)
                .setTitle("选择字幕轨")
                .setItems(labels, (d, which) -> startDownload(currentTracks.get(which)))
                .setNegativeButton("取消", null)
                .show();
    }

    private void onCopyClicked() {
        if (transcript == null) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(ClipData.newPlainText("transcript", transcript));
        toast("已复制");
    }

    private void onShareClicked() {
        if (transcript == null) return;
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, currentTitle);
        send.putExtra(Intent.EXTRA_TEXT, transcript);
        startActivity(Intent.createChooser(send, "分享文字稿"));
    }

    private void onSaveClicked() {
        if (transcript == null) return;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE, safeFileName(currentTitle) + ".txt");
        startActivityForResult(i, REQ_SAVE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
            if (os == null) throw new IllegalStateException("无法写入");
            os.write(transcript.getBytes(StandardCharsets.UTF_8));
            toast("已保存");
        } catch (Exception e) {
            toast("保存失败：" + e.getMessage());
        }
    }

    private void onUpdateClicked() {
        if (pendingTasks > 0) return;
        submit(() -> {
            try {
                ensureReady();
                updateYtDlp();
            } catch (Throwable e) {
                postError(e);
            }
        });
    }

    // ---------------------------------------------------------------- 界面状态

    /** 所有后台任务都走这里，按提交顺序一个个执行；有任务在跑时显示进度条。 */
    private void submit(Runnable task) {
        pendingTasks++;
        refreshBusy();
        worker.execute(() -> {
            try {
                task.run();
            } finally {
                main.post(() -> {
                    pendingTasks--;
                    refreshBusy();
                });
            }
        });
    }

    private void refreshBusy() {
        boolean b = pendingTasks > 0;
        progress.setVisibility(b ? View.VISIBLE : View.GONE);
        extractBtn.setEnabled(!b);
        pickBtn.setEnabled(!b);
        updateBtn.setEnabled(!b);
    }

    private void setResultButtonsEnabled(boolean enabled) {
        copyBtn.setEnabled(enabled);
        shareBtn.setEnabled(enabled);
        saveBtn.setEnabled(enabled);
    }

    private void postStatus(String msg) {
        main.post(() -> statusText.setText(msg));
    }

    private void postVersion() {
        final String v = ytDlpVersion();
        main.post(() -> versionText.setText("yt-dlp 版本：" + v));
    }

    private String ytDlpVersion() {
        String v = null;
        try {
            v = YoutubeDL.getInstance().version(getApplicationContext());
        } catch (Throwable ignored) {
        }
        return v == null || v.isEmpty() ? BUNDLED_YTDLP : v;
    }

    private void postError(Throwable e) {
        final String msg = friendlyError(e);
        main.post(() -> statusText.setText(msg));
    }

    private static String friendlyError(Throwable e) {
        if (e instanceof UserFacingException) return e.getMessage();
        String raw = String.valueOf(e.getMessage());
        String hint;
        if (raw.contains("Sign in to confirm") || raw.contains("not a bot")) {
            hint = "YouTube 把当前网络当成了机器人：换一个代理节点再试。";
        } else if (raw.contains("Video unavailable") || raw.contains("Private video")) {
            hint = "视频不可用，或者是私密视频。";
        } else if (raw.contains("Unable to download") || raw.contains("timed out")
                || raw.contains("Failed to resolve") || raw.contains("Network is unreachable")
                || raw.contains("Connection") || raw.contains("getaddrinfo")) {
            hint = "连不上 YouTube：确认代理对本应用生效（系统级 VPN 或全局模式）。";
        } else {
            hint = "可以先点「更新 yt-dlp」再试。";
        }
        return "出错了。" + hint + "\n\n" + tail(pickErrorLines(raw), 500);
    }

    private static String pickErrorLines(String raw) {
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            if (line.contains("ERROR")) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(line.trim());
            }
        }
        return sb.length() > 0 ? sb.toString() : raw.trim();
    }

    private static String tail(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : "…" + s.substring(s.length() - max);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ---------------------------------------------------------------- 文件工具

    private static String readFile(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static String safeFileName(String title) {
        String s = title == null ? "" : title.replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", " ").trim();
        if (s.length() > 80) s = s.substring(0, 80).trim();
        return s.isEmpty() ? "transcript" : s;
    }
}
