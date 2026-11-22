package com.hebo.tmf.filter;

import com.hebo.tmf.config.TmfConfig;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;

/**
 * 关键词过滤在 Telegram 侧的接线层。
 *
 * 上游文件里只保留一到两行调用（MessageObject 打码、NotificationsController 抑制通知），
 * 判定逻辑全部留在这个包里，避免改上游代码。
 *
 * 热路径（每条消息构造 / 每个会话预览都会调）只读一个 volatile 快照，
 * 不直接读 SharedPreferences。
 */
public final class KeywordFilterRuntime {

    private static final KeywordFilterRuntime INSTANCE = new KeywordFilterRuntime();

    public static KeywordFilterRuntime get() {
        return INSTANCE;
    }

    /** 不可变快照：配置变化时整体替换。 */
    private static final class Snapshot {
        final KeywordMatcher.Compiled rules;
        final boolean enabled;
        final boolean maskChat;
        final boolean suppressNotifications;
        final boolean skipBots;
        final boolean skipGroups;
        final boolean skipChannels;
        final boolean skipUsers;

        Snapshot(KeywordMatcher.Compiled rules, boolean enabled, boolean maskChat, boolean suppressNotifications,
                 boolean skipBots, boolean skipGroups, boolean skipChannels, boolean skipUsers) {
            this.rules = rules;
            this.enabled = enabled;
            this.maskChat = maskChat;
            this.suppressNotifications = suppressNotifications;
            this.skipBots = skipBots;
            this.skipGroups = skipGroups;
            this.skipChannels = skipChannels;
            this.skipUsers = skipUsers;
        }

        boolean active() {
            return enabled && !rules.isEmpty();
        }
    }

    private volatile int builtRevision = -1;
    private volatile Snapshot snapshot = new Snapshot(KeywordMatcher.Compiled.EMPTY,
            false, true, true, false, false, false, false);

    private KeywordFilterRuntime() {
    }

    private Snapshot snapshot() {
        final int revision = TmfConfig.revision();
        Snapshot local = snapshot;
        if (builtRevision == revision) {
            return local;
        }
        synchronized (this) {
            if (builtRevision != revision) {
                local = new Snapshot(
                        KeywordMatcher.compile(TmfConfig.keywordRules(), TmfConfig.keywordMode(), TmfConfig.keywordTranslit()),
                        TmfConfig.keywordFilterEnabled(),
                        TmfConfig.keywordMaskChat(),
                        TmfConfig.keywordSuppressNotifications(),
                        TmfConfig.keywordSkipBots(),
                        TmfConfig.keywordSkipGroups(),
                        TmfConfig.keywordSkipChannels(),
                        TmfConfig.keywordSkipUsers());
                snapshot = local;
                builtRevision = revision;
            }
            return snapshot;
        }
    }

    public KeywordMatcher.Compiled compiled() {
        return snapshot().rules;
    }

    public boolean isActive() {
        return snapshot().active();
    }

    /** 设置页显示用的摘要，例如「12 条规则」。 */
    public String describeRules() {
        final Snapshot local = snapshot();
        if (local.rules.isEmpty()) {
            return "未配置规则";
        }
        return local.rules.size() + " 条规则";
    }

    public boolean shouldFilter(MessageObject message) {
        if (message == null) {
            return false;
        }
        final Snapshot local = snapshot();
        if (!local.active()) {
            return false;
        }
        try {
            final String text = sourceText(message);
            if (text == null || text.length() == 0) {
                return false;
            }
            return scopeAllows(message, local) && local.rules.matches(text);
        } catch (Throwable t) {
            FileLog.e(t);
            return false;
        }
    }

    /**
     * 命中就把正文换成等长占位符。长度必须保持一致，否则 messageOwner.entities 的偏移量会失效。
     */
    public CharSequence maskIfNeeded(MessageObject message, CharSequence text) {
        if (text == null || text.length() == 0 || !snapshot().maskChat) {
            return text;
        }
        return shouldFilter(message) ? KeywordMasker.mask(text) : text;
    }

    public boolean shouldSuppressNotification(MessageObject message) {
        return snapshot().suppressNotifications && shouldFilter(message);
    }

    /** 取原始文本（不含我们自己的打码），因此重复调用是幂等的。 */
    private static String sourceText(MessageObject message) {
        final TLRPC.Message owner = message.messageOwner;
        if (owner == null || owner instanceof TLRPC.TL_messageService) {
            return null;
        }
        if (message.isOutOwner()) {
            return null;
        }
        // 媒体的说明文字也存在 owner.message 里，因此这一处就够了
        if (owner.message != null && owner.message.length() > 0) {
            return owner.message;
        }
        return null;
    }

    private static boolean scopeAllows(MessageObject message, Snapshot local) {
        final TLRPC.Peer peer = message.messageOwner.peer_id;
        if (peer == null) {
            return true;
        }
        if (peer instanceof TLRPC.TL_peerUser) {
            if (local.skipUsers) {
                return false;
            }
            return !local.skipBots || !isBot(message);
        }
        if (peer instanceof TLRPC.TL_peerChannel) {
            final boolean megagroup = isMegagroup(message, peer.channel_id);
            return megagroup ? !local.skipGroups : !local.skipChannels;
        }
        if (peer instanceof TLRPC.TL_peerChat) {
            return !local.skipGroups;
        }
        return true;
    }

    private static boolean isMegagroup(MessageObject message, long chatId) {
        try {
            final TLRPC.Chat chat = MessagesController.getInstance(message.currentAccount).getChat(chatId);
            return chat != null && (chat.megagroup || chat.gigagroup);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isBot(MessageObject message) {
        try {
            if (!(message.messageOwner.from_id instanceof TLRPC.TL_peerUser)) {
                return false;
            }
            final TLRPC.User user = MessagesController.getInstance(message.currentAccount)
                    .getUser(message.messageOwner.from_id.user_id);
            return user != null && user.bot;
        } catch (Throwable t) {
            return false;
        }
    }
}
