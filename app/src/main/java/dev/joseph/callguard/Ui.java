package dev.joseph.callguard;

import android.graphics.Typeface;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

final class Ui {
    final OwnerActivity a;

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
        shape.setStroke(dp(1), 0xFFD7DFE7);
        box.setBackground(shape);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, dp(4), 0, dp(10));
        parent.addView(box, params);
        return box;
    }

    LinearLayout actions(LinearLayout parent) {
        LinearLayout row = new LinearLayout(a);
        parent.addView(row);
        return row;
    }

    void action(LinearLayout row, String label, Runnable click) {
        Button b = button(row, label, click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginEnd(dp(4));
        b.setLayoutParams(params);
    }

    LinearLayout page() {
        ScrollView scroll = new ScrollView(a);
        scroll.setFillViewport(true);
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
        box.addView(row);
        TextView heading = text(row, title, 24);
        heading.setAccessibilityHeading(true);
        heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        button(row, "Lock now", lock);
    }

    TextView text(LinearLayout box, String label, int size) {
        TextView v = new TextView(a);
        v.setText(label);
        v.setTextSize(size);
        if (size >= 19) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        v.setPadding(0, dp(5), 0, dp(4));
        box.addView(v);
        return v;
    }

    Button button(LinearLayout box, String label, Runnable click) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setText(label);
        b.setMinHeight(dp(48));
        b.setOnClickListener(v -> click.run());
        box.addView(b);
        return b;
    }

    Switch toggle(LinearLayout box, String label, boolean state) {
        Switch s = new Switch(a);
        s.setText(label);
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
