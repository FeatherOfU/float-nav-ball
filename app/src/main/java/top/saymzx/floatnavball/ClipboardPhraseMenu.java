package top.saymzx.floatnavball;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import top.saymzx.floatnavball.view.ImageBackgroundDrawable;

/** #39 剪贴板短语菜单：小弹窗贴着球出来，淡入淡出，点弹窗外即关闭。 */
public final class ClipboardPhraseMenu {

    private static View menuView;
    private static View menuPanel;
    private static View editorView;
    private static View editorPanel;

    private ClipboardPhraseMenu() {}

    private static int overlayType() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private static int dp(Context ctx, float v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density);
    }

    private static void fadeIn(View panel) {
        panel.setAlpha(0f);
        panel.animate().alpha(1f).setDuration(170).start();
    }

    /** 按外观设置给弹窗着背景：自定义图用 ImageBackgroundDrawable；纯色用 effectiveColorIndex（跟随系统暗色）。返回前景文字色。 */
    private static int applyBackground(Context ctx, View panel) {
        // v156 阴影开关：elevation 跟背景形状 outline 走（窗全屏画布富余）
        panel.setElevation(Prefs.getBoolPref(ctx, Prefs.KEY_CLIP_SHADOW) ? dp(ctx, 8) : 0);
        int eff = Prefs.effectiveColorIndex(ctx, Prefs.getClipColorIndex(ctx));
        int fallback = Prefs.paletteColorArgb(eff);
        boolean light = Prefs.isLightPalette(eff);
        if (Prefs.getClipMode(ctx) == Prefs.MODE_IMAGE && Prefs.getClipImage(ctx) != null) {
            ImageBackgroundDrawable d = new ImageBackgroundDrawable(fallback, dp(ctx, 12));
            int mask = Prefs.getMask(ctx, Prefs.KEY_MASK_CLIP);
            boolean dark = Prefs.getMaskColor(ctx, Prefs.KEY_MASK_COLOR_CLIP) == Prefs.MASK_BLACK;
            d.configure(Prefs.getClipImage(ctx), mask, dark, fallback, dp(ctx, 12));
            panel.setBackground(d);
            // 文字色跟遮罩色：白遮罩→黑字，黑遮罩→白字（拉高时才看得清）
            return dark ? 0xFFF2F3F5 : 0xFF202225;
        }
        GradientDrawable d = new GradientDrawable();
        d.setColor(fallback);
        d.setCornerRadius(dp(ctx, 12));
        d.setAlpha((int) (Prefs.getClipAlpha(ctx) * 255));
        panel.setBackground(d);
        return light ? 0xFF202225 : 0xFFF2F3F5;
    }

    /** 滑条拖动时只重绘已打开的弹窗背景（不重建窗口）。 */
    public static void refresh(Context ctx) {
        if (menuPanel != null) {
            int textColor = applyBackground(ctx, menuPanel);
            applyTextColor(menuPanel, textColor);
        }
    }

    /** v156 阴影开关实时生效：当前打开的弹窗（菜单/编辑）更新 elevation。 */
    public static void refreshShadow(Context ctx) {
        float e = Prefs.getBoolPref(ctx, Prefs.KEY_CLIP_SHADOW) ? dp(ctx, 8) : 0;
        if (menuPanel != null) menuPanel.setElevation(e);
        if (editorPanel != null) editorPanel.setElevation(e);
    }

    private static void applyTextColor(View root, int color) {
        if (root instanceof TextView) ((TextView) root).setTextColor(color);
        if (root instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
                applyTextColor(((ViewGroup) root).getChildAt(i), color);
            }
        }
    }

    private static final class PhraseAdapter extends ArrayAdapter<String> {
        private final int textColor;
        private final int selectedBg;
        private int selectedPos = -1;
        PhraseAdapter(Context ctx, List<String> items, int textColor) {
            super(ctx, android.R.layout.simple_list_item_1, items);
            this.textColor = textColor;
            // 半透明高亮：底色取文字色（白字→白高亮，黑字→黑高亮），字色不变
            this.selectedBg = (textColor == 0xFFF2F3F5) ? 0x55FFFFFF : 0x55000000;
        }
        void setSelected(int pos) { selectedPos = pos; notifyDataSetChanged(); }
        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = super.getView(position, convertView, parent);
            if (position == selectedPos) {
                v.setBackgroundColor(selectedBg);
            } else {
                v.setBackgroundColor(android.R.color.transparent);
            }
            if (v instanceof TextView) ((TextView) v).setTextColor(textColor);
            return v;
        }
    }

    /** 图标钮：透明底，图标色直接用文字色（白字→白图标，黑字→黑图标），按钮间留 8dp 间距。 */
    private static ImageButton iconButton(Context ctx, int iconRes, int descRes,
                                          int textColor, View.OnClickListener click) {
        ImageButton b = new ImageButton(ctx);
        b.setBackgroundResource(android.R.color.transparent);
        b.setImageResource(iconRes);
        b.setColorFilter(textColor);
        b.setContentDescription(ctx.getString(descRes));
        b.setPadding(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
        lp.leftMargin = dp(ctx, 8);
        b.setLayoutParams(lp);
        b.setOnClickListener(click);
        return b;
    }

    private static void fadeOutAndRemove(View container, View panel) {
        if (panel != null) {
            panel.animate().alpha(0f).setDuration(150)
                    .withEndAction(() -> {
                        try {
                            ((WindowManager) container.getContext()
                                    .getSystemService(Context.WINDOW_SERVICE))
                                    .removeView(container);
                        } catch (Throwable ignored) {}
                    }).start();
        } else if (container != null) {
            try {
                ((WindowManager) container.getContext()
                        .getSystemService(Context.WINDOW_SERVICE)).removeView(container);
            } catch (Throwable ignored) {}
        }
    }

    public static void show(Context ctx) {
        if (menuView != null) {
            try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeView(menuView); } catch (Throwable ignored) {}
            menuView = null;
            menuPanel = null;
        }
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            FrameLayout container = new FrameLayout(ctx);
            container.setBackgroundResource(android.R.color.transparent);

            LinearLayout panel = new LinearLayout(ctx);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            int textColor = applyBackground(ctx, panel);

            TextView title = new TextView(ctx);
            title.setText(R.string.clipboard_menu_title);
            title.setTextSize(15);
            panel.addView(title);

            final List<JSONObject> phrases = ClipboardPhrases.list(ctx);
            List<String> labels = new ArrayList<>();
            for (JSONObject p : phrases) labels.add(p.optString("name"));
            final ListView list = new ListView(ctx);
            final PhraseAdapter adapter = new PhraseAdapter(ctx, labels, textColor);
            list.setAdapter(adapter);
            // 小弹窗：列表只占 220dp，可上下滚动
            list.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 220)));
            final LinearLayout bottom = new LinearLayout(ctx);
            bottom.setOrientation(LinearLayout.HORIZONTAL);
            bottom.setGravity(Gravity.END);
            // 没选中：右下角只有加号；选中后换成编辑 + 复制图标
            bottom.addView(iconButton(ctx, IconSet.resolve(ctx, "add"), R.string.clipboard_add_phrase,
                    textColor, v -> showEditor(ctx, null)));
            list.setOnItemClickListener((parent, view, position, id) -> {
                if (position >= phrases.size()) return;
                adapter.setSelected(position);
                final JSONObject p = phrases.get(position);
                bottom.removeAllViews();
                bottom.addView(iconButton(ctx, IconSet.resolve(ctx, "edit"), R.string.clipboard_edit_phrase,
                        textColor, v -> showEditor(ctx, p)));
                bottom.addView(iconButton(ctx, IconSet.resolve(ctx, "copy"), R.string.clipboard_paste_mode,
                        textColor, v -> {
                            final String phraseId = p.optString("id");
                            // 先关菜单释放窗口焦点，再延时重试粘贴：
                            // 悬浮窗未移除时 getRootInActiveWindow 拿到的是自己，找不到目标输入框。
                            close();
                            final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                            h.postDelayed(new Runnable() {
                                int n = 0;
                                @Override
                                public void run() {
                                    if (ActionRegistry.pastePhrase(ctx, phraseId)) return;
                                    if (++n < 4) h.postDelayed(this, 160);
                                    else android.widget.Toast.makeText(ctx,
                                            R.string.clipboard_copied, android.widget.Toast.LENGTH_SHORT).show();
                                }
                            }, 320);
                        }));
            });
            panel.addView(list);
            panel.addView(bottom);
            applyTextColor(panel, textColor);

            int panelW = dp(ctx, 260);
            int panelH = dp(ctx, 330); // 估算高度，仅用于定位
            float[] anchor = FloatBallService.ballAnchor();
            int left = dp(ctx, 12), top = dp(ctx, 12);
            if (anchor != null && anchor.length >= 4) {
                float cx = anchor[0], cy = anchor[1];
                float sw = anchor[2], sh = anchor[3];
                if (cx < sw / 2f) left = (int) (cx + dp(ctx, 28));
                else left = (int) (cx - panelW - dp(ctx, 28));
                left = (int) Math.max(dp(ctx, 8), Math.min(left, sw - panelW - dp(ctx, 8)));
                top = (int) Math.max(dp(ctx, 8), Math.min(cy - panelH / 2f, sh - panelH - dp(ctx, 8)));
            }
            FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                    panelW, ViewGroup.LayoutParams.WRAP_CONTENT);
            panelLp.gravity = Gravity.TOP | Gravity.START;
            panelLp.leftMargin = left;
            panelLp.topMargin = top;
            container.addView(panel, panelLp);

            // 点弹窗外（容器里但不在 panel 矩形内）→ 淡出关闭
            final Rect panelRect = new Rect(left, top, left + panelW, top + panelH);
            container.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN
                        && !panelRect.contains((int) event.getX(), (int) event.getY())) {
                    close();
                    return true;
                }
                return false;
            });

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    overlayType(), WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            wm.addView(container, lp);
            menuView = container;
            menuPanel = panel;
            fadeIn(panel);
        } catch (Throwable t) {
            Toast.makeText(ctx, R.string.nav_fail, Toast.LENGTH_SHORT).show();
        }
    }

    public static void close() {
        if (menuView != null) {
            View c = menuView;
            View p = menuPanel;
            menuView = null;
            menuPanel = null;
            fadeOutAndRemove(c, p);
        }
    }

    private static void showEditor(Context ctxIn, JSONObject existing) {
        final Context ctx = VisualContext.wrap(ctxIn); // v99：悬浮窗编辑面板 EditText 同样吃 ColorOS 浮动工具栏 getDisplay 崩
        if (editorView != null) {
            try { ((WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE)).removeView(editorView); } catch (Throwable ignored) {}
            editorView = null;
            editorPanel = null;
        }
        try {
            WindowManager wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            FrameLayout container = new FrameLayout(ctx);
            container.setBackgroundResource(android.R.color.transparent);

            LinearLayout panel = new LinearLayout(ctx);
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            int textColor = applyBackground(ctx, panel);
            TextView title = new TextView(ctx);
            title.setText(existing == null ? R.string.clipboard_add_phrase : R.string.clipboard_edit_phrase);
            title.setTextSize(15);
            panel.addView(title);

            final EditText nameEd = new EditText(ctx);
            nameEd.setHint(R.string.clipboard_name_hint);
            nameEd.setHintTextColor(textColor);
            nameEd.setSingleLine(true);
            if (existing != null) nameEd.setText(existing.optString("name"));
            panel.addView(nameEd);
            final EditText textEd = new EditText(ctx);
            textEd.setHint(R.string.clipboard_text_hint);
            textEd.setHintTextColor(textColor);
            if (existing != null) textEd.setText(existing.optString("text"));
            panel.addView(textEd);

            LinearLayout bottom = new LinearLayout(ctx);
            bottom.setOrientation(LinearLayout.HORIZONTAL);
            bottom.setGravity(Gravity.END);
            bottom.addView(iconButton(ctx, R.drawable.ic_check, R.string.clipboard_save,
                    textColor, v -> {
                        String name = nameEd.getText().toString().trim();
                        String text = textEd.getText().toString();
                        if (name.isEmpty() || text.isEmpty()) {
                            Toast.makeText(ctx, R.string.clipboard_empty, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        ClipboardPhrases.savePhrase(ctx,
                                existing == null ? null : existing.optString("id"), name, text);
                        Toast.makeText(ctx, R.string.clipboard_saved, Toast.LENGTH_SHORT).show();
                        closeEditor();
                        show(ctx);
                    }));
            if (existing != null) {
                bottom.addView(iconButton(ctx, IconSet.resolve(ctx, "delete"), R.string.clipboard_delete,
                        textColor, v -> {
                            ClipboardPhrases.delete(ctx, existing.optString("id"));
                            Toast.makeText(ctx, R.string.clipboard_deleted, Toast.LENGTH_SHORT).show();
                            closeEditor();
                            show(ctx);
                        }));
            }
            panel.addView(bottom);
            applyTextColor(panel, textColor);
            // 点弹窗外 → 关闭编辑窗（替代取消按钮）
            container.setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_DOWN
                        && !(panel.getLeft() <= event.getX() && event.getX() <= panel.getRight()
                                && panel.getTop() <= event.getY() && event.getY() <= panel.getBottom())) {
                    closeEditor();
                    return true;
                }
                return false;
            });

            FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                    dp(ctx, 260), ViewGroup.LayoutParams.WRAP_CONTENT);
            panelLp.gravity = Gravity.CENTER;
            container.addView(panel, panelLp);

            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    overlayType(), WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            wm.addView(container, lp);
            editorView = container;
            editorPanel = panel;
            fadeIn(panel);
        } catch (Throwable ignored) {}
    }

    private static void closeEditor() {
        if (editorView != null) {
            View c = editorView;
            View p = editorPanel;
            editorView = null;
            editorPanel = null;
            fadeOutAndRemove(c, p);
        }
    }
}
