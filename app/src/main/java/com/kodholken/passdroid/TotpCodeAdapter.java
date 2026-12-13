package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.List;

import android.content.Context;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

/**
 * The rows of the 2FA codes view of the list of entries, see
 * PasswordListActivity: the current 2FA codes of the entries that have a 2FA
 * secret, in the order of the list of entries, so the pinned entries come
 * first, with a pin. A tap copies a code, a long press opens the entry.
 */
class TotpCodeAdapter extends BaseAdapter {
    // Seconds of the time bar. Almost all services use 30 seconds, codes with
    // another period show their own countdown.
    static final int PERIOD = 30;

    private final Context context;
    private final LayoutInflater inflater;
    private final float scale;  // Of the font size setting
    private List<Code> codes = new ArrayList<Code>();
    // The codes a search finds, see setFilterString(), which the rows show
    private List<Code> hits = codes;
    private String filter = null;
    // When the rows were last rebound, by setCodes() or update(). Every
    // row on screen was bound at or after it, so a change since then is
    // never missed.
    private long boundTime;

    TotpCodeAdapter(Context context) {
        this.context = context;
        inflater = LayoutInflater.from(context);
        scale = FontSetting.getScale(context);
    }

    void setCodes(List<Code> codes) {
        this.codes = codes;
        setFilterString(filter);
        boundTime = System.currentTimeMillis();
        notifyDataSetChanged();
    }

    /**
     * Show only the codes of the entries a search finds, see
     * PasswordEntry.matchesSearch(). The caller notifies the change.
     *
     * @param s the search, null to show every code.
     */
    void setFilterString(String s) {
        filter = s;
        if (s == null) {
            hits = codes;
            return;
        }

        hits = new ArrayList<Code>();
        for (Code code : codes) {
            if (code.entry.matchesSearch(s)) {
                hits.add(code);
            }
        }
    }

    /**
     * Bind the rows again if one of them shows something new since they
     * were last rebound: a code whose period has ended, or the seconds
     * left of a code with another period.
     *
     * @param now milliseconds since the epoch.
     */
    void update(long now) {
        for (Code code : hits) {
            if (code.changedSince(boundTime, now)) {
                boundTime = now;
                notifyDataSetChanged();
                return;
            }
        }
    }

    @Override
    public int getCount() {
        return hits.size();
    }

    @Override
    public Code getItem(int position) {
        return hits.get(position);
    }

    @Override
    public long getItemId(int position) {
        return hits.get(position).entry.getId();
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.totp_row, parent, false);
            FontSetting.apply((TextView) convertView.findViewById(R.id.title));
            // The size of the code is set below
            FontSetting.applyFont((TextView) convertView.findViewById(R.id.code));
        }

        Code code = hits.get(position);
        TextView codeView = (TextView) convertView.findViewById(R.id.code);
        TextView secondsView = (TextView) convertView.findViewById(R.id.seconds_left);
        ((TextView) convertView.findViewById(R.id.title)).setText(code.title);
        convertView.findViewById(R.id.pin).setVisibility(
                code.entry.isPinned() ? View.VISIBLE : View.GONE);

        if (code.totp == null) {
            codeView.setText(R.string.totp_invalid);
            codeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * scale);
            codeView.setTextColor(context.getColor(R.color.panel_text_secondary));
            secondsView.setVisibility(View.GONE);
            return convertView;
        }

        long now = System.currentTimeMillis();
        codeView.setText(code.getCode(now));
        codeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32 * scale);
        codeView.setTextColor(context.getColor(R.color.totp_code));

        if (code.totp.getPeriod() != PERIOD) {
            secondsView.setText(context.getString(R.string.totp_seconds_left,
                    code.totp.getSecondsLeft(now)));
            secondsView.setVisibility(View.VISIBLE);
        } else {
            secondsView.setVisibility(View.GONE);
        }

        return convertView;
    }

    static class Code {
        final PasswordEntry entry;
        final String title;
        final Totp totp;  // null if the secret is not valid
        private long shownCounter;
        private String shownCode;  // Formatted, null until computed

        /**
         * @param system      the name to show, see Utils.systemName().
         * @param showAccount true to show the username, or the email if there
         *                    is none, after the system.
         */
        Code(PasswordEntry entry, String system, Totp totp, boolean showAccount) {
            this.entry = entry;
            this.totp = totp;

            // The account tells entries of the same service apart
            String account = showAccount ? entry.getDecUsername() : null;
            if (showAccount && (account == null || account.length() == 0)) {
                account = entry.getDecEmail();
            }

            title = account != null && account.length() > 0 ?
                    system + " (" + account + ")" : system;
        }

        /**
         * @param now milliseconds since the epoch.
         * @return the formatted code, computed again only when its period has
         *         ended. Only for a valid secret.
         */
        String getCode(long now) {
            long counter = totp.getCounter(now);
            if (shownCode == null || counter != shownCounter) {
                shownCounter = counter;
                shownCode = Totp.format(totp.getCode(now));
            }

            return shownCode;
        }

        /**
         * @param time milliseconds since the epoch, at or before the time the
         *             row was bound.
         * @param now  milliseconds since the epoch.
         * @return true if the row shows something else now than at the given
         *         time: the code once its period has ended, and the seconds
         *         left of a code with another period every second.
         */
        boolean changedSince(long time, long now) {
            if (totp == null) {
                return false;
            }

            if (totp.getPeriod() != PERIOD) {
                return time / 1000 != now / 1000;
            }

            return totp.getCounter(time) != totp.getCounter(now);
        }
    }
}
