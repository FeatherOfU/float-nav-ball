package top.saymzx.floatnavball;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;

/**
 * 外观设置页（#28）：两个页签。
 *  - 纯色：全局预设黑白灰+跟随系统（四组件一致才高亮）+ 各组件独立黑白灰+跟随系统。
 *  - 自定义背景：四个组件各自从相册选图（中心裁切），菜单/面板可调遮罩深浅；
 *    选图后该组件的黑白灰不生效。
 */
public class AppearanceActivity extends AppCompatActivity {

    private static final int REQ_PICK = 2001;
    private static final int[] COLORS = {
            Prefs.COLOR_WHITE, Prefs.COLOR_GRAY, Prefs.COLOR_BLACK, Prefs.COLOR_FOLLOW
    };
    private static final int[] COLOR_LABELS = {
            R.string.color_white, R.string.color_gray, R.string.color_black, R.string.color_follow
    };

    private LinearLayout container;
    private boolean imageTab;
    // 选图目标：组件标识（ball/menu/panel/recall），null=无
    private String pickingFor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_appearance);
        setTitle(R.string.appearance_entry);
        container = findViewById(R.id.appearanceContainer);
        imageTab = Prefs.getAppearanceTab(this) == 1;
    }

    @Override
    protected void onResume() {
        super.onResume();
        imageTab = Prefs.getAppearanceTab(this) == 1;
        applyTabModes();
        rebuild();
    }

    private void rebuild() {
        container.removeAllViews();

        // 页签切换
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.addView(tabButton(R.string.tab_solid, !imageTab));
        tabs.addView(tabButton(R.string.tab_image, imageTab));
        container.addView(tabs);

        TextView note = new TextView(this);
        note.setText(imageTab ? R.string.appearance_image_note : R.string.appearance_hint);
        note.setTextColor(getResources().getColor(R.color.text_tertiary));
        note.setTextSize(13);
        note.setPadding(0, (int) dp(10), 0, 0);
        container.addView(note);

        if (imageTab) {
            buildImageTab();
        } else {
            buildSolidTab();
        }

        // 图标风格：两个页签下都显示，全 App 统一生效
        buildIconStyleCard();
    }

    // 横向小卡行，切换风格时只重建它，不重建整页
    private LinearLayout styleCardsRow;

    private void buildIconStyleCard() {
        LinearLayout body = newCard(R.string.icon_style_title, 0);
        TextView hint = new TextView(this);
        hint.setText(R.string.icon_style_hint);
        hint.setTextColor(getResources().getColor(R.color.text_tertiary));
        hint.setTextSize(12);
        hint.setPadding(0, (int) dp(4), 0, (int) dp(10));
        body.addView(hint);

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        styleCardsRow = new LinearLayout(this);
        styleCardsRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(styleCardsRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(hsv);

        fillStyleCards();
        container.addView(newCardView(body));
    }

    /** 填充四张风格小卡（图标缩略 + 名称，选中高亮）。 */
    private void fillStyleCards() {
        styleCardsRow.removeAllViews();
        final int current = Prefs.getIconStyle(this);
        for (int style = 0; style < 4; style++) {
            styleCardsRow.addView(buildStyleCard(style, style == current));
        }
    }

    private android.view.View buildStyleCard(final int style, boolean selected) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int cardW = (int) dp(92);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(cardW, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.rightMargin = (int) dp(10);
        card.setLayoutParams(cardLp);
        card.setPadding((int) dp(8), (int) dp(10), (int) dp(8), (int) dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        if (selected) {
            bg.setColor(getResources().getColor(R.color.card_bg));
            bg.setStroke((int) dp(2), getResources().getColor(R.color.text_secondary));
        } else {
            bg.setColor(getResources().getColor(R.color.card_stroke));
            bg.setStroke(0, 0);
        }
        card.setBackground(bg);

        // 三个真实图标缩略
        LinearLayout thumbs = new LinearLayout(this);
        thumbs.setOrientation(LinearLayout.HORIZONTAL);
        thumbs.setGravity(Gravity.CENTER);
        String[] keys = {"home", "screenshot", "settings"};
        for (String key : keys) {
            ImageView iv = new ImageView(this);
            iv.setImageResource(IconSet.resolveForStyle(this, style, key));
            int box = (int) dp(22);
            iv.setLayoutParams(new LinearLayout.LayoutParams(box, box));
            iv.setPadding((int) dp(3), (int) dp(3), (int) dp(3), (int) dp(3));
            iv.setBackground(ContextCompat.getDrawable(this, R.drawable.ic_style_thumb_bg));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) iv.getLayoutParams();
            lp.rightMargin = (int) dp(3);
            iv.setLayoutParams(lp);
            thumbs.addView(iv);
        }
        card.addView(thumbs);

        TextView name = new TextView(this);
        name.setText(IconSet.labelRes(style));
        name.setTextColor(getResources().getColor(R.color.text_primary));
        name.setTextSize(12);
        name.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = (int) dp(8);
        name.setLayoutParams(nlp);
        card.addView(name);

        card.setOnClickListener(v -> {
            if (Prefs.getIconStyle(this) == style) return;
            Prefs.setIconStyle(this, style);
            notifyIconStyleChanged();
            fillStyleCards();
        });
        return card;
    }

    /** 通知悬浮球服务重建菜单/面板图标（图标风格实时生效）。 */
    private void notifyIconStyleChanged() {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_REFRESH_ICONS);
        ContextCompat.startForegroundService(this, i);
    }

    /** v156 阴影开关行（组件卡片尾）：标签 + 开关，拨动写 Prefs + 通知服务实时生效。 */
    private void addShadowSwitchRow(LinearLayout body, int labelRes, String shadowKey) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) dp(12), 0, 0);
        TextView tv = new TextView(this);
        tv.setText(labelRes);
        tv.setTextSize(14);
        tv.setTextColor(getResources().getColor(R.color.text_primary));
        row.addView(tv, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        com.google.android.material.materialswitch.MaterialSwitch sw =
                new com.google.android.material.materialswitch.MaterialSwitch(this);
        sw.setChecked(Prefs.getBoolPref(this, shadowKey));
        sw.setOnCheckedChangeListener((v, c) -> {
            Prefs.setBoolPref(this, shadowKey, c);
            notifyComponentShadowChanged();
        });
        row.addView(sw);
        body.addView(row);
    }

    /** 通知服务阴影开关实时生效（notifyIconStyleChanged 同范式）。 */
    private void notifyComponentShadowChanged() {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_COMPONENT_SHADOW_REFRESH);
        ContextCompat.startForegroundService(this, i);
    }

    private int shadowLabelForId(String id) {
        switch (id) {
            case "ball": return R.string.appearance_ball_shadow;
            case "menu": return R.string.appearance_menu_shadow;
            case "panel": return R.string.appearance_panel_shadow;
            case "recall": return R.string.appearance_recall_shadow;
            default: return R.string.appearance_clip_shadow;
        }
    }

    private String shadowKeyForId(String id) {
        switch (id) {
            case "ball": return Prefs.KEY_BALL_SHADOW;
            case "menu": return Prefs.KEY_MENU_SHADOW;
            case "panel": return Prefs.KEY_PANEL_SHADOW;
            case "recall": return Prefs.KEY_RECALL_SHADOW;
            default: return Prefs.KEY_CLIP_SHADOW;
        }
    }

    /** 二选一按钮统一选中态（与主页一致）：选中 = 原填充色 + 白字；未选中 = 透明底 + 灰色描边 + 灰色字。 */
    private void setToggleButtonState(MaterialButton b, boolean selected) {
        int gray = ContextCompat.getColor(this, R.color.text_secondary);
        if (selected) {
            // 深色模式换深石板灰底+灰白字：浅色底+白字在深色下太晃
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Night.selFill(this)));
            b.setStrokeWidth(0);
            b.setTextColor(Night.selFillText(this));
        } else {
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    android.graphics.Color.TRANSPARENT));
            b.setStrokeWidth(Math.max(1, (int) dp(1)));
            b.setStrokeColor(android.content.res.ColorStateList.valueOf(gray));
            b.setTextColor(gray);
        }
        b.setAlpha(1f);
    }

    private MaterialButton tabButton(int label, boolean selected) {
        MaterialButton b = new MaterialButton(this);
        b.setText(label);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(0, (int) dp(12), (int) dp(6), 0);
        b.setLayoutParams(lp);
        setToggleButtonState(b, selected);
        b.setOnClickListener(v -> {
            imageTab = (label == R.string.tab_image);
            Prefs.setAppearanceTab(this, imageTab ? 1 : 0);
            applyTabModes(); // 切 tab 时把各组件切到对应模式（纯色/图片），两 tab 状态独立
            rebuild();
        });
        return b;
    }

    /** 切 tab：自定义页→有图的组件设 IMAGE；纯色页→所有组件设 SOLID。图路径始终保留。 */
    private void applyTabModes() {
        String[] ids = {"ball", "menu", "panel", "recall", "clip"};
        for (String id : ids) {
            String modeKey = modeKeyFor(id);
            if (imageTab) {
                if (Prefs.getImagePath(this, imgKeyFor(id)) != null) {
                    Prefs.setMode(this, modeKey, Prefs.MODE_IMAGE);
                }
            } else {
                Prefs.setMode(this, modeKey, Prefs.MODE_SOLID);
            }
        }
    }

    // ================= 纯色页 =================

    private void buildSolidTab() {
        // 全局预设
        LinearLayout gbody = newCard(R.string.appearance_global, R.string.appearance_global_hint);
        gbody.addView(label(R.string.appearance_color));
        int uniform = Prefs.uniformColor(this);
        addColorButtons(gbody, null, c -> uniform == c, c -> {
            Prefs.applyGlobalColor(this, c);
            rebuild();
        });
        container.addView(newCardView(gbody));

        // 四组件独立
        buildSolidComponent(R.string.comp_ball, Prefs.KEY_BALL_COLOR,
                () -> Prefs.getBallColorIndex(this), c -> Prefs.setBallColorIndex(this, c),
                R.string.appearance_ball_shadow, Prefs.KEY_BALL_SHADOW);
        buildSolidComponent(R.string.comp_menu, Prefs.KEY_MENU_COLOR,
                () -> Prefs.getMenuColorIndex(this), c -> Prefs.setMenuColorIndex(this, c),
                R.string.appearance_menu_shadow, Prefs.KEY_MENU_SHADOW);
        buildSolidComponent(R.string.comp_panel, Prefs.KEY_PANEL_COLOR,
                () -> Prefs.getPanelColorIndex(this), c -> Prefs.setPanelColorIndex(this, c),
                R.string.appearance_panel_shadow, Prefs.KEY_PANEL_SHADOW);
        buildSolidComponent(R.string.comp_recall, Prefs.KEY_RECALL_COLOR,
                () -> Prefs.getRecallColorIndex(this), c -> Prefs.setRecallColorIndex(this, c),
                R.string.appearance_recall_shadow, Prefs.KEY_RECALL_SHADOW);
        buildSolidComponent(R.string.comp_clip, Prefs.KEY_CLIP_COLOR,
                () -> Prefs.getClipColorIndex(this), c -> Prefs.setClipColorIndex(this, c),
                R.string.appearance_clip_shadow, Prefs.KEY_CLIP_SHADOW);
    }

    private interface IntGetter { int get(); }
    private interface IntSetter { void set(int v); }

    /** 颜色按钮布局：白/灰/黑一行等宽，「跟随系统」单独一行占满，避免四字被挤成竖排。 */
    private interface BoolGetter { boolean get(int c); }
    private interface ColorClick { void on(int c); }

    private void addColorButtons(LinearLayout body, String colorKey,
                                 BoolGetter selected, ColorClick click) {
        // 第一行：白 / 灰 / 黑
        LinearLayout row1 = buttonRow();
        for (int i = 0; i < 3; i++) {
            final int c = COLORS[i];
            MaterialButton b = button(COLOR_LABELS[i]);
            if (colorKey != null) b.setTag("c:" + colorKey + ":" + c);
            setToggleButtonState(b, selected.get(c));
            b.setOnClickListener(v -> click.on(c));
            row1.addView(b);
        }
        body.addView(row1);
        // 第二行：跟随系统（独占整行）
        LinearLayout row2 = buttonRow();
        final int follow = COLORS[3];
        MaterialButton fb = button(COLOR_LABELS[3]);
        if (colorKey != null) fb.setTag("c:" + colorKey + ":" + follow);
        setToggleButtonState(fb, selected.get(follow));
        fb.setOnClickListener(v -> click.on(follow));
        row2.addView(fb);
        body.addView(row2);
    }

    private void buildSolidComponent(int titleRes, String colorKey, IntGetter getter, IntSetter setter,
                                     int shadowLabelRes, String shadowKey) {
        LinearLayout body = newCard(titleRes, 0);
        body.addView(label(R.string.appearance_color));
        addColorButtons(body, colorKey, c -> getter.get() == c, c -> {
            setter.set(c);
            refreshSolidButtons();
        });
        addShadowSwitchRow(body, shadowLabelRes, shadowKey);
        container.addView(newCardView(body));
    }

    private void refreshSolidButtons() {
        traverse(container, (v, parts) -> {
            if (parts[0].equals("c")) {
                int cur;
                String key = parts[1];
                if (key.equals(Prefs.KEY_BALL_COLOR)) cur = Prefs.getBallColorIndex(this);
                else if (key.equals(Prefs.KEY_MENU_COLOR)) cur = Prefs.getMenuColorIndex(this);
                else if (key.equals(Prefs.KEY_PANEL_COLOR)) cur = Prefs.getPanelColorIndex(this);
                else if (key.equals(Prefs.KEY_CLIP_COLOR)) cur = Prefs.getClipColorIndex(this);
                else cur = Prefs.getRecallColorIndex(this);
                setToggleButtonState((MaterialButton) v, cur == Integer.parseInt(parts[2]));
            }
        });
    }

    // ================= 自定义背景页 =================

    private void buildImageTab() {
        buildImageComponent(R.string.comp_ball, "ball", true);
        buildImageComponent(R.string.comp_menu, "menu", true);
        buildImageComponent(R.string.comp_panel, "panel", true);
        buildImageComponent(R.string.comp_recall, "recall", false);
        buildImageComponent(R.string.comp_clip, "clip", true);
    }

    private void buildImageComponent(int titleRes, String id, boolean withMask) {
        LinearLayout body = newCard(titleRes, 0);

        String modeKey = modeKeyFor(id);
        String imgKey = imgKeyFor(id);
        boolean usingImage = Prefs.getMode(this, modeKey) == Prefs.MODE_IMAGE;

        LinearLayout row = buttonRow();
        MaterialButton pick = button(R.string.appearance_choose_image);
        pick.setOnClickListener(v -> {
            pickingFor = id;
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            startActivityForResult(intent, REQ_PICK);
        });
        row.addView(pick);

        MaterialButton clear = button(R.string.appearance_clear_image);
        clear.setEnabled(usingImage);
        clear.setAlpha(usingImage ? 1f : 0.4f);
        clear.setOnClickListener(v -> {
            Prefs.setImagePath(this, imgKey, null);
            Prefs.setMode(this, modeKey, Prefs.MODE_SOLID);
            ImageLoader.clearAll();
            rebuild();
        });
        row.addView(clear);
        body.addView(row);

        // 缩略图预览 + 当前状态
        String path = Prefs.getImagePath(this, imgKey);
        TextView status = new TextView(this);
        status.setText(usingImage && path != null
                ? R.string.appearance_has_image : R.string.appearance_no_image);
        status.setTextColor(getResources().getColor(R.color.text_secondary));
        status.setTextSize(13);
        status.setPadding(0, (int) dp(10), 0, 0);
        if (usingImage && path != null) {
            Bitmap bmp = ImageLoader.get(path);
            if (bmp != null) {
                ImageView thumb = new ImageView(this);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setImageBitmap(bmp);
                int h = (int) dp(90);
                thumb.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, h));
                body.addView(thumb);
            }
        }
        body.addView(status);

        // 遮罩：白/黑自选 + 深浅滑条（球/菜单/面板）
        if (withMask) {
            String maskKey = maskKeyFor(id);
            String maskColorKey = maskColorKeyFor(id);

            body.addView(label(R.string.appearance_mask_color));
            LinearLayout colorRow = buttonRow();
            final MaterialButton whiteBtn = button(R.string.mask_white);
            final MaterialButton blackBtn = button(R.string.mask_black);
            int curColor = Prefs.getMaskColor(this, maskColorKey);
            setToggleButtonState(whiteBtn, curColor == Prefs.MASK_WHITE);
            setToggleButtonState(blackBtn, curColor == Prefs.MASK_BLACK);
            whiteBtn.setOnClickListener(v -> {
                Prefs.setMaskColor(this, maskColorKey, Prefs.MASK_WHITE);
                setToggleButtonState(whiteBtn, true); setToggleButtonState(blackBtn, false);
            });
            blackBtn.setOnClickListener(v -> {
                Prefs.setMaskColor(this, maskColorKey, Prefs.MASK_BLACK);
                setToggleButtonState(blackBtn, true); setToggleButtonState(whiteBtn, false);
            });
            colorRow.addView(whiteBtn);
            colorRow.addView(blackBtn);
            body.addView(colorRow);

            body.addView(label(R.string.appearance_mask));
            com.google.android.material.slider.Slider slider =
                    new com.google.android.material.slider.Slider(this);
            slider.setValueFrom(0f);
            slider.setValueTo(70f);
            slider.setStepSize(1f);
            slider.setValue(Prefs.getMask(this, maskKey));
            slider.addOnChangeListener((s, v, fromUser) -> {
                if (fromUser) { Prefs.setMask(this, maskKey, Math.round(v)); refreshPreview(id); }
            });
            slider.addOnSliderTouchListener(new Slider.OnSliderTouchListener() {
                @Override public void onStartTrackingTouch(Slider s) { showPreview(id); }
                @Override public void onStopTrackingTouch(Slider s) { hidePreview(); }
            });
            body.addView(slider);
        }

        addShadowSwitchRow(body, shadowLabelForId(id), shadowKeyForId(id));
        container.addView(newCardView(body));
    }

    private String modeKeyFor(String id) {
        switch (id) {
            case "ball": return Prefs.KEY_MODE_BALL;
            case "menu": return Prefs.KEY_MODE_MENU;
            case "panel": return Prefs.KEY_MODE_PANEL;
            case "clip": return Prefs.KEY_MODE_CLIP;
            default: return Prefs.KEY_MODE_RECALL;
        }
    }
    private String imgKeyFor(String id) {
        switch (id) {
            case "ball": return Prefs.KEY_IMG_BALL;
            case "menu": return Prefs.KEY_IMG_MENU;
            case "panel": return Prefs.KEY_IMG_PANEL;
            case "clip": return Prefs.KEY_IMG_CLIP;
            default: return Prefs.KEY_IMG_RECALL;
        }
    }
    private String maskKeyFor(String id) {
        if (id.equals("ball")) return Prefs.KEY_MASK_BALL;
        if (id.equals("menu")) return Prefs.KEY_MASK_MENU;
        if (id.equals("clip")) return Prefs.KEY_MASK_CLIP;
        return Prefs.KEY_MASK_PANEL;
    }
    private void showPreview(String kind) {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_SHOW);
        i.putExtra(FloatBallService.EXTRA_PREVIEW_KIND, kind);
        ContextCompat.startForegroundService(this, i);
    }
    private void hidePreview() {
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_HIDE);
        ContextCompat.startForegroundService(this, i);
    }
    private void refreshPreview(String kind) {
        if (!Prefs.isEnabled(this)) return;
        Intent i = new Intent(this, FloatBallService.class);
        i.setAction(FloatBallService.ACTION_PREVIEW_REFRESH);
        i.putExtra(FloatBallService.EXTRA_PREVIEW_KIND, kind);
        ContextCompat.startForegroundService(this, i);
    }

    private String maskColorKeyFor(String id) {
        if (id.equals("ball")) return Prefs.KEY_MASK_COLOR_BALL;
        if (id.equals("menu")) return Prefs.KEY_MASK_COLOR_MENU;
        if (id.equals("clip")) return Prefs.KEY_MASK_COLOR_CLIP;
        return Prefs.KEY_MASK_COLOR_PANEL;
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK && res == RESULT_OK && data != null && pickingFor != null) {
            Uri uri = data.getData();
            if (uri == null) return;
            String saved = copyImageToPrivate(uri);
            if (saved != null) {
                Prefs.setImagePath(this, imgKeyFor(pickingFor), saved);
                Prefs.setMode(this, modeKeyFor(pickingFor), Prefs.MODE_IMAGE);
                ImageLoader.clear(saved);
                Toast.makeText(this, "已应用背景图", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "图片保存失败", Toast.LENGTH_SHORT).show();
            }
            pickingFor = null;
            rebuild();
        }
    }

    /** 把相册选的图复制到应用私有 files 目录，返回绝对路径。 */
    private String copyImageToPrivate(Uri uri) {
        try {
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) return null;
            File dir = new File(getFilesDir(), "appearance");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "bg_" + UUID.randomUUID().toString().replace("-", "") + ".png");
            FileOutputStream fos = new FileOutputStream(out);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
            fos.flush();
            fos.close();
            in.close();
            return out.getAbsolutePath();
        } catch (Throwable t) {
            Toast.makeText(this, "读取失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
            return null;
        }
    }

    // ================= 视图构造 helpers =================

    private void traverse(View v, TagHandler handler) {
        if (v instanceof View && v.getTag() instanceof String) {
            String[] p = ((String) v.getTag()).split(":");
            handler.handle(v, p);
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) traverse(g.getChildAt(i), handler);
        }
    }
    private interface TagHandler { void handle(View v, String[] parts); }

    private LinearLayout newCard(int titleRes, int subtitleRes) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding((int) dp(16), (int) dp(16), (int) dp(16), (int) dp(16));
        TextView title = new TextView(this);
        title.setText(titleRes);
        title.setTextColor(getResources().getColor(R.color.text_primary));
        title.setTextSize(17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        body.addView(title);
        if (subtitleRes != 0) {
            TextView sub = new TextView(this);
            sub.setText(subtitleRes);
            sub.setTextColor(getResources().getColor(R.color.text_secondary));
            sub.setTextSize(13);
            body.addView(sub);
        }
        return body;
    }

    private View newCardView(LinearLayout body) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getResources().getColor(R.color.card_bg));
        card.setRadius(dp(18));
        card.setCardElevation(0);
        card.setStrokeWidth(1);
        card.setStrokeColor(getResources().getColor(R.color.card_stroke));
        card.addView(body);
        // 均匀淡阴影容器：padding 10dp 给光晕留空间，负 margin 抵消保持原宽原间距
        top.saymzx.floatnavball.view.SoftShadowFrameLayout wrap =
                new top.saymzx.floatnavball.view.SoftShadowFrameLayout(this);
        wrap.setPadding((int) dp(10), (int) dp(10), (int) dp(10), (int) dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        // 间距保持原 14dp：padB+mB+mT+padT = 10+4-10+10 = 14；首卡对齐：marginT -10
        lp.setMargins(-(int) dp(10), -(int) dp(10), -(int) dp(10), (int) dp(4));
        wrap.setLayoutParams(lp);
        wrap.addView(card, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private TextView label(int textRes) {
        TextView tv = new TextView(this);
        tv.setText(textRes);
        tv.setTextColor(getResources().getColor(R.color.text_secondary));
        tv.setTextSize(14);
        tv.setPadding(0, (int) dp(14), 0, (int) dp(2));
        return tv;
    }

    private LinearLayout buttonRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) dp(6);
        row.setLayoutParams(lp);
        return row;
    }

    private MaterialButton button(int labelRes) {
        return button(labelRes, 1f);
    }

    /** weight 默认为 1；「跟随系统」四个字需要更宽，传更大的 weight 避免竖排。 */
    private MaterialButton button(int labelRes, float weight) {
        MaterialButton b = new MaterialButton(this);
        b.setText(labelRes);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(0, 0, (int) dp(6), 0);
        b.setLayoutParams(lp);
        b.setMinimumWidth(0);
        return b;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
