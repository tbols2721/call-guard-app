package dev.joseph.callguard;

import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

final class Ui {
    final OwnerActivity a;
    private static final int INK = 0xFF10272D;
    private static final int MUTED = 0xFF52676D;
    private static final int ACCENT = 0xFF136459;
    private static final int PAPER = 0xFFF5F8F8;
    private static final int LINE = 0xFFD6E2E1;

    Ui(OwnerActivity a) {
        this.a = a;
    }

    int dp(int value) {
        return Math.round(value * a.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    LinearLayout card(LinearLayout parent) {
        LinearLayout box = column();
        android.graphics.drawable.GradientDrawable shape =
                new android.graphics.drawable.GradientDrawable();
        shape.setColor(0xFFFFFFFF);
        shape.setCornerRadius(dp(14));
        shape.setStroke(dp(1), LINE);
        box.setBackground(shape);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(4), 0, dp(10));
        parent.addView(box, params);
        return box;
    }

    LinearLayout actions(LinearLayout parent) {
        LinearLayout row = new LinearLayout(a);
        boolean narrow = a.getResources().getConfiguration().screenWidthDp < 360
                || a.getResources().getConfiguration().fontScale >= 1.3f;
        row.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        parent.addView(row);
        return row;
    }

    void action(LinearLayout row, String label, Runnable click) {
        Button b = button(row, label, click);
        LinearLayout.LayoutParams params = row.getOrientation() == LinearLayout.VERTICAL
                ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(4));
        b.setLayoutParams(params);
    }

    LinearLayout page() {
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(PAPER);
        LinearLayout box = column();
        scroll.addView(box);
        a.setContentView(scroll);
        scroll.setOnApplyWindowInsetsListener(
                (v, w) -> {
                    if (android.os.Build.VERSION.SDK_INT >= 30) {
                        android.graphics.Insets in =
                                w.getInsets(
                                        android.view.WindowInsets.Type.systemBars()
                                                | android.view.WindowInsets.Type.ime());
                        v.setPadding(in.left, in.top, in.right, in.bottom);
                    }
                    return w;
                });
        return box;
    }

    void header(LinearLayout box, String title, Runnable lock) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        boolean narrow = a.getResources().getConfiguration().screenWidthDp < 360
                || a.getResources().getConfiguration().fontScale >= 1.3f;
        row.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        box.addView(row);
        TextView heading = text(row, title, 24);
        heading.setAccessibilityHeading(true);
        heading.setLayoutParams(narrow ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(0, -2, 1));
        if (a.isStandardMode() && "Call Guard".equals(title)) {
            TextView mode = text(row, "Ordinary mode", 13);
            mode.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        } else {
            Button lockButton = button(row, a.isStandardMode() ? "Close private views" : "Lock now", lock);
            lockButton.setLayoutParams(new LinearLayout.LayoutParams(narrow ? -1 : -2, -2));
        }
    }

    TextView text(LinearLayout box, String label, int size) {
        TextView v = new TextView(a);
        v.setText(label);
        v.setTextSize(size);
        v.setTextColor(size >= 16 ? INK : MUTED);
        if (size >= 19) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setPadding(0, dp(5), 0, dp(4));
        box.addView(v);
        return v;
    }

    Button button(LinearLayout box, String label, Runnable click) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextColor(buttonText(INK));
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(15);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        b.setBackground(buttonBackground(0xFFE8EFEE));
        b.setMinHeight(dp(48));
        b.setMinWidth(dp(48));
        b.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(4), 0, dp(4));
        box.addView(b, p);
        return b;
    }

    Button primary(LinearLayout box, String label, Runnable click) {
        Button b = button(box, label, click);
        b.setTextColor(buttonText(0xFFFFFFFF));
        b.setBackground(buttonBackground(ACCENT));
        return b;
    }

    private ColorStateList buttonText(int enabled) {
        return new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {MUTED, enabled});
    }

    private GradientDrawable buttonShape(int fill) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(12));
        return shape;
    }

    private RippleDrawable buttonBackground(int fill) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[] {-android.R.attr.state_enabled}, buttonShape(0xFFE6E9E9));
        states.addState(new int[] {}, buttonShape(fill));
        return new RippleDrawable(ColorStateList.valueOf(0x2210272D), states, null);
    }

    void section(LinearLayout box, String title) {
        TextView heading = text(box, title, 20);
        heading.setPadding(0, dp(16), 0, dp(6));
        heading.setAccessibilityHeading(true);
    }

    Switch toggle(LinearLayout box, String label, boolean state) {
        Switch s = new Switch(a);
        s.setText(label);
        s.setTextColor(INK);
        s.setSwitchPadding(dp(10));
        s.setChecked(state);
        s.setMinHeight(dp(48));
        box.addView(s);
        return s;
    }

    EditText field(LinearLayout box, String label, int type) {
        TextView title = text(box, label, 14);
        EditText e = new EditText(a);
        e.setId(View.generateViewId());
        title.setLabelFor(e.getId());
        e.setInputType(type);
        e.setHint(label);
        e.setTextColor(INK);
        e.setHintTextColor(MUTED);
        e.setMinHeight(dp(48));
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        a.trackTyping(e);
        box.addView(e);
        return e;
    }

    void note(String s) {
        Toast.makeText(a, s, Toast.LENGTH_LONG).show();
    }
}
