package app.transcriptgrab;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 从 yt-dlp 给出的字幕列表里挑出可用的字幕轨，并排好优先级：
 * 1. 作者上传的字幕（中文优先，其次英文）
 * 2. YouTube 自动识别的原始语言字幕（yt-dlp 里以 "-orig" 结尾）
 * 3. 兜底：自动翻译成中文 / 英文的字幕
 */
public final class TrackPicker {

    public static final class Track {
        public final String lang;
        public final String name;
        public final boolean auto;
        public final boolean translated;

        Track(String lang, String name, boolean auto, boolean translated) {
            this.lang = lang;
            this.name = name == null ? "" : name;
            this.auto = auto;
            this.translated = translated;
        }

        public String label() {
            String kind = !auto ? "作者上传" : (translated ? "自动翻译" : "自动识别");
            String n = name.isEmpty() ? lang : name + "，" + lang;
            return kind + " · " + n;
        }

        @Override
        public String toString() {
            return label();
        }
    }

    private static final String[] PREFERRED = {
            "zh-Hans", "zh-CN", "zh-SG", "zh", "zh-Hant", "zh-TW", "zh-HK",
            "en", "en-US", "en-GB"
    };

    private TrackPicker() {}

    /**
     * @param manual    yt-dlp 的 subtitles：语言代码 -> 显示名
     * @param automatic yt-dlp 的 automatic_captions：语言代码 -> 显示名
     * @param videoLang 视频本身的语言（可能为 null）
     * @return 排好序的字幕轨，第一条就是默认选择；没有可用字幕时返回空列表
     */
    public static List<Track> build(Map<String, String> manual, Map<String, String> automatic, String videoLang) {
        List<Track> result = new ArrayList<>();

        List<String> manualKeys = new ArrayList<>();
        if (manual != null) {
            for (String k : manual.keySet()) {
                if (k == null || k.isEmpty() || k.startsWith("live_chat")) continue;
                manualKeys.add(k);
            }
        }
        Collections.sort(manualKeys, (a, b) -> {
            int ra = rank(a), rb = rank(b);
            return ra != rb ? Integer.compare(ra, rb) : a.compareTo(b);
        });
        for (String k : manualKeys) result.add(new Track(k, manual.get(k), false, false));

        if (automatic != null && !automatic.isEmpty()) {
            Set<String> added = new LinkedHashSet<>();
            for (String k : automatic.keySet()) {
                if (k != null && k.endsWith("-orig")) {
                    result.add(new Track(k, automatic.get(k), true, false));
                    added.add(k);
                }
            }
            if (added.isEmpty() && videoLang != null && automatic.containsKey(videoLang)) {
                result.add(new Track(videoLang, automatic.get(videoLang), true, false));
                added.add(videoLang);
            }
            for (String k : new String[]{"zh-Hans", "zh-Hant", "en"}) {
                if (automatic.containsKey(k) && !added.contains(k)) {
                    result.add(new Track(k, automatic.get(k), true, true));
                    added.add(k);
                }
            }
        }
        return result;
    }

    static int rank(String lang) {
        for (int i = 0; i < PREFERRED.length; i++) {
            if (PREFERRED[i].equalsIgnoreCase(lang)) return i;
        }
        if (lang.startsWith("zh")) return 7;
        if (lang.startsWith("en")) return PREFERRED.length;
        return PREFERRED.length + 10;
    }
}
