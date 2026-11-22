package com.hebo.tmf.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.ActionBar.ThemeBind;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import com.hebo.tmf.config.TmfConfig;
import com.hebo.tmf.filter.KeywordFilterRuntime;
import com.hebo.tmf.filter.KeywordMatcher;

/** 关键词过滤设置页。所有控件直接读写 {@link TmfConfig}，没有"保存"按钮。 */
public class KeywordFilterActivity extends BaseFragment {

    private static final long SAVE_DEBOUNCE_MS = 500;

    private LinearLayout content;
    private EditTextBoldCursor rulesField;
    private TextView statusView;
    private TextSettingsCell modeCell;
    private TextCheckCell enableCell;
    private TextCheckCell translitCell;
    private TextCheckCell maskCell;
    private TextCheckCell notificationsCell;
    private TextCheckCell skipBotsCell;
    private TextCheckCell skipGroupsCell;
    private TextCheckCell skipChannelsCell;
    private TextCheckCell skipUsersCell;

    private final Runnable saveRules = () -> {
        if (rulesField == null) {
            return;
        }
        final String value = rulesField.getText().toString();
        if (!value.equals(TmfConfig.keywordRules())) {
            TmfConfig.setKeywordRules(value);
        }
        updateStatus();
    };

    private final TextWatcher rulesWatcher = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            if (rulesField == null) {
                return;
            }
            rulesField.removeCallbacks(saveRules);
            rulesField.postDelayed(saveRules, SAVE_DEBOUNCE_MS);
        }
    };

    @Override
    protected boolean useSimpleActionBar() {
        return true;
    }

    @Override
    public boolean isSupportEdgeToEdge() {
        return true;
    }

    @Override
    public View createView(Context context) {
        setHasOwnBackground(true);

        simpleActionBar.setBackButtonImage(R.drawable.ic_ab_back);
        simpleActionBar.setTitle("关键词过滤");
        simpleActionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        final FrameLayout frameLayout = new FrameLayout(context);
        fragmentView = frameLayout;

        final ScrollView scrollView = new ScrollView(context);
        scrollView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        frameLayout.addView(scrollView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        scrollView.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        addHeader(context, "关键词过滤");
        enableCell = addCheck(context, "启用关键词过滤", TmfConfig.keywordFilterEnabled(), v -> {
            final boolean value = TmfConfig.toggleKeywordFilterEnabled();
            enableCell.setChecked(value);
            updateStatus();
        });

        addDescription(context,
                "每行一条规则；# 开头为注释；! 开头为白名单（命中则这条不过滤）。"
                        + "规则会在聊天列表和消息气泡里生效，正文被替换成等长的点，消息本身不会被删除。");

        rulesField = new EditTextBoldCursor(context);
        rulesField.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        rulesField.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        ThemeBind.hintTextColor(rulesField, Theme.key_windowBackgroundWhiteHintText);
        ThemeBind.cursorColor(rulesField, Theme.key_windowBackgroundWhiteBlackText);
        ThemeBind.lineColors(rulesField, Theme.key_windowBackgroundWhiteInputField,
                Theme.key_windowBackgroundWhiteInputFieldActivated, Theme.key_text_RedRegular, getResourceProvider());
        rulesField.setHint("例如：\nmamba\n免费领取\n\\d{6,}");
        rulesField.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP);
        rulesField.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        rulesField.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        rulesField.setMinLines(4);
        rulesField.setMaxLines(12);
        rulesField.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
        rulesField.setText(TmfConfig.keywordRules());
        rulesField.setSelection(rulesField.length());
        rulesField.addTextChangedListener(rulesWatcher);
        content.addView(rulesField, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 21, 4, 21, 4));

        statusView = new TextView(context);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText4));
        statusView.setPadding(AndroidUtilities.dp(21), AndroidUtilities.dp(2), AndroidUtilities.dp(21), AndroidUtilities.dp(10));
        content.addView(statusView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        addHeader(context, "匹配方式");
        modeCell = new TextSettingsCell(context);
        modeCell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        modeCell.setOnClickListener(v -> showModeDialog());
        content.addView(modeCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        translitCell = addCheck(context, "西里尔/拉丁互折（мамба = mamba）", TmfConfig.keywordTranslit(), v -> {
            final boolean value = !TmfConfig.keywordTranslit();
            TmfConfig.setKeywordTranslit(value);
            translitCell.setChecked(value);
            updateStatus();
        });

        addHeader(context, "不生效的会话（勾选即跳过）");
        skipBotsCell = addCheck(context, "跳过机器人", TmfConfig.keywordSkipBots(), v -> {
            final boolean value = !TmfConfig.keywordSkipBots();
            TmfConfig.setKeywordSkipBots(value);
            skipBotsCell.setChecked(value);
        });
        skipGroupsCell = addCheck(context, "跳过群组", TmfConfig.keywordSkipGroups(), v -> {
            final boolean value = !TmfConfig.keywordSkipGroups();
            TmfConfig.setKeywordSkipGroups(value);
            skipGroupsCell.setChecked(value);
        });
        skipChannelsCell = addCheck(context, "跳过频道", TmfConfig.keywordSkipChannels(), v -> {
            final boolean value = !TmfConfig.keywordSkipChannels();
            TmfConfig.setKeywordSkipChannels(value);
            skipChannelsCell.setChecked(value);
        });
        skipUsersCell = addCheck(context, "跳过私聊", TmfConfig.keywordSkipUsers(), v -> {
            final boolean value = !TmfConfig.keywordSkipUsers();
            TmfConfig.setKeywordSkipUsers(value);
            skipUsersCell.setChecked(value);
        });

        addHeader(context, "命中之后");
        maskCell = addCheck(context, "聊天内打码", TmfConfig.keywordMaskChat(), v -> {
            final boolean value = !TmfConfig.keywordMaskChat();
            TmfConfig.setKeywordMaskChat(value);
            maskCell.setChecked(value);
        });
        notificationsCell = addCheck(context, "不弹通知", TmfConfig.keywordSuppressNotifications(), v -> {
            final boolean value = !TmfConfig.keywordSuppressNotifications();
            TmfConfig.setKeywordSuppressNotifications(value);
            notificationsCell.setChecked(value);
        });

        addDescription(context,
                "打码只在客户端渲染层生效：原文仍在服务器上，关掉开关或重新进入聊天即可恢复。"
                        + "已下载的媒体文件不受影响。");

        addFooterSpace(context);
        updateModeCell();
        updateStatus();
        return fragmentView;
    }

    private void addHeader(Context context, String text) {
        final HeaderCell header = new HeaderCell(context);
        header.setText(text);
        content.addView(header, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void addDescription(Context context, String text) {
        final TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText4));
        view.setLineSpacing(AndroidUtilities.dp(2), 1f);
        view.setText(text);
        view.setPadding(AndroidUtilities.dp(21), AndroidUtilities.dp(8), AndroidUtilities.dp(21), AndroidUtilities.dp(12));
        content.addView(view, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    private void addFooterSpace(Context context) {
        final View space = new View(context);
        content.addView(space, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 24));
    }

    private TextCheckCell addCheck(Context context, String text, boolean checked, View.OnClickListener listener) {
        final TextCheckCell cell = new TextCheckCell(context);
        cell.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        cell.setTextAndCheck(text, checked, false);
        cell.setOnClickListener(listener);
        content.addView(cell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        return cell;
    }

    private void updateModeCell() {
        if (modeCell != null) {
            modeCell.setTextAndValue("匹配方式", TmfConfig.keywordMode().label, false);
        }
    }

    private void showModeDialog() {
        if (getParentActivity() == null) {
            return;
        }
        final KeywordMatcher.Mode[] modes = KeywordMatcher.Mode.values();
        final CharSequence[] items = new CharSequence[modes.length];
        for (int i = 0; i < modes.length; i++) {
            items[i] = modes[i].label + (modes[i] == KeywordMatcher.Mode.REGEX ? "（高级）" : "");
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle("匹配方式");
        builder.setItems(items, (dialog, which) -> {
            TmfConfig.setKeywordMode(modes[which]);
            updateModeCell();
            updateStatus();
        });
        showDialog(builder.create());
    }

    private void updateStatus() {
        if (statusView == null) {
            return;
        }
        final KeywordMatcher.Compiled rules = KeywordFilterRuntime.get().compiled();
        if (rules.isEmpty()) {
            statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText4));
            statusView.setText("尚未配置规则，过滤不会生效");
            return;
        }
        final StringBuilder builder = new StringBuilder();
        builder.append(rules.size()).append(" 条规则");
        if (rules.whitelistSize() > 0) {
            builder.append("，").append(rules.whitelistSize()).append(" 条白名单");
        }
        if (!TmfConfig.keywordFilterEnabled()) {
            builder.append(" · 当前已关闭");
        }
        if (!rules.errors().isEmpty()) {
            builder.append("\n").append(TextUtils.join("\n", rules.errors()));
            statusView.setTextColor(Theme.getColor(Theme.key_text_RedRegular));
        } else {
            statusView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText4));
        }
        statusView.setText(builder.toString());
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        if (rulesField != null) {
            rulesField.removeCallbacks(saveRules);
        }
        saveRules.run();
    }
}
