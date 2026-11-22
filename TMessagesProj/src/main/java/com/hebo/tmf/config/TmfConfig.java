package com.hebo.tmf.config;

import android.content.Context;
import android.content.SharedPreferences;

import com.hebo.tmf.filter.KeywordMatcher;

import org.telegram.messenger.ApplicationLoader;

/**
 * fork 自有开关的统一入口。
 *
 * 约定：所有 {@code com.hebo.tmf.*} 的配置都写在这里，读写自己的 prefs 文件（不进 SharedConfig），
 * 上游文件里只允许出现一行委托调用。这样上游同步时冲突面最小，也方便一次改完所有默认值。
 */
public final class TmfConfig {

    private static final String PREFS_NAME = "tmf_config";

    private static final String KEY_KEYWORD_ENABLED = "keyword_enabled";
    private static final String KEY_KEYWORD_RULES = "keyword_rules";
    private static final String KEY_KEYWORD_MODE = "keyword_mode";
    private static final String KEY_KEYWORD_TRANSLIT = "keyword_translit";
    private static final String KEY_KEYWORD_SKIP_BOTS = "keyword_skip_bots";
    private static final String KEY_KEYWORD_SKIP_GROUPS = "keyword_skip_groups";
    private static final String KEY_KEYWORD_SKIP_CHANNELS = "keyword_skip_channels";
    private static final String KEY_KEYWORD_SKIP_USERS = "keyword_skip_users";
    private static final String KEY_KEYWORD_MASK_CHAT = "keyword_mask_chat";
    private static final String KEY_KEYWORD_SUPPRESS_NOTIFICATIONS = "keyword_suppress_notifications";

    private static volatile SharedPreferences preferences;

    /**
     * 配置版本号：任何写入都会 +1，过滤引擎据此判断是否需要重新编译规则。
     */
    private static volatile int revision = 1;

    private TmfConfig() {
    }

    public static int revision() {
        return revision;
    }

    private static SharedPreferences prefs() {
        SharedPreferences local = preferences;
        if (local != null) {
            return local;
        }
        synchronized (TmfConfig.class) {
            if (preferences == null) {
                final Context context = ApplicationLoader.applicationContext;
                if (context == null) {
                    return null;
                }
                preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            }
            return preferences;
        }
    }

    private static boolean readBoolean(String key, boolean fallback) {
        final SharedPreferences p = prefs();
        return p == null ? fallback : p.getBoolean(key, fallback);
    }

    private static void writeBoolean(String key, boolean value) {
        final SharedPreferences p = prefs();
        if (p != null) {
            p.edit().putBoolean(key, value).apply();
        }
        revision++;
    }

    private static String readString(String key, String fallback) {
        final SharedPreferences p = prefs();
        if (p == null) {
            return fallback;
        }
        final String value = p.getString(key, fallback);
        return value == null ? fallback : value;
    }

    private static void writeString(String key, String value) {
        final SharedPreferences p = prefs();
        if (p != null) {
            p.edit().putString(key, value).apply();
        }
        revision++;
    }

    // ---- 关键词过滤 ----

    public static boolean keywordFilterEnabled() {
        return readBoolean(KEY_KEYWORD_ENABLED, false);
    }

    public static void setKeywordFilterEnabled(boolean value) {
        writeBoolean(KEY_KEYWORD_ENABLED, value);
    }

    /** 返回切换后的值，供设置页直接回填开关状态。 */
    public static boolean toggleKeywordFilterEnabled() {
        final boolean value = !keywordFilterEnabled();
        setKeywordFilterEnabled(value);
        return value;
    }

    public static String keywordRules() {
        return readString(KEY_KEYWORD_RULES, "");
    }

    public static void setKeywordRules(String value) {
        writeString(KEY_KEYWORD_RULES, value == null ? "" : value);
    }

    public static KeywordMatcher.Mode keywordMode() {
        final String name = readString(KEY_KEYWORD_MODE, KeywordMatcher.Mode.SUBSTRING.name());
        try {
            return KeywordMatcher.Mode.valueOf(name);
        } catch (IllegalArgumentException e) {
            return KeywordMatcher.Mode.SUBSTRING;
        }
    }

    public static void setKeywordMode(KeywordMatcher.Mode mode) {
        writeString(KEY_KEYWORD_MODE, mode == null ? KeywordMatcher.Mode.SUBSTRING.name() : mode.name());
    }

    /** 西里尔/拉丁互折，默认开启（俄文频道里刷 "mamba" 这类广告很常见）。 */
    public static boolean keywordTranslit() {
        return readBoolean(KEY_KEYWORD_TRANSLIT, true);
    }

    public static void setKeywordTranslit(boolean value) {
        writeBoolean(KEY_KEYWORD_TRANSLIT, value);
    }

    public static boolean keywordSkipBots() {
        return readBoolean(KEY_KEYWORD_SKIP_BOTS, false);
    }

    public static void setKeywordSkipBots(boolean value) {
        writeBoolean(KEY_KEYWORD_SKIP_BOTS, value);
    }

    public static boolean keywordSkipGroups() {
        return readBoolean(KEY_KEYWORD_SKIP_GROUPS, false);
    }

    public static void setKeywordSkipGroups(boolean value) {
        writeBoolean(KEY_KEYWORD_SKIP_GROUPS, value);
    }

    public static boolean keywordSkipChannels() {
        return readBoolean(KEY_KEYWORD_SKIP_CHANNELS, false);
    }

    public static void setKeywordSkipChannels(boolean value) {
        writeBoolean(KEY_KEYWORD_SKIP_CHANNELS, value);
    }

    public static boolean keywordSkipUsers() {
        return readBoolean(KEY_KEYWORD_SKIP_USERS, false);
    }

    public static void setKeywordSkipUsers(boolean value) {
        writeBoolean(KEY_KEYWORD_SKIP_USERS, value);
    }

    /** 命中后在聊天列表和气泡里把正文打码。 */
    public static boolean keywordMaskChat() {
        return readBoolean(KEY_KEYWORD_MASK_CHAT, true);
    }

    public static void setKeywordMaskChat(boolean value) {
        writeBoolean(KEY_KEYWORD_MASK_CHAT, value);
    }

    /** 命中后不弹通知。 */
    public static boolean keywordSuppressNotifications() {
        return readBoolean(KEY_KEYWORD_SUPPRESS_NOTIFICATIONS, true);
    }

    public static void setKeywordSuppressNotifications(boolean value) {
        writeBoolean(KEY_KEYWORD_SUPPRESS_NOTIFICATIONS, value);
    }
}
