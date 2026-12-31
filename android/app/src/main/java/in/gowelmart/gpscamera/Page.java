package in.gowelmart.gpscamera;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A full page with a heading, a line of text, one button and, if wanted, one or two more. */
final class Page {
    final LinearLayout view;
    final TextView text;
    final Button go, more, other;

    Page(Context c, String head, String say, String press, Runnable run) {
        int p = Math.round(24 * c.getResources().getDisplayMetrics().density);
        view = new LinearLayout(c);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setGravity(Gravity.CENTER);
        view.setPadding(p, p, p, p);
        view.setBackgroundColor(c.getColor(R.color.bg));
        view.setClickable(true);      // nothing below it can be pressed
        TextView h = new TextView(c);
        h.setText(head);
        h.setTextSize(22);
        h.setTextColor(c.getColor(R.color.ink));
        h.setGravity(Gravity.CENTER);
        text = new TextView(c);
        text.setText(say);
        text.setTextSize(16);
        text.setTextColor(c.getColor(R.color.mut));
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, p / 2, 0, p);
        go = button(c, press, 0xff0f766e, run);
        more = button(c, "", c.getColor(R.color.second), null);
        more.setVisibility(View.GONE);
        other = button(c, "", c.getColor(R.color.second), null);
        other.setVisibility(View.GONE);
        view.addView(h);
        view.addView(text);
        add(go, p);
        add(more, p);
        add(other, p);
    }

    private void add(Button b, int p) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, p * 2 + p / 4);
        l.bottomMargin = p / 2;
        view.addView(b, l);
    }

    static Button button(Context c, String t, int color, Runnable run) {
        Button b = new Button(c);
        b.setText(t);
        b.setTextSize(17);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(color));
        if (run != null) b.setOnClickListener(v -> run.run());
        return b;
    }

    void second(String t, Runnable run) { show(other, t, run); }

    void more(String t, Runnable run) { show(more, t, run); }

    private static void show(Button b, String t, Runnable run) {
        b.setText(t);
        b.setOnClickListener(v -> run.run());
        b.setVisibility(View.VISIBLE);
    }
}
