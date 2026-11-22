package com.hebo.tmf.filter;

/** 等长打码：把正文替换成同长度的点，保留换行。 */
public final class KeywordMasker {

    public static final char MASK_CHAR = '•';

    private KeywordMasker() {
    }

    /**
     * 保持长度的打码。长度不变是为了让 {@code messageOwner.entities} 里的偏移量继续有效
     * （Telegram 会在消息气泡里按实体偏移给文本套样式，长度一变就可能越界）。
     */
    public static CharSequence mask(CharSequence source) {
        if (source == null || source.length() == 0) {
            return source;
        }
        final StringBuilder builder = new StringBuilder(source.length());
        for (int i = 0; i < source.length(); i++) {
            final char c = source.charAt(i);
            if (c == '\n' || c == '\r') {
                builder.append(c);
            } else {
                builder.append(MASK_CHAR);
            }
        }
        return builder.toString();
    }
}
