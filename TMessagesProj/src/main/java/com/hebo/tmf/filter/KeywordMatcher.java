package com.hebo.tmf.filter;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 关键词匹配的纯逻辑实现：不依赖 Android，可直接在 JVM 上跑用例。
 *
 * 规则来源是一段多行文本：
 *   - 空行与 {@code #} 开头的行为注释；
 *   - {@code !} 开头的行是白名单，命中则整体不过滤（用于"频道里有这个词但这条正常"的场景）；
 *   - 其余每行一条规则（{@link Mode} 决定按包含 / 整词 / 正则解释）。
 */
public final class KeywordMatcher {

    /** 规则条数上限，防止一次粘贴上万行把 UI 线程拖死。 */
    public static final int MAX_RULES = 200;
    /** 参与匹配的最大文本长度（超长文本只匹配前面这一段）。 */
    public static final int MAX_TEXT_LENGTH = 8192;

    private static final int WORD_FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private KeywordMatcher() {
    }

    public enum Mode {
        SUBSTRING("包含"),
        WHOLE_WORD("整词"),
        REGEX("正则");

        public final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    /** 编译好的规则集，线程安全。 */
    public static final class Compiled {

        public static final Compiled EMPTY = new Compiled(Mode.SUBSTRING, false,
                new ArrayList<String>(), new ArrayList<Pattern>(), new ArrayList<Pattern>(),
                new ArrayList<String>(), new ArrayList<Pattern>(), new ArrayList<Pattern>(),
                new ArrayList<String>());

        private final Mode mode;
        private final boolean translit;
        private final List<String> phrases;
        private final List<Pattern> wordPatterns;
        private final List<Pattern> regexPatterns;
        private final List<String> whitePhrases;
        private final List<Pattern> whiteWordPatterns;
        private final List<Pattern> whiteRegexPatterns;
        private final List<String> errors;

        private Compiled(Mode mode, boolean translit,
                         List<String> phrases, List<Pattern> wordPatterns, List<Pattern> regexPatterns,
                         List<String> whitePhrases, List<Pattern> whiteWordPatterns, List<Pattern> whiteRegexPatterns,
                         List<String> errors) {
            this.mode = mode;
            this.translit = translit;
            this.phrases = phrases;
            this.wordPatterns = wordPatterns;
            this.regexPatterns = regexPatterns;
            this.whitePhrases = whitePhrases;
            this.whiteWordPatterns = whiteWordPatterns;
            this.whiteRegexPatterns = whiteRegexPatterns;
            this.errors = errors;
        }

        public Mode mode() {
            return mode;
        }

        public boolean isEmpty() {
            return phrases.isEmpty() && wordPatterns.isEmpty() && regexPatterns.isEmpty();
        }

        /** 规则条数（不含白名单）。 */
        public int size() {
            return phrases.size() + wordPatterns.size() + regexPatterns.size();
        }

        public int whitelistSize() {
            return whitePhrases.size() + whiteWordPatterns.size() + whiteRegexPatterns.size();
        }

        /** 解析时遇到的问题（正则非法、超出条数上限等），用于设置页提示。 */
        public List<String> errors() {
            return errors;
        }

        public boolean matches(CharSequence text) {
            if (text == null || text.length() == 0 || isEmpty()) {
                return false;
            }
            final String raw = text.length() > MAX_TEXT_LENGTH
                    ? text.subSequence(0, MAX_TEXT_LENGTH).toString()
                    : text.toString();
            if (mode == Mode.REGEX) {
                for (int i = 0; i < whiteRegexPatterns.size(); i++) {
                    if (whiteRegexPatterns.get(i).matcher(raw).find()) {
                        return false;
                    }
                }
                for (int i = 0; i < regexPatterns.size(); i++) {
                    if (regexPatterns.get(i).matcher(raw).find()) {
                        return true;
                    }
                }
                return false;
            }
            final String normalized = normalize(raw, translit);
            for (int i = 0; i < whitePhrases.size(); i++) {
                if (normalized.contains(whitePhrases.get(i))) {
                    return false;
                }
            }
            for (int i = 0; i < whiteWordPatterns.size(); i++) {
                if (whiteWordPatterns.get(i).matcher(normalized).find()) {
                    return false;
                }
            }
            for (int i = 0; i < phrases.size(); i++) {
                if (normalized.contains(phrases.get(i))) {
                    return true;
                }
            }
            for (int i = 0; i < wordPatterns.size(); i++) {
                if (wordPatterns.get(i).matcher(normalized).find()) {
                    return true;
                }
            }
            return false;
        }
    }

    public static Compiled compile(String rulesBlob, Mode mode, boolean translit) {
        if (rulesBlob == null || mode == null) {
            return Compiled.EMPTY;
        }
        final List<String> phrases = new ArrayList<>();
        final List<Pattern> wordPatterns = new ArrayList<>();
        final List<Pattern> regexPatterns = new ArrayList<>();
        final List<String> whitePhrases = new ArrayList<>();
        final List<Pattern> whiteWordPatterns = new ArrayList<>();
        final List<Pattern> whiteRegexPatterns = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final Set<String> seen = new LinkedHashSet<>();
        int total = 0;

        final String[] lines = rulesBlob.split("\n");
        for (int lineNo = 0; lineNo < lines.length; lineNo++) {
            String line = lines[lineNo].trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            boolean whitelist = line.startsWith("!");
            if (whitelist) {
                line = line.substring(1).trim();
            }
            if (line.isEmpty()) {
                continue;
            }
            if (total >= MAX_RULES) {
                errors.add("规则超过 " + MAX_RULES + " 条，第 " + (lineNo + 1) + " 行起被忽略");
                break;
            }
            final String dedupeKey = (whitelist ? "!" : "") + line;
            if (!seen.add(dedupeKey)) {
                continue;
            }
            total++;
            if (mode == Mode.REGEX) {
                try {
                    final Pattern pattern = Pattern.compile(line, WORD_FLAGS);
                    (whitelist ? whiteRegexPatterns : regexPatterns).add(pattern);
                } catch (PatternSyntaxException e) {
                    errors.add("第 " + (lineNo + 1) + " 行正则无效：" + e.getDescription());
                    total--;
                }
                continue;
            }
            final String normalized = normalize(line, translit);
            if (normalized.isEmpty()) {
                total--;
                continue;
            }
            if (mode == Mode.SUBSTRING) {
                (whitelist ? whitePhrases : phrases).add(normalized);
            } else {
                final Pattern pattern = boundaryPattern(normalized);
                if (pattern == null) {
                    errors.add("第 " + (lineNo + 1) + " 行无法解析");
                    total--;
                } else {
                    (whitelist ? whiteWordPatterns : wordPatterns).add(pattern);
                }
            }
        }
        return new Compiled(mode, translit, phrases, wordPatterns, regexPatterns,
                whitePhrases, whiteWordPatterns, whiteRegexPatterns, errors);
    }

    private static Pattern boundaryPattern(String phrase) {
        try {
            return Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(phrase) + "(?![\\p{L}\\p{N}_])", WORD_FLAGS);
        } catch (PatternSyntaxException e) {
            return null;
        }
    }

    /**
     * NFKC 折叠 + 小写 + 可选西里尔/拉丁互折，使 "МаМбА" 与 "mamba" 能互相命中。
     */
    public static String normalize(String source, boolean translit) {
        if (source == null) {
            return "";
        }
        String text = Normalizer.normalize(source, Normalizer.Form.NFKC);
        text = text.toLowerCase(Locale.ROOT);
        if (!translit) {
            return text;
        }
        final StringBuilder builder = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            switch (c) {
                case 'а': builder.append('a'); break;
                case 'б': builder.append('b'); break;
                case 'в': builder.append('v'); break;
                case 'г': builder.append('g'); break;
                case 'д': builder.append('d'); break;
                case 'е': case 'ё': case 'э': case 'є': builder.append('e'); break;
                case 'ж': builder.append("zh"); break;
                case 'з': builder.append('z'); break;
                case 'и': case 'і': case 'ї': case 'й': builder.append('i'); break;
                case 'к': builder.append('k'); break;
                case 'л': builder.append('l'); break;
                case 'м': builder.append('m'); break;
                case 'н': builder.append('n'); break;
                case 'о': builder.append('o'); break;
                case 'п': builder.append('p'); break;
                case 'р': builder.append('r'); break;
                case 'с': builder.append('s'); break;
                case 'т': builder.append('t'); break;
                case 'у': builder.append('u'); break;
                case 'ю': builder.append("yu"); break;
                case 'я': builder.append("ya"); break;
                case 'ф': builder.append('f'); break;
                case 'х': builder.append("kh"); break;
                case 'ц': builder.append("ts"); break;
                case 'ч': builder.append("ch"); break;
                case 'ш': builder.append("sh"); break;
                case 'щ': builder.append("shch"); break;
                case 'ъ': case 'ь': break;
                case 'ы': builder.append('y'); break;
                case 'ґ': builder.append('g'); break;
                default: builder.append(c); break;
            }
        }
        return builder.toString();
    }
}
