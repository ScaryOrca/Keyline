package com.keyline.ime;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.keyline.R;
import com.keyline.engine.Decoder;
import com.keyline.engine.Layout;

import java.text.NumberFormat;
import java.util.function.Consumer;

/**
 * The launcher screen, in the keyboard's own look: setup (turn it on, switch to
 * it) until done, a field to try it, the settings, what it has learned, the
 * main gestures, and credits. Light or dark with the phone.
 */
public final class SetupActivity extends Activity {
    /** The keyboard's colours, for light or dark. */
    private int bg, surface, field, bar, text, dim, accent, accentText, letters, line, danger;
    private Typeface regular, semibold, bold;
    private float density;

    private FrameLayout setupSlot;
    private TextView[] stats;
    private TextView gesturesAll, gesturesToggle;
    private TileView stripTile, compactTile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (dark) {
            bg = 0xFF0E0F0F; surface = 0xFF1B1C1B; field = 0xFF2E302F; bar = 0xFF323232;
            text = 0xFFECEEED; dim = 0xFF9C9E9D; accent = 0xFF7FD4E6; accentText = 0xFF0F1110;
            letters = 0xFFCFEAF0; line = 0xFF2A2C2B; danger = 0xFFF2A39B;
        } else {
            bg = 0xFFEDF0F5; surface = 0xFFFFFFFF; field = 0xFFFFFFFF; bar = 0xFFDDE2EA;
            text = 0xFF1A1C20; dim = 0xFF5D6370; accent = 0xFF3466D0; accentText = 0xFFFFFFFF;
            letters = 0xFF1A1C20; line = 0xFFDDE2EA; danger = 0xFFB3261E;
        }
        regular = KeylineView.font(this, 400, "sans-serif");
        semibold = KeylineView.font(this, 600, "sans-serif-medium");
        bold = KeylineView.font(this, 700, "sans-serif-medium");
        styleWindow(dark);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // The name, and the strip as someone types "keyline" on it.
        LinearLayout hero = vertical();
        hero.setPadding(dp(22), dp(28), dp(22), dp(22));
        hero.addView(label(getString(R.string.app_name), 40, bold, text));
        TextView tag = label(getString(R.string.setup_tagline), 16, regular, dim);
        hero.addView(tag);
        col.addView(hero);
        col.addView(new StripView(this), new LinearLayout.LayoutParams(-1, dp(84)));
        col.addView(space(18));

        setupSlot = new FrameLayout(this);
        col.addView(setupSlot, inset());

        EditText tryIt = new EditText(this);
        tryIt.setHint(R.string.setup_try);
        tryIt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        tryIt.setMinLines(3);
        tryIt.setGravity(Gravity.TOP);
        tryIt.setBackground(new ColorDrawable(field));
        tryIt.setPadding(dp(16), dp(14), dp(16), dp(14));
        tryIt.setTextColor(text);
        tryIt.setHintTextColor(dim);
        tryIt.setTypeface(regular);
        tryIt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams tp = inset();
        tp.topMargin = dp(14);
        col.addView(tryIt, tp);

        // Keyboard: the strip or compact, as pictures; then its switches.
        col.addView(header(R.string.setup_section_keyboard));
        LinearLayout tiles = new LinearLayout(this);
        stripTile = new TileView(this, false);
        compactTile = new TileView(this, true);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -2, 1);
        left.rightMargin = dp(5);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0, -2, 1);
        right.leftMargin = dp(5);
        tiles.addView(tile(stripTile, R.string.setup_strip, R.string.setup_strip_sub), left);
        tiles.addView(tile(compactTile, R.string.setup_compact, R.string.setup_compact_sub), right);
        LinearLayout.LayoutParams tilesP = inset();
        tilesP.bottomMargin = dp(10);
        col.addView(tiles, tilesP);
        LinearLayout keyboard = group();
        keyboard.addView(toggle(R.string.setup_number_row, R.string.setup_number_row_sub,
                Prefs.numberRow(this), on -> Prefs.setNumberRow(this, on)));
        keyboard.addView(toggle(R.string.setup_hide_comma, R.string.setup_hide_comma_sub,
                Prefs.hideComma(this), on -> Prefs.setHideComma(this, on)));
        col.addView(keyboard, inset());

        col.addView(header(R.string.setup_section_typing));
        LinearLayout typing = group();
        typing.addView(toggle(R.string.setup_autocorrect, R.string.setup_autocorrect_sub,
                Prefs.autocorrect(this), on -> Prefs.setAutocorrect(this, on)));
        typing.addView(toggle(R.string.setup_enter_gesture, R.string.setup_enter_gesture_sub,
                Prefs.enterGesture(this), on -> Prefs.setEnterGesture(this, on)));
        typing.addView(toggle(R.string.setup_swipe_guide, R.string.setup_swipe_guide_sub,
                Prefs.swipeGuide(this), on -> Prefs.setSwipeGuide(this, on)));
        col.addView(typing, inset());

        // What it has learned, as three numbers, and the way to forget it.
        col.addView(header(R.string.setup_section_learned));
        LinearLayout statRow = new LinearLayout(this);
        int[] statLabels = {R.string.setup_stat_words, R.string.setup_stat_taps, R.string.setup_stat_spread};
        stats = new TextView[3];
        for (int i = 0; i < 3; i++) {
            LinearLayout s = vertical();
            s.setBackground(new ColorDrawable(surface));
            s.setPadding(dp(12), dp(14), dp(12), dp(14));
            stats[i] = label("–", 24, bold, text);
            s.addView(stats[i]);
            s.addView(label(getString(statLabels[i]), 12, regular, dim));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, -1, 1);
            if (i > 0) sp.leftMargin = dp(10);
            statRow.addView(s, sp);
        }
        col.addView(statRow, inset());
        TextView forget = label(getString(R.string.setup_reset), 15, semibold, danger);
        forget.setGravity(Gravity.CENTER);
        forget.setPadding(0, dp(13), 0, dp(13));
        forget.setBackground(outline(line));
        forget.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage(R.string.setup_reset_confirm)
                .setPositiveButton(R.string.setup_reset, (d, w) -> {
                    Engine.get(this).resetLearning();
                    Engine.get(this).whenReady(this::showStats);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show());
        LinearLayout.LayoutParams fp = inset();
        fp.topMargin = dp(10);
        col.addView(forget, fp);

        // The main gestures, with the full list a tap away.
        col.addView(header(R.string.setup_section_how));
        LinearLayout how = group();
        how.addView(gesture(GestureIcon.TAP, R.string.setup_how_tap, R.string.setup_how_tap_sub));
        how.addView(gesture(GestureIcon.SPACE, R.string.setup_how_space, R.string.setup_how_space_sub));
        how.addView(gesture(GestureIcon.HOLD, R.string.setup_how_hold, R.string.setup_how_hold_sub));
        how.addView(gesture(GestureIcon.LEFT, R.string.setup_how_swipe, R.string.setup_how_swipe_sub));
        gesturesAll = label(getString(R.string.setup_gestures), 14, regular, text);
        gesturesAll.setLineSpacing(dp(3), 1f);
        gesturesAll.setPadding(dp(16), dp(14), dp(16), dp(4));
        gesturesAll.setVisibility(View.GONE);
        how.addView(gesturesAll);
        gesturesToggle = label(getString(R.string.setup_all_gestures), 14, semibold, accent);
        gesturesToggle.setPadding(dp(16), dp(14), dp(16), dp(14));
        gesturesToggle.setOnClickListener(v -> {
            boolean open = gesturesAll.getVisibility() != View.VISIBLE;
            gesturesAll.setVisibility(open ? View.VISIBLE : View.GONE);
            gesturesToggle.setText(open ? R.string.setup_fewer_gestures : R.string.setup_all_gestures);
        });
        how.addView(gesturesToggle);
        col.addView(how, inset());

        // Which build is installed, to tell an old install from a new one; and credits.
        StringBuilder about = new StringBuilder();
        try {
            long built = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
            about.append(getString(R.string.setup_installed,
                    java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(built)))).append('\n');
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
            // Our own package is always there.
        }
        about.append(getString(R.string.setup_credits));
        TextView aboutView = label(about.toString(), 12, regular, dim);
        aboutView.setLineSpacing(dp(2), 1f);
        aboutView.setPadding(dp(22), dp(24), dp(22), dp(28));
        col.addView(aboutView);

        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.addView(col);
        // Edge to edge: the page scrolls out of sight below the status bar, which stays
        // the plain background, but runs on under the navigation bar.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bg);
        root.addView(scroll);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(0, insets.getSystemWindowInsetTop(), 0, 0);
            scroll.setPadding(0, 0, 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
    }

    /** The bars the screen's colour, their icons dark on light. */
    @SuppressWarnings("deprecation")
    private void styleWindow(boolean dark) {
        getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            getWindow().setStatusBarColor(bg);
            getWindow().setNavigationBarColor(bg);
        }
        if (dark) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(light, light);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                    | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        showSetup();
        boolean compact = Prefs.compact(this);
        stripTile.setChosen(!compact);
        compactTile.setChosen(compact);
        Engine.get(this).whenReady(this::showStats);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // Back from the keyboard picker (a dialog, so no onResume).
        if (hasFocus) {
            showSetup();
            Engine.get(this).whenReady(this::showStats);
        }
    }

    /** Setup's two steps, ticked as they're done; once both are, one line saying so. */
    private void showSetup() {
        setupSlot.removeAllViews();
        boolean enabled = isEnabled(), current = enabled && isCurrent();
        if (current) {
            LinearLayout r = row();
            View dot = new View(this);
            dot.setBackground(new ColorDrawable(accent));
            LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(dp(10), dp(10));
            dp.rightMargin = dp(14);
            r.addView(dot, dp);
            r.addView(titled(R.string.setup_ready, R.string.setup_ready_sub), new LinearLayout.LayoutParams(0, -2, 1));
            TextView sw = label(getString(R.string.setup_switch_action), 14, semibold, accent);
            sw.setPadding(dp(12), dp(8), 0, dp(8));
            sw.setOnClickListener(v -> showPicker());
            r.addView(sw);
            setupSlot.addView(r);
            return;
        }
        LinearLayout steps = group();
        steps.addView(step(1, enabled, R.string.setup_enable_title, R.string.setup_enable_sub,
                enabled ? 0 : R.string.setup_enable_action,
                v -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))));
        steps.addView(step(2, false, R.string.setup_switch_title, R.string.setup_switch_sub,
                enabled ? R.string.setup_switch_action : 0, v -> showPicker()));
        setupSlot.addView(steps);
    }

    private View step(int n, boolean done, int title, int sub, int action, View.OnClickListener onClick) {
        LinearLayout r = row();
        TextView num = label(done ? "✓" : String.valueOf(n), 14, bold, done ? accentText : dim);
        num.setGravity(Gravity.CENTER);
        num.setBackground(done ? new ColorDrawable(accent) : outline(dim));
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(28), dp(28));
        np.rightMargin = dp(14);
        r.addView(num, np);
        r.addView(titled(title, sub), new LinearLayout.LayoutParams(0, -2, 1));
        if (action != 0) {
            TextView b = label(getString(action), 14, bold, accentText);
            b.setBackground(new ColorDrawable(accent));
            b.setPadding(dp(14), dp(9), dp(14), dp(9));
            b.setOnClickListener(onClick);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.leftMargin = dp(10);
            r.addView(b, bp);
        }
        return r;
    }

    private void showPicker() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.showInputMethodPicker();
    }

    private void showStats() {
        Decoder d = Engine.get(this).decoder();
        if (d == null) return;
        NumberFormat n = NumberFormat.getIntegerInstance();
        stats[0].setText(n.format(d.languageModel().size()));
        stats[1].setText(n.format(d.touchModel().observations()));
        stats[2].setText(String.format(java.util.Locale.getDefault(), "%.2f", d.touchModel().sigma()));
    }

    private boolean isEnabled() {
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        for (InputMethodInfo info : imm.getEnabledInputMethodList()) {
            if (info.getPackageName().equals(getPackageName())) return true;
        }
        return false;
    }

    /** Whether Keyline is the keyboard in use. */
    private boolean isCurrent() {
        String id = Settings.Secure.getString(getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        return id != null && id.startsWith(getPackageName() + "/");
    }

    // ---------------------------------------------------------------- pieces

    private int dp(float v) {
        return Math.round(v * density);
    }

    private TextView label(String s, float sp, Typeface face, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(face);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout vertical() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private View space(int heightDp) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(heightDp)));
        return v;
    }

    /** Full width, less the 16dp margin at each side. */
    private LinearLayout.LayoutParams inset() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.leftMargin = p.rightMargin = dp(16);
        return p;
    }

    private GradientDrawable outline(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setStroke(Math.max(1, dp(1.5f)), color);
        return g;
    }

    private TextView header(int s) {
        TextView t = label(getString(s).toUpperCase(java.util.Locale.getDefault()), 12, bold, accent);
        t.setLetterSpacing(0.12f);
        t.setPadding(dp(22), dp(28), dp(22), dp(10));
        return t;
    }

    /** A block of rows on the surface colour, a hairline between each. */
    private LinearLayout group() {
        LinearLayout g = vertical();
        g.setBackground(new ColorDrawable(surface));
        GradientDrawable divider = new GradientDrawable();
        divider.setColor(line);
        divider.setSize(1, Math.max(1, dp(1)));
        g.setDividerDrawable(divider);
        g.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        return g;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(14), dp(16), dp(14));
        r.setBackground(new ColorDrawable(surface));
        r.setMinimumHeight(dp(56));
        return r;
    }

    private LinearLayout titled(int title, int sub) {
        LinearLayout t = vertical();
        t.addView(label(getString(title), 16, semibold, text));
        TextView s = label(getString(sub), 13, regular, dim);
        s.setPadding(0, dp(3), 0, 0);
        s.setLineSpacing(dp(1), 1f);
        t.addView(s);
        return t;
    }

    /** A setting: its name and what it does, and a square switch; the whole row toggles it. */
    private View toggle(int title, int sub, boolean on, Consumer<Boolean> set) {
        LinearLayout r = row();
        r.addView(titled(title, sub), new LinearLayout.LayoutParams(0, -2, 1));
        SquareSwitch sw = new SquareSwitch(this, on);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(44), dp(24));
        sp.leftMargin = dp(14);
        r.addView(sw, sp);
        r.setOnClickListener(v -> {
            sw.setOn(!sw.on);
            set.accept(sw.on);
        });
        r.setContentDescription(getString(title));
        return r;
    }

    private View tile(TileView picture, int name, int sub) {
        LinearLayout t = vertical();
        t.setPadding(dp(12), dp(12), dp(12), dp(12));
        t.addView(picture, new LinearLayout.LayoutParams(-1, dp(74)));
        TextView n = label(getString(name), 15, semibold, text);
        n.setPadding(0, dp(10), 0, dp(2));
        t.addView(n);
        t.addView(label(getString(sub), 12, regular, dim));
        picture.frame = t;
        t.setOnClickListener(v -> {
            boolean compact = picture.compact;
            Prefs.setCompact(this, compact);
            stripTile.setChosen(!compact);
            compactTile.setChosen(compact);
        });
        return t;
    }

    private View gesture(int icon, int title, int sub) {
        LinearLayout r = row();
        r.setGravity(Gravity.TOP);
        r.setPadding(dp(16), dp(13), dp(16), dp(13));
        GestureIcon g = new GestureIcon(this, icon);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(34), dp(34));
        gp.rightMargin = dp(14);
        r.addView(g, gp);
        r.addView(titled(title, sub), new LinearLayout.LayoutParams(0, -2, 1));
        return r;
    }

    // ---------------------------------------------------------- drawn views

    /** A square switch: an outlined track and thumb when off; filled in the accent when on. */
    private final class SquareSwitch extends View {
        boolean on;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        SquareSwitch(Context c, boolean on) {
            super(c);
            this.on = on;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setOn(boolean v) {
            on = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), s = dp(2), pad = dp(3) + s;
            float t = h - 2 * pad;
            if (on) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(accent);
                c.drawRect(0, 0, w, h, p);
                p.setColor(accentText);
                c.drawRect(w - pad - t, pad, w - pad, pad + t, p);
            } else {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(s);
                p.setColor(dim);
                c.drawRect(s / 2, s / 2, w - s / 2, h - s / 2, p);
                p.setStyle(Paint.Style.FILL);
                c.drawRect(pad, pad, pad + t, pad + t, p);
            }
        }
    }

    /** A small picture of the strip keyboard, or compact (no bottom row). */
    private final class TileView extends View {
        final boolean compact;
        View frame;
        private boolean chosen;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        TileView(Context c, boolean compact) {
            super(c);
            this.compact = compact;
        }

        void setChosen(boolean v) {
            chosen = v;
            if (frame != null) {
                GradientDrawable g = new GradientDrawable();
                g.setColor(surface);
                g.setStroke(dp(2), v ? accent : surface);
                frame.setBackground(g);
                frame.setSelected(v);
            }
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(bg);
            c.drawRect(0, 0, w, h, p);
            p.setColor(bar);
            c.drawRect(0, 0, w, dp(14), p);
            float bottom = compact ? h : h - dp(16);
            // The letters, as a dotted line.
            p.setColor(letters);
            p.setAlpha(140);
            float y = (dp(14) + bottom) / 2f;
            for (float x = w * 0.08f; x < w * 0.92f; x += dp(7)) c.drawRect(x, y - dp(1), x + dp(3), y + dp(1), p);
            p.setAlpha(255);
            if (compact) return;
            float[] weights = {1, 1, 4, 1, 1};
            float total = 8, gap = dp(2), left = gap, unit = (w - gap) / total;
            for (int i = 0; i < weights.length; i++) {
                p.setColor(i == weights.length - 1 ? accent : field);
                float r = left + weights[i] * unit;
                c.drawRect(left, h - dp(16) + gap, r - gap, h - gap, p);
                left = r;
            }
        }
    }

    /** The strip, staggered and coloured as on the keyboard, with taps spelling "keyline". */
    private final class StripView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String[] marks = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0", ".", ",", "?",
                "!", "'", "\"", ":", ";", "@", "#", "&", "(", ")", "-", "/", "★"};

        StripView(Context c) {
            super(c);
            p.setTextAlign(Paint.Align.CENTER);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private float x(float keys) {
            float m = dp(10);
            return m + keys / Layout.WIDTH * (getWidth() - 2 * m);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            p.setColor(KeylineView.blend(bg, text, 0.04f));
            c.drawRect(0, 0, w, h, p);
            p.setColor(line);
            c.drawRect(0, 0, w, dp(1), p);
            c.drawRect(0, h - dp(1), w, h, p);

            p.setTypeface(regular);
            p.setTextSize(11 * getResources().getDisplayMetrics().scaledDensity);
            p.setColor(KeylineView.blend(bg, dim, 0.75f));
            Paint.FontMetrics fm = p.getFontMetrics();
            float markY = dp(17);
            for (int rank = 0; rank < Layout.LETTERS; rank++) {
                c.drawText(marks[rank], x(Layout.x(Layout.atRank(rank))), markY - (fm.ascent + fm.descent) / 2, p);
            }
            p.setTextSize(19 * getResources().getDisplayMetrics().scaledDensity);
            fm = p.getFontMetrics();
            float mid = dp(46), step = dp(6.5f);
            int[] rowCol = {letters, KeylineView.blend(letters, accent, 0.35f), KeylineView.blend(letters, accent, 0.7f)};
            for (int l = 0; l < Layout.LETTERS; l++) {
                int row = Layout.row(l);
                p.setColor(rowCol[row]);
                float ly = mid + (row - 1) * step;
                c.drawText(String.valueOf((char) ('a' + l)), x(Layout.x(l)), ly - (fm.ascent + fm.descent) / 2, p);
            }
            // Each tap a little off its letter, as real taps are, fading in toward the last.
            String word = "keyline";
            float[] miss = {0.13f, -0.09f, 0.15f, -0.11f, 0.08f, -0.17f, 0.11f};
            p.setColor(accent);
            for (int i = 0; i < word.length(); i++) {
                p.setAlpha(90 + 165 * (i + 1) / word.length());
                float kx = Layout.x(word.charAt(i) - 'a') + miss[i];
                c.drawCircle(x(kx), h - dp(8), dp(3.5f), p);
            }
            p.setAlpha(255);
        }
    }

    /** The gestures' line icons, in the accent. */
    private final class GestureIcon extends View {
        static final int TAP = 0, SPACE = 1, HOLD = 2, LEFT = 3;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        GestureIcon(Context c, int kind) {
            super(c);
            this.kind = kind;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas c) {
            float u = getWidth() / 34f;
            p.setColor(accent);
            p.setStrokeWidth(1.8f * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            path.reset();
            switch (kind) {
                case TAP:
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(17 * u, 17 * u, 4 * u, p);
                    p.setStyle(Paint.Style.STROKE);
                    p.setAlpha(115);
                    c.drawCircle(17 * u, 17 * u, 10 * u, p);
                    p.setAlpha(255);
                    return;
                case SPACE:
                    path.moveTo(6 * u, 14 * u);
                    path.lineTo(6 * u, 20 * u);
                    path.lineTo(28 * u, 20 * u);
                    path.lineTo(28 * u, 14 * u);
                    break;
                case HOLD:
                    p.setStyle(Paint.Style.FILL);
                    c.drawCircle(11 * u, 17 * u, 4 * u, p);
                    path.moveTo(17 * u, 17 * u);
                    path.lineTo(28 * u, 17 * u);
                    path.moveTo(24 * u, 13 * u);
                    path.lineTo(28 * u, 17 * u);
                    path.lineTo(24 * u, 21 * u);
                    break;
                default:
                    path.moveTo(27 * u, 17 * u);
                    path.lineTo(7 * u, 17 * u);
                    path.moveTo(12 * u, 12 * u);
                    path.lineTo(7 * u, 17 * u);
                    path.lineTo(12 * u, 22 * u);
                    break;
            }
            p.setStyle(Paint.Style.STROKE);
            c.drawPath(path, p);
        }
    }
}
