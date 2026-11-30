package com.transiva.app;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Visual components shared by home offers and the activity feed. */
final class MerchantOrderCardUi {
    static final int PRIMARY = 0xff075cbe;
    static final int PEARL = 0xfff7faff;
    private final MerchantBaseActivity host;
    private final MerchantPremiumUi ui;

    MerchantOrderCardUi(MerchantBaseActivity host) {
        this.host = host;
        ui = new MerchantPremiumUi(host);
    }

    LinearLayout card(boolean focused) {
        LinearLayout card = column();
        card.setPadding(host.dp(12), host.dp(11), host.dp(12), host.dp(10));
        card.setBackground(host.stroke(Color.WHITE, focused ? ui.accent() : ui.divider(), host.dp(16)));
        card.setElevation(host.dp(1));
        return card;
    }

    void header(LinearLayout card, String title, String branch, String customer,
                String visibleId, String fullId, boolean pending) {
        TextView heading = label(title, 20, host.NAVY, true);
        if (pending) {
            GradientDrawable dot = host.round(PRIMARY, host.dp(6));
            dot.setBounds(0, 0, host.dp(9), host.dp(9));
            heading.setCompoundDrawablesRelative(dot, null, null, null);
            heading.setCompoundDrawablePadding(host.dp(8));
        }
        TextView reference = label("#" + (visibleId.isEmpty() ? "—" : visibleId), 13, host.MUTED, false);
        reference.setContentDescription("Nomor pesanan " + fullId);
        card.addView(pair(heading, reference, 2.3f, 1f, 250));
        String recipient = customer.isEmpty() ? "" : "Untuk " + customer;
        String meta = branch.isEmpty() ? recipient : recipient.isEmpty() ? branch : branch + " · " + recipient;
        if (!meta.isEmpty()) {
            TextView line = label(meta, 13, host.TEXT, false);
            line.setPadding(0, host.dp(5), 0, 0);
            card.addView(line);
        }
        divider(card, 9);
    }

    TextView label(String text, int size, int color, boolean bold) {
        TextView view = host.tv(text, size, color, bold);
        view.setIncludeFontPadding(false);
        return view;
    }

    TextView accessoryLabel(String text, int size, int color, boolean bold, int icon) {
        TextView view = label(text, size, color, bold);
        view.setCompoundDrawablesRelative(ui.iconDrawable(icon, view.getCurrentTextColor(), 18), null, null, null);
        view.setCompoundDrawablePadding(host.dp(7));
        return view;
    }

    LinearLayout column() {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    void divider(LinearLayout parent, int gapDp) {
        View line = new View(host);
        line.setBackgroundColor(ui.divider());
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(-1, host.dp(1));
        space.topMargin = host.dp(gapDp);
        space.bottomMargin = host.dp(gapDp);
        parent.addView(line, space);
    }

    void choice(LinearLayout parent, String title, String choice) {
        TextView caption = label(title, 13, host.NAVY, true);
        TextView value = label(choice, 16, host.NAVY, true);
        LinearLayout strip = pair(caption, value, 1.35f, 1f, 222);
        strip.setPadding(host.dp(10), host.dp(6), host.dp(7), host.dp(6));
        GradientDrawable accent = host.round(ui.dark() ? 0xffc79553 : 0xff8a581f, host.dp(7));
        GradientDrawable fill = host.round(ui.dark() ? 0xff302b28 : 0xfffff7e9, host.dp(6));
        LayerDrawable background = new LayerDrawable(new android.graphics.drawable.Drawable[]{accent, fill});
        background.setLayerInsetRelative(1, host.dp(3), 0, 0, 0);
        strip.setBackground(background);
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
        gap.topMargin = host.dp(4);
        parent.addView(strip, gap);
    }

    Button action(String label, boolean primary, boolean destructive) {
        Button button = host.btn(label);
        button.setTextSize(14);
        button.setStateListAnimator(null);
        int color = primary ? PEARL : destructive
                ? (ui.dark() ? 0xffffadc4 : 0xff92254c)
                : ui.accent();
        button.setTextColor(new android.content.res.ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{primary ? 0xffedf5ff : (ui.dark() ? 0xffa9b8cc : 0xff657286), color}));
        GradientDrawable surface = primary ? host.round(PRIMARY, host.dp(11)) :
                host.stroke(Color.WHITE, destructive ? (ui.dark() ? 0xff9c5370 : 0xffbd6d88)
                        : ui.divider(), host.dp(11));
        if (primary) {
            surface.setColor(new android.content.res.ColorStateList(
                    new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                    new int[]{ui.dark() ? 0xff3d5877 : 0xff577494, PRIMARY}));
        }
        button.setBackground(ui.touch(surface));
        return button;
    }

    LinearLayout decisions(Button accept, Button reject) {
        LinearLayout row = pair(accept, reject, 2.15f, 1f, 252);
        row.setPadding(0, host.dp(3), 0, host.dp(1));
        return row;
    }

    /** Use the actual measured width so split-screen resizing also reflows the card. */
    LinearLayout pair(View left, View right, float leftWeight, float rightWeight, int minWidthDp) {
        return new LinearLayout(host) {
            private Boolean stacked;

            {
                setGravity(Gravity.CENTER_VERTICAL);
                setBaselineAligned(false);
                addView(left, new LinearLayout.LayoutParams(0, -2, leftWeight));
                addView(right, new LinearLayout.LayoutParams(0, -2, rightWeight));
            }

            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int available = MeasureSpec.getSize(widthSpec) - getPaddingStart() - getPaddingEnd();
                float fontScale = getResources().getConfiguration().fontScale;
                boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && available < host.dp(Math.round(minWidthDp * Math.max(1f, fontScale)));
                if (stacked == null || stacked != stack) {
                    stacked = stack;
                    setOrientation(stack ? VERTICAL : HORIZONTAL);
                    LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) left.getLayoutParams();
                    LinearLayout.LayoutParams r = (LinearLayout.LayoutParams) right.getLayoutParams();
                    l.width = r.width = stack ? -1 : 0;
                    l.weight = stack ? 0 : leftWeight;
                    r.weight = stack ? 0 : rightWeight;
                    r.topMargin = stack ? host.dp(4) : 0;
                    r.setMarginStart(stack ? 0 : host.dp(7));
                    if (right instanceof TextView && !(right instanceof Button)) {
                        ((TextView) right).setGravity((stack ? Gravity.START : Gravity.END) | Gravity.CENTER_VERTICAL);
                    }
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
    }
}
