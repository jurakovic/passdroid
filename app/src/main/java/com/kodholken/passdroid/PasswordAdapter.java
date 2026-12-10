/*    
    This file is part of the Passdroid password management software.
    
    Copyright (C) 2009-2012  Magnus Eriksson <eriksson.mag@gmail.com>

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <http://www.gnu.org/licenses/>.
*/

package com.kodholken.passdroid;

import java.util.ArrayList;
import java.util.Locale;

import android.content.Context;
import android.graphics.Typeface;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

public class PasswordAdapter extends BaseAdapter {
    private final Context context;
    private LayoutInflater mInflater;
    private PasswordEntry [] hits;
    private PasswordEntry [] entries;
    private boolean showUsername;
    private String filter = null;

    public PasswordAdapter(Context context, PasswordEntry [] entries, boolean showUsername) {
        this.entries = entries;
        this.hits = entries;
        this.showUsername = showUsername;
        this.context = context;
        mInflater = LayoutInflater.from(context);
    }

    public int getCount() {
        return hits.length;
    }

    /**
     * @see android.widget.ListAdapter#getItem(int)
     */
    public Object getItem(int position) {
        return hits[position];
    }

    /**
     * @see android.widget.ListAdapter#getItemId(int)
     */
    public long getItemId(int position) {
        return position;
    }
    
    public void setFilterString(String s) {
        ArrayList<PasswordEntry> hitList = new ArrayList<PasswordEntry>();
        
        if (s == null) {
            filter = null;
            hits = entries;
            return;
        }
        
        // Without the default locale, in which e.g. a Turkish "I" doesn't
        // lower-case to "i"
        filter = s.toLowerCase(Locale.ROOT);
        
        for (PasswordEntry entry : entries) {
            if (filter == null || filter.equals("") ||
                contains(entry.getDecSystem(), filter) ||
                contains(entry.getDecUsername(), filter) ||
                contains(entry.getDecEmail(), filter)) {
                hitList.add(entry);
            }
        }
        
        hits = new PasswordEntry[hitList.size()];
        int i = 0;
        for (PasswordEntry entry : hitList) {
            hits[i++] = entry;
        }
    }

    private static boolean contains(String value, String filter) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(filter);
    }

    /**
     * @see android.widget.ListAdapter#getView(int, android.view.View,
     *      android.view.ViewGroup)
     */
    public View getView(int position, View convertView, ViewGroup parent) {

        ViewHolder holder;

        if (convertView == null) {
            convertView = mInflater.inflate(R.layout.password_row, null);

            holder = new ViewHolder();
            holder.system = (TextView) convertView.findViewById(R.id.system);
            holder.username = (TextView) convertView.findViewById(R.id.username);
            holder.separator = (TextView) convertView.findViewById(R.id.separator);
            holder.pin = (ImageView) convertView.findViewById(R.id.pin);

            // Use non-bold font when we don't display the username
            if (!showUsername) {
                Typeface tf = holder.system.getTypeface();
                holder.system.setTypeface(Typeface.create(tf, Typeface.NORMAL));
            }

            FontSetting.apply(holder.system);
            FontSetting.apply(holder.separator);
            FontSetting.apply(holder.username);

            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        // Bind the data efficiently with the holder.
        holder.system.setText(Utils.systemName(context, hits[position]));
        holder.pin.setVisibility(hits[position].isPinned() ? View.VISIBLE : View.GONE);

        // The email is shown for entries without a username
        String username = hits[position].getDecUsername();
        if (username == null || username.length() == 0) {
            username = hits[position].getDecEmail();
        }

        if (showUsername && username != null && username.length() > 0) {
            holder.username.setText(username);
            holder.username.setVisibility(View.VISIBLE);
            holder.separator.setVisibility(View.VISIBLE);
        } else {
            holder.username.setVisibility(View.GONE);
            holder.separator.setVisibility(View.GONE);
        }

        return convertView;
    }

    static class ViewHolder {
        TextView system;
        TextView username;
        TextView separator;
        ImageView pin;
    }

}
