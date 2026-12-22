package com.wintersold1er.bilitv;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import android.util.TypedValue;

import androidx.annotation.Nullable;
import androidx.core.text.HtmlCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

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
 * {@code url}/{@code autoFocus}/{@code from}），非法 → 空态；type=1 FEEDBACK →
 * 反馈展示页（6 分类选中 + {@code GET /x/tv/short_feedback_docs} 引导文案 +
 * 双 QR 图片，官方 FeedBackFragment 同构，无输入框、无提交）；type=3 KEFU →
 * 客服展示页（设备信息 + 客服二维码 + feed_link，官方 KefuFragment 同构）；
 * 其余 QA → 本地问答列表，问题行（{@code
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
    /** 反馈页代次：每次渲染 type1 递增，short_feedback_docs 回调比对丢弃过期响应。 */
    private int feedbackGeneration;
    /** 当前选中的反馈分类下标（-1 = 未选），切换 Tab / 重渲染时复位。 */
    private int selectedFeedbackIndex = -1;
    /** 已拉取的短反馈引导文案（解析后），未拉取为 null。 */
    private List<Models.FeedbackDoc> feedbackDocs;
    /** 当前选中的反馈分类 View（与 feedbackCategories 下标对应）。 */
    private final java.util.List<TextView> feedbackCategoryViews = new java.util.ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // 冷态直启（绕过 MainActivity）时 Prefs 尚未 init，load() 经
        // BiliClient → Prefs.buvid3() 会抛 IllegalStateException；
        // 与其它 Activity 同口径在此先 init（Prefs.init 幂等，重复调用无害）。
        Prefs.init(this);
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
        // 失效在途 short_feedback_docs 回调，避免切走后回写到新内容。
        feedbackGeneration++;
        selectedFeedbackIndex = -1;
        feedbackCategoryViews.clear();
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
                renderFeedback(tab);
                break;
            case KEFU:
                renderKefu(tab);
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

    // ------------------------------------------------------------ type1 反馈展示

    /**
     * 反馈展示页（官方 FeedBackFragment）：标题 + 6 分类可聚焦网格 +
     * 选中分类的 short_feedback_docs 引导文案 + 双 QR 图片（Glide 加载
     * 官方 feedback.left_qr/right_qr 图片 URL；该 QR 为图片素材、内容
     * 无法由 URL 解码，故不以 ZXing 伪造，加载失败仅留标题不崩）。
     * 点击分类仅更新选中态并显示匹配 type 的 doc，不提交任何内容。
     */
    private void renderFeedback(Models.HelpTabPage tab) {
        View root = getLayoutInflater().inflate(R.layout.help_feedback_pane, bodyFrame, false);
        TextView title = root.findViewById(R.id.help_feedback_title);
        if (title != null) {
            String name = HelpPageLogic.displayName(tab);
            title.setText(name.isEmpty()
                    ? getString(R.string.help_feedback_title_default) : name);
        }
        LinearLayout grid = root.findViewById(R.id.help_feedback_grid);
        feedbackCategoryViews.clear();
        if (grid != null) {
            // 2 行 × 3 列行布局：GridLayout 的列权重 spec + width=0 在
            // 实测中未分配宽度（6 项 bounds 宽均为 0，round-024），改用
            // horizontal LinearLayout 行 + 子项 width=0/layout_weight=1
            // 均分父容器宽度，保证非零宽、可聚焦、可点击。
            int columns = HelpPageLogic.FEEDBACK_GRID_COLUMNS;
            List<Models.FeedbackCategory> categories = HelpPageLogic.feedbackCategories();
            LinearLayout currentRow = null;
            int currentRowIndex = -1;
            for (int i = 0; i < categories.size(); i++) {
                final int index = i;
                int[] cell = HelpPageLogic.feedbackGridCell(index, columns);
                if (cell[0] != currentRowIndex) {
                    currentRow = new LinearLayout(this);
                    currentRow.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT);
                    if (cell[0] > 0) {
                        rowParams.topMargin = dpToPx(12);
                    }
                    currentRow.setLayoutParams(rowParams);
                    grid.addView(currentRow);
                    currentRowIndex = cell[0];
                }
                TextView item = new TextView(this);
                item.setText(categories.get(i).label);
                item.setTextColor(getResources().getColor(R.color.white_text_70, getTheme()));
                item.setTextSize(12f);
                item.setPadding(16, 16, 16, 16);
                // 分类项用带 state_selected 的 selector：选中粉填充、焦点描边，
                // 不再只靠文字色区分。
                item.setBackgroundResource(R.drawable.bg_feedback_category);
                item.setFocusable(true);
                item.setClickable(true);
                item.setGravity(android.view.Gravity.CENTER);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (cell[1] > 0) {
                    params.leftMargin = dpToPx(12);
                }
                item.setLayoutParams(params);
                item.setOnClickListener(v -> selectFeedbackCategory(index));
                currentRow.addView(item);
                feedbackCategoryViews.add(item);
            }
        }
        bodyFrame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        // 双 QR：图片 URL 加载（官方 BiliImageView 同源素材），失败不崩。
        ImageView leftQr = root.findViewById(R.id.help_feedback_qr_left);
        if (leftQr != null) {
            Glide.with(this).load(HelpPageLogic.FEEDBACK_LEFT_QR_URL).into(leftQr);
        }
        ImageView rightQr = root.findViewById(R.id.help_feedback_qr_right);
        if (rightQr != null) {
            Glide.with(this).load(HelpPageLogic.FEEDBACK_RIGHT_QR_URL).into(rightQr);
        }
        feedbackDocs = null;
        selectFeedbackCategory(0);
        fetchFeedbackDocs();
    }

    private void selectFeedbackCategory(int index) {
        if (index < 0 || index >= feedbackCategoryViews.size()) {
            return;
        }
        selectedFeedbackIndex = index;
        for (int i = 0; i < feedbackCategoryViews.size(); i++) {
            TextView item = feedbackCategoryViews.get(i);
            if (item == null) {
                continue;
            }
            boolean selected = i == selectedFeedbackIndex;
            item.setSelected(selected);
            item.setTextColor(getResources().getColor(
                    selected ? R.color.white : R.color.white_text_70, getTheme()));
        }
        showFeedbackDoc();
        TextView selected = feedbackCategoryViews.get(index);
        if (selected != null) {
            selected.requestFocus();
        }
    }

    private void showFeedbackDoc() {
        View docView = bodyFrame == null ? null
                : bodyFrame.getChildAt(bodyFrame.getChildCount() - 1);
        if (docView == null) {
            return;
        }
        TextView doc = docView.findViewById(R.id.help_feedback_doc);
        if (doc == null) {
            return;
        }
        String text = HelpPageLogic.feedbackDocForIndex(feedbackDocs, selectedFeedbackIndex);
        if (text == null) {
            doc.setText(getString(R.string.help_feedback_doc_empty));
        } else {
            // short_feedback_docs 的 doc 含 HTML（<br> / <font color>，
            // round-024 dump 实测直显转义文本）：按官方 HTML 渲染口径
            // 解析为富文本；纯文本 doc 经 fromHtml 原样返回。
            doc.setText(HtmlCompat.fromHtml(text, HtmlCompat.FROM_HTML_MODE_LEGACY));
        }
    }

    private int dpToPx(int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }

    private void fetchFeedbackDocs() {
        final int generation = ++feedbackGeneration;
        final int loadGen = loadGeneration;
        BiliClient.fetchShortFeedbackDocs(new BiliClient.Callback<String>() {
            @Override
            public void onSuccess(String json) {
                if (!isCurrent(loadGen) || generation != feedbackGeneration
                        || selectedFeedbackIndex < 0) {
                    return;
                }
                try {
                    feedbackDocs = HelpPageLogic.parseFeedbackDocs(json);
                    showFeedbackDoc();
                } catch (RuntimeException e) {
                    Log.e(TAG, "parse short_feedback_docs crashed", e);
                    showFeedbackDoc();
                }
            }

            @Override
            public void onError(String reason) {
                if (!isCurrent(loadGen) || generation != feedbackGeneration) {
                    return;
                }
                // 拉取失败：保留空提示，不崩、不提交。
                Log.w(TAG, "short_feedback_docs failed: " + reason);
                showFeedbackDoc();
            }
        });
    }

    // ------------------------------------------------------------ type3 客服展示

    /**
     * 客服展示页（官方 KefuFragment）：设备信息 + 客服二维码 + 文案。
     * 设备ID 取 {@link TvAuthStore#localId()}（buvid 格式，官方
     * TvUtils.getBuvid 同类来源），MID 取 TvAuthStore.mid()，版本取
     * BuildConfig.VERSION_NAME；编码格式无可靠来源（官方读缓存解码
     * 格式），不显示该行。ext.feed_link 合法 https 时作图片加载
     * （官方同源），加载失败回退 ZXing 生成默认客服 URL 二维码；
     * 无合法 feed_link 时直接生成二维码。全程不提交。
     */
    private void renderKefu(Models.HelpTabPage tab) {
        View root = getLayoutInflater().inflate(R.layout.help_kefu_pane, bodyFrame, false);
        TextView title = root.findViewById(R.id.help_kefu_title);
        if (title != null) {
            String name = HelpPageLogic.displayName(tab);
            title.setText(name.isEmpty()
                    ? getString(R.string.help_kefu_title_default) : name);
        }
        TextView deviceInfo = root.findViewById(R.id.help_kefu_device_info);
        if (deviceInfo != null) {
            String deviceId = null;
            try {
                deviceId = TvAuthStore.localId();
            } catch (RuntimeException e) {
                Log.w(TAG, "localId unavailable", e);
            }
            long mid = 0L;
            try {
                mid = TvAuthStore.mid();
            } catch (RuntimeException e) {
                Log.w(TAG, "mid unavailable", e);
            }
            List<String> lines = HelpPageLogic.deviceInfoLines(
                    Build.MODEL, deviceId, mid, BuildConfig.VERSION_NAME, null);
            StringBuilder text = new StringBuilder();
            for (String line : lines) {
                if (text.length() > 0) {
                    text.append('\n');
                }
                text.append(line);
            }
            deviceInfo.setText(text.toString());
        }
        ImageView qr = root.findViewById(R.id.help_kefu_qr);
        TextView qrText = root.findViewById(R.id.help_kefu_qr_text);
        if (qrText != null) {
            qrText.setText(HelpPageLogic.kefuText());
        }
        String feedLink = HelpPageLogic.resolveFeedLink(tab == null ? null : tab.ext);
        TextView feedLinkView = root.findViewById(R.id.help_kefu_feed_link);
        if (feedLink != null && feedLinkView != null) {
            feedLinkView.setText(getString(R.string.help_kefu_feed_link, feedLink));
            feedLinkView.setVisibility(View.VISIBLE);
            feedLinkView.setOnClickListener(v -> WebViewActivity.open(
                    this, feedLink, false, WEBVIEW_FROM));
        }
        if (qr != null) {
            if (feedLink != null) {
                // 官方：feed_link 非空作图片加载；失败回退默认 URL 二维码。
                Glide.with(this).load(feedLink)
                        .listener(new RequestListener<android.graphics.drawable.Drawable>() {
                            @Override
                            public boolean onLoadFailed(GlideException e, Object model,
                                                        Target<android.graphics.drawable.Drawable> target,
                                                        boolean isFirstResource) {
                                setQrBitmap(qr, HelpPageLogic.kefuQrUrl(), qrText);
                                return true;
                            }

                            @Override
                            public boolean onResourceReady(android.graphics.drawable.Drawable resource,
                                                           Object model,
                                                           Target<android.graphics.drawable.Drawable> target,
                                                           DataSource dataSource,
                                                           boolean isFromMemoryCache) {
                                return false;
                            }
                        }).into(qr);
            } else {
                setQrBitmap(qr, HelpPageLogic.kefuQrUrl(), qrText);
            }
        }
        bodyFrame.addView(root, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        if (qr != null) {
            qr.setFocusable(true);
            qr.requestFocus();
        }
    }

    private void setQrBitmap(ImageView qr, String content, TextView qrText) {
        if (qr == null) {
            return;
        }
        Bitmap bitmap = makeQrBitmap(content, 480);
        if (bitmap == null) {
            qr.setImageBitmap(null);
            if (qrText != null) {
                qrText.setText(R.string.help_kefu_qr_unavailable);
            }
            return;
        }
        qr.setImageBitmap(bitmap);
    }

    /** ZXing 生成二维码 Bitmap（LoginActivity.makeQrBitmap 同口径）；失败 → null。 */
    private static Bitmap makeQrBitmap(String content, int sizePx) {
        if (content == null || content.trim().isEmpty()) {
            return null;
        }
        try {
            Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
            hints.put(EncodeHintType.MARGIN, 4);
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            BitMatrix matrix = new QRCodeWriter().encode(
                    content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints);
            int w = matrix.getWidth();
            int h = matrix.getHeight();
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int offset = y * w;
                for (int x = 0; x < w; x++) {
                    pixels[offset + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            return bmp;
        } catch (WriterException | RuntimeException e) {
            Log.w(TAG, "qr bitmap failed", e);
            return null;
        }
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
