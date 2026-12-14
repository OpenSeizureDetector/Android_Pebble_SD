package uk.org.openseizuredetector.motd;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.List;
import java.util.Locale;

import uk.org.openseizuredetector.R;

/**
 * Shows the unread messages.  Everything is displayed as plain text (setText, no HTML, no
 * auto-linking); the only link is the optional "More..." button, whose URL was already checked
 * against the OSD domain allow-list by {@link MotdParser}.
 */
public final class MotdDialog {
    private MotdDialog() {}

    public static void show(final Activity activity) {
        final MotdStore store = new MotdStore(activity);
        final MotdState state = store.computeState();
        if (state.isEmpty()) return;

        int pad = dp(activity, 20);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(pad, dp(activity, 8), pad, 0);

        if (state.hasSecurity()) addSection(activity, list, R.string.motd_title_security, state.security);
        if (state.hasInfo()) addSection(activity, list, R.string.motd_title_info, state.info);

        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);

        MaterialAlertDialogBuilder b = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.motd_dialog_title)
                .setView(scroll)
                .setPositiveButton(R.string.motd_close, null);
        if (state.hasSecurity()) {
            // Security notices stay until the user explicitly dismisses them.
            b.setNeutralButton(R.string.motd_dismiss,
                    (d, w) -> store.dismissSecurity(MotdState.maxId(state.security)));
        }
        // For information, having seen it once is enough.
        if (state.hasInfo()) store.markInfoRead(MotdState.maxId(state.info));
        b.show();
    }

    private static void addSection(final Activity a, LinearLayout parent, int headingRes,
                                   List<MotdMessage> messages) {
        TextView heading = new TextView(a);
        // (TextView.setAllCaps needs API 28; minSdk is 26)
        heading.setText(a.getString(headingRes).toUpperCase(Locale.getDefault()));
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        heading.setAlpha(0.7f);
        heading.setPadding(0, dp(a, 12), 0, dp(a, 4));
        parent.addView(heading);

        for (final MotdMessage m : messages) {
            TextView title = new TextView(a);
            title.setText(m.title);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
            parent.addView(title);

            if (!m.text.isEmpty()) {
                TextView body = new TextView(a);
                body.setText(m.text);
                body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                body.setPadding(0, dp(a, 2), 0, dp(a, 4));
                parent.addView(body);
            }

            if (m.url != null) {
                Button more = new Button(a, null, android.R.attr.borderlessButtonStyle);
                more.setText(R.string.motd_more);
                more.setOnClickListener((View v) -> openUrl(a, m.url));
                parent.addView(more);
            }
        }
    }

    private static void openUrl(Activity a, String url) {
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            // No browser available - nothing useful to do.
        }
    }

    private static int dp(Activity a, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                a.getResources().getDisplayMetrics()));
    }
}
