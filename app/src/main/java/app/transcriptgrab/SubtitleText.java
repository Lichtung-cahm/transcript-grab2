package app.transcriptgrab;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 把 VTT / SRT 字幕文件转成纯文字稿：去掉时间轴、样式标签，并去掉 YouTube 自动字幕里滚动重复的行。 */
public final class SubtitleText {

    private static final Pattern TAG = Pattern.compile("<[^>]*>");
    private static final Pattern DEC_ENTITY = Pattern.compile("&#(\\d+);");
    private static final Pattern HEX_ENTITY = Pattern.compile("&#[xX]([0-9a-fA-F]+);");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\u00A0]+");
    /** 去重时往回看几行。YouTube 自动字幕的同一句话会在相邻的 2~3 个片段里重复出现。 */
    private static final int DEDUPE_WINDOW = 3;

    private SubtitleText() {}

    public static String toPlainText(String raw) {
        if (raw == null) return "";
        String s = raw.replace("﻿", "").replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = s.split("\n", -1);

        StringBuilder out = new StringBuilder();
        Deque<String> recent = new ArrayDeque<>();

        boolean inHeader = lines.length > 0 && lines[0].trim().startsWith("WEBVTT");
        boolean skippingBlock = false;
        boolean blockStart = true;

        for (int i = 0; i < lines.length; i++) {
            String t = lines[i].trim();

            if (inHeader) {
                if (t.isEmpty()) {
                    inHeader = false;
                    blockStart = true;
                }
                continue;
            }
            if (t.isEmpty()) {
                skippingBlock = false;
                blockStart = true;
                continue;
            }
            if (skippingBlock) continue;

            if (blockStart) {
                blockStart = false;
                // VTT 的注释、样式、区域定义块整块跳过
                if (t.equals("NOTE") || t.startsWith("NOTE ") || t.equals("STYLE") || t.equals("REGION")) {
                    skippingBlock = true;
                    continue;
                }
                // 片段编号（SRT 的数字序号或 VTT 的 cue id）：下一行就是时间轴
                if (!t.contains("-->") && i + 1 < lines.length && lines[i + 1].contains("-->")) {
                    continue;
                }
            }
            if (t.contains("-->")) continue; // 时间轴行

            String text = TAG.matcher(t).replaceAll("");
            text = decodeEntities(text);
            text = SPACES.matcher(text).replaceAll(" ").trim();
            if (text.isEmpty()) continue;
            if (recent.contains(text)) continue;

            recent.addLast(text);
            if (recent.size() > DEDUPE_WINDOW) recent.removeFirst();
            if (out.length() > 0) out.append('\n');
            out.append(text);
        }
        return out.toString();
    }

    static String decodeEntities(String s) {
        if (s.indexOf('&') < 0) return s;
        s = s.replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&#39;", "'")
                .replace("&lrm;", "")
                .replace("&rlm;", "");
        s = replaceNumeric(s, DEC_ENTITY, 10);
        s = replaceNumeric(s, HEX_ENTITY, 16);
        return s.replace("&amp;", "&"); // 最后处理 &amp;，避免把 &amp;lt; 解两次
    }

    private static String replaceNumeric(String s, Pattern p, int radix) {
        Matcher m = p.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String rep;
            try {
                rep = new String(Character.toChars(Integer.parseInt(m.group(1), radix)));
            } catch (RuntimeException e) {
                rep = m.group(0);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
