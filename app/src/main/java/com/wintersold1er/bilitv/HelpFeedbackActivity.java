package com.wintersold1er.bilitv;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * 帮助与反馈页（个人中心 Mine grid code 11 = 官方 {@code HelpFeedbackActivity}
 * / {@code /faq}，与播放器 903 同源；已由 Mine/Manifest 接线，本类只负责页面本体）。
 *
 * <p>数据源：{@code GET /x/tv/personal_center/help_self}（无参数，
 * {@link BiliClient#fetchHelpTabAndContent} → {@link HelpPageLogic#resolveTabs}）。
 * 无 access_key 时是否需登录未证实——照调；失败/空 → 空态 + 可聚焦重试。</p>
 *
 * <p>Tab 内容按 {@link HelpPageLogic#kindForType} 分派（官方
 * HelpContentPagerAdapter）：type=2 WEBVIEW → {@code ext.jump_url} 经
 * {@link H5Url#isAllowedUrl} 校验后启动 {@link WebViewActivity}（extras
 * {@code url}/{@code autoFocus}/{@code from}），非法 → 空态；type=1 FEEDBACK /
 * type=3 KEFU → 首版安全占位（反馈提交端点、客服引导文本与二维码素材均未证实，
 * 不造假提交、不伪造二维码）；其余 QA → 本地问答列表，问题行（{@code
 * help_qa_question} 本身，焦点/点击 View）OK 展开/收起答案，展开时渲染
 * 首图占位与 jump_info 跳转入口（仅 https 合法）。{@code show_entry=true}
 * 时按官方 MakeQaDataUseCase 在列表尾追加「联系客服」可聚焦条目，其点击
 * 目标未证实 → Toast 安全降级并返焦该条目（不清空/不遮挡 QA 列表，
 * 重复点击幂等），不造假跳转。</p>
 *
 * <p>横屏全屏（ScaledActivityBase + IMMERSIVE_STICKY，同 AboutActivity 口径）；
 * 异步回调以 isFinishing/isDestroyed + 代次（loadGeneration）守卫，过期回调
 * 丢弃；回调异常不吞，记日志后走空态。</p>
 */
public class HelpFeedbackActivity extends ScaledActivityBase {

    private static final String TAG = "HelpFeedbackActivity";
    /** WebViewActivity 启动来源标识（仅记录，不拼入 URL）。 */
    private static final String WEBVIEW_FROM = "help_feedback";

    private LinearLayout tabsContainer;
    private ProgressBar loadingBar;
    private TextView statusText;
    private TextView retryButton;
    private FrameLayout bodyFrame;

    private List<Models.HelpTabPage> tabs;
    private int selectedIndex = -1;
    /** 当前 QA 页的展开行下标，-1 = 全部收起；切换 Tab 时复位。 */
    private int expandedIndex = -1;
    /** 当前 QA 列表的答案视图（与 answers 下标对应），切换 Tab 时重建。 */
    private final java.util.List<TextView> qaAnswerViews = new java.util.ArrayList<>();
    /** 当前 QA 列表的图片占位视图（与 answers 下标对应，可为 null）。 */
    private final java.util.List<TextView> qaImageViews = new java.util.ArrayList<>();
    /** 当前 QA 列表的跳转入口视图（与 answers 下标对应，可为 null）。 */
    private final java.util.List<TextView> qaJumpViews = new java.util.ArrayList<>();
    /** 当前 QA 列表的数据（与 qaAnswerViews 同下标，供展开时取 jump/images）。 */
    private final java.util.List<Models.QuestionAnswer> qaAnswers = new java.util.ArrayList<>();
    /** 加载代次：每次 load() 递增，回调比对以丢弃过期响应。 */
    private int loadGeneration;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentViewScaled(R.layout.page_help_feedback);
        tabsContainer = findViewById(R.id.help_tabs);
        loadingBar = findViewById(R.id.help_loading);
        statusText = findViewById(R.id.help_status);
        retryButton = findViewById(R.id.help_retry);
        bodyFrame = findViewById(R.id.help_body);
        if (retryButton != null) {
            retryButton.setOnClickListener(v -> load());
        }
        load();
    }

    // ---------------------------------------------------------------- 加载

    private void load() {
        final int generation = ++loadGeneration;
        tabs = null;
        selectedIndex = -1;
        expandedIndex = -1;
        clearTabs();
        clearBody();
        showLoading();
        BiliClient.fetchHelpTabAndContent(new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String json) {
                if (!isCurrent(generation)) {
                    return;
                }
                try {
                    List<Models.HelpTabPage> parsed = HelpPageLogic.resolveTabs(json);
                    if (parsed.isEmpty()) {
                        showEmpty(getString(R.string.help_empty));
                        return;
                    }
                    tabs = parsed;
                    renderTabs();
                    selectTab(0);
                    focusFirstTab();
                } catch (RuntimeException e) {
                    Log.e(TAG, "render help tabs crashed", e);
                    showEmpty(getString(R.string.help_load_failed));
                }
            }

            @Override
            public void onError(String reason) {
                if (!isCurrent(generation)) {
                    return;
                }
                Log.w(TAG, "help_self failed: " + reason);
                showEmpty(reason == null || reason.isEmpty()
                        ? getString(R.string.help_load_failed) : reason);
            }
        });
    }

    private boolean isCurrent(int generation) {
        return !isFinishing() && !isDestroyed() && generation == loadGeneration;
    }

    private void showLoading() {
        hideBody();
        if (loadingBar != null) {
            loadingBar.setVisibility(View.VISIBLE);
        }
        if (statusText != null) {
            statusText.setVisibility(View.GONE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
    }

    private void showEmpty(String message) {
        hideBody();
        if (loadingBar != null) {
            loadingBar.setVisibility(View.GONE);
        }
        if (statusText != null) {
            statusText.setText(message);
            statusText.setVisibility(View.VISIBLE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.VISIBLE);
            retryButton.requestFocus();
        }
    }

    private void hideBody() {
        if (bodyFrame != null) {
            bodyFrame.setVisibility(View.GONE);
            bodyFrame.removeAllViews();
        }
    }

    private void clearBody() {
        hideBody();
    }

    private void clearTabs() {
        if (tabsContainer != null) {
            tabsContainer.removeAllViews();
        }
    }

    // ---------------------------------------------------------------- Tab

    private void renderTabs() {
        clearTabs();
        if (tabsContainer == null || tabs == null) {
            return;
        }
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            View item = getLayoutInflater().inflate(R.layout.item_help_tab, tabsContainer, false);
            TextView title = item.findViewById(R.id.help_tab_title);
            if (title != null) {
                String name = HelpPageLogic.displayName(tabs.get(i));
                title.setText(name.isEmpty()
                        ? getString(R.string.help_tab_unnamed_fmt, i + 1) : name);
            }
            item.setOnClickListener(v -> selectTab(index));
            tabsContainer.addView(item);
        }
    }

    private void focusFirstTab() {
        if (tabsContainer != null && tabsContainer.getChildCount() > 0) {
            View first = tabsContainer.getChildAt(0);
            first.requestFocus();
            // 窗口焦点未就绪时立即 requestFocus 可能丢失，下一帧再取。
            first.post(first::requestFocus);
        }
    }

    private void selectTab(int index) {
        if (tabs == null || index < 0 || index >= tabs.size()) {
            return;
        }
        selectedIndex = index;
        expandedIndex = -1;
        qaAnswerViews.clear();
        qaImageViews.clear();
        qaJumpViews.clear();
        qaAnswers.clear();
        updateTabVisuals();
        renderContent(tabs.get(index));
    }

    private void updateTabVisuals() {
        if (tabsContainer == null) {
            return;
        }
        for (int i = 0; i < tabsContainer.getChildCount(); i++) {
            View item = tabsContainer.getChildAt(i);
            TextView title = item.findViewById(R.id.help_tab_title);
            View underline = item.findViewById(R.id.help_tab_underline);
            boolean selected = i == selectedIndex;
            if (title != null) {
                title.setTextColor(getResources().getColor(
                        selected ? R.color.white : R.color.white_70, getTheme()));
            }
            if (underline != null) {
                underline.setVisibility(selected ? View.VISIBLE : View.GONE);
            }
        }
    }

    // ---------------------------------------------------------------- 内容

    private void renderContent(Models.HelpTabPage tab) {
        if (bodyFrame == null) {
            return;
        }
        if (loadingBar != null) {
            loadingBar.setVisibility(View.GONE);
        }
        if (statusText != null) {
            statusText.setVisibility(View.GONE);
        }
        if (retryButton != null) {
            retryButton.setVisibility(View.GONE);
        }
        bodyFrame.removeAllViews();
        bodyFrame.setVisibility(View.VISIBLE);
        switch (HelpPageLogic.kindOf(tab)) {
            case WEBVIEW: {
                String url = HelpPageLogic.resolveWebUrl(tab);
                if (url != null) {
                    showPlaceholder(getString(R.string.help_opening_webview));
                    WebViewActivity.open(this, url, false, WEBVIEW_FROM);
                } else {
                    showPlaceholder(getString(R.string.help_webview_unavailable));
                }
                break;
            }
            case FEEDBACK:
                // 反馈提交端点与引导文本未证实：安全占位，不造假提交/假二维码。
                showPlaceholder(getString(R.string.help_feedback_unavailable));
                break;
            case KEFU:
                // 客服引导文本与二维码素材未证实：安全占位，不伪造二维码。
                showPlaceholder(getString(R.string.help_kefu_unavailable));
                break;
            case QA:
            default:
                renderQaList(tab);
                break;
        }
    }

    /** 占位替换语义：先清空 bodyFrame 再放唯一占位，重复调用不叠加、
     *  不在 QA 列表之上叠一层 WRAP_CONTENT 文案。 */
    private void showPlaceholder(String text) {
        if (bodyFrame == null) {
            return;
        }
        bodyFrame.removeAllViews();
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(getResources().getColor(R.color.white_text_70, getTheme()));
        view.setTextSize(12f);
        view.setPadding(0, 20, 0, 0);
        bodyFrame.addView(view, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
    }

    private void renderQaList(Models.HelpTabPage tab) {
        List<Models.QuestionAnswer> answers = HelpPageLogic.answersOf(tab);
        if (answers.isEmpty() && !HelpPageLogic.showContactEntry(tab)) {
            showPlaceholder(getString(R.string.help_qa_empty));
            return;
        }
        qaAnswerViews.clear();
        qaImageViews.clear();
        qaJumpViews.clear();
        qaAnswers.clear();
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        TextView firstQuestion = null;
        for (int i = 0; i < answers.size(); i++) {
            final int index = i;
            final Models.QuestionAnswer answer = answers.get(i);
            View row = getLayoutInflater().inflate(R.layout.item_help_qa, list, false);
            TextView question = row.findViewById(R.id.help_qa_question);
            TextView answerView = row.findViewById(R.id.help_qa_answer);
            TextView imageView = row.findViewById(R.id.help_qa_image);
            TextView jumpView = row.findViewById(R.id.help_qa_jump);
            if (question != null) {
                question.setText(HelpPageLogic.questionTitle(answer));
                // 监听必须挂在焦点 View（question）本身：question 是
                // focusable+clickable，DPAD_CENTER/触摸由它消费 performClick；
                // 挂父 row 时焦点子 View 抢先消费，父监听永不触发。
                question.setOnClickListener(v -> toggleQaRow(index));
                if (firstQuestion == null) {
                    firstQuestion = question;
                }
            }
            if (answerView != null) {
                answerView.setText(HelpPageLogic.answerText(answer));
                qaAnswerViews.add(answerView);
            } else {
                qaAnswerViews.add(null);
            }
            if (imageView != null) {
                String imageUrl = HelpPageLogic.firstImageUrl(answer);
                imageView.setText(imageUrl == null ? ""
                        : getString(R.string.help_qa_image_fmt, imageUrl));
                qaImageViews.add(imageView);
            } else {
                qaImageViews.add(null);
            }
            if (jumpView != null) {
                String jumpUrl = HelpPageLogic.resolveJumpUrl(answer);
                jumpView.setText(jumpUrl == null
                        ? getString(R.string.help_qa_jump_unavailable)
                        : getString(R.string.help_qa_jump));
                // 非 https 的 jump_schema 无路由宿主：不可点占位，不伪造深链。
                jumpView.setFocusable(jumpUrl != null);
                jumpView.setClickable(jumpUrl != null);
                if (jumpUrl != null) {
                    jumpView.setOnClickListener(v -> WebViewActivity.open(
                            this, jumpUrl, false, WEBVIEW_FROM));
                }
                qaJumpViews.add(jumpView);
            } else {
                qaJumpViews.add(null);
            }
            qaAnswers.add(answer);
            list.addView(row);
        }
        // 官方 MakeQaDataUseCase（bl/c03.smali）：show_entry 时在 QA 列表尾
        // 追加「联系客服」条目（ContactServiceItemViewData，payload=null，
        // 点击目标未证实）。追加为独立可聚焦行，复用问题行样式；点击走
        // 安全降级占位，不造假跳转/不伪造二维码。
        if (HelpPageLogic.showContactEntry(tab)) {
            TextView contact = new TextView(this);
            contact.setText(R.string.help_contact_service);
            contact.setTextColor(getResources().getColor(R.color.white, getTheme()));
            contact.setTextSize(12f);
            contact.setPadding(28, 28, 28, 28);
            contact.setBackgroundResource(R.drawable.bg_acct_btn);
            contact.setFocusable(true);
            contact.setClickable(true);
            contact.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            contact.setOnClickListener(v -> onContactServiceClicked(v));
            list.addView(contact);
            if (firstQuestion == null) {
                firstQuestion = contact;
            }
        }
        bodyFrame.addView(list, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // 首次渲染焦点落首个可聚焦 View（question / 客服条目），便于 DPAD 浏览。
        if (firstQuestion != null) {
            firstQuestion.requestFocus();
            firstQuestion.post(firstQuestion::requestFocus);
        }
    }

    /** 「联系客服」点击：目标未证实 → Toast 安全降级（Phase 2 延期标注见
     *  strings_help）。不调 showPlaceholder：那会清空/遮挡当前 QA 列表，
     *  且重复点击叠加占位。仅提示并把焦点还给被点的客服条目，幂等。 */
    private void onContactServiceClicked(View clicked) {
        Log.i(TAG, "contact service entry tapped; destination unconfirmed, toast only");
        Toast.makeText(this, R.string.help_contact_service_unavailable, Toast.LENGTH_SHORT).show();
        if (clicked != null) {
            clicked.requestFocus();
        }
    }

    private void toggleQaRow(int index) {
        expandedIndex = HelpPageLogic.toggleExpandedIndex(expandedIndex, index);
        // 单展开：同步所有行的答案/图片/跳转入口，避免旧展开行残留可见。
        for (int i = 0; i < qaAnswers.size(); i++) {
            boolean expanded = HelpPageLogic.isExpanded(expandedIndex, i);
            if (i < qaAnswerViews.size() && qaAnswerViews.get(i) != null) {
                qaAnswerViews.get(i).setVisibility(expanded ? View.VISIBLE : View.GONE);
            }
            if (i < qaImageViews.size() && qaImageViews.get(i) != null) {
                qaImageViews.get(i).setVisibility(
                        expanded && HelpPageLogic.hasImages(qaAnswers.get(i))
                                ? View.VISIBLE : View.GONE);
            }
            if (i < qaJumpViews.size() && qaJumpViews.get(i) != null) {
                qaJumpViews.get(i).setVisibility(
                        expanded && HelpPageLogic.hasJumpInfo(qaAnswers.get(i))
                                ? View.VISIBLE : View.GONE);
            }
        }
    }

    // ---------------------------------------------------------------- 沉浸式

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 同 AboutActivity 口径：隐藏系统栏（IMMERSIVE_STICKY）。
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }
}
