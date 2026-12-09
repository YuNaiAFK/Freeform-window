package app.freeformwindow.sidebar;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class AppPicker extends LinearLayout {
    interface OnPick { void pick(String component); }
    private static final String RECENTS = "recentApps";
    private static final int LIMIT = 8;
    private final SharedPreferences prefs;
    private final PackageManager packages;
    private final EditText search;
    private final ListView list;
    private final TextView empty;
    private final List<Entry> entries = new ArrayList<>();
    private final List<Entry> rows = new ArrayList<>();
    private final PickerAdapter adapter = new PickerAdapter();

    AppPicker(Context context, SharedPreferences prefs, OnPick listener) {
        super(context);
        this.prefs = prefs;
        packages = context.getPackageManager();
        setOrientation(VERTICAL);
        setPadding(dp(12), 0, dp(12), dp(8));
        setFocusableInTouchMode(true);

        search = new EditText(context);
        search.setId(View.generateViewId());
        search.setSingleLine();
        search.setTextSize(15);
        search.setTextColor(0xffedf2ff);
        search.setHintTextColor(0xffbec9df);
        search.setHint(getContext().getString(R.string.ui_search_apps));
        search.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable field = new GradientDrawable();
        field.setColor(0xff303c53);
        field.setCornerRadius(dp(12));
        search.setBackground(field);
        addView(search, new LayoutParams(-1, dp(44)));

        empty = new TextView(context);
        empty.setText(getContext().getString(R.string.ui_no_matching_apps));
        empty.setTextColor(0xffc6d0e1);
        empty.setGravity(Gravity.CENTER);
        addView(empty, new LayoutParams(-1, dp(76)));

        list = new ListView(context);
        list.setDividerHeight(0);
        list.setAdapter(adapter);
        addView(list, new LayoutParams(-1, dp(222)));
        list.setOnItemClickListener((parent, view, position, id) -> {
            Entry entry = rows.get(position);
            if (entry.info != null) listener.pick(entry.component);
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter(s.toString()); }
            @Override public void afterTextChanged(Editable e) {}
        });
        search.setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dismissKeyboard();
            return true;
        });
    }

    void onSearchRequested(Runnable activate) {
        search.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) activate.run();
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) search.postDelayed(() -> {
                if (!isShown()) return;
                search.requestFocus();
                getContext().getSystemService(InputMethodManager.class)
                        .showSoftInput(search, InputMethodManager.SHOW_IMPLICIT);
            }, 80);
            return false;
        });
    }

    void onSearchFocusChanged(Runnable callback) {
        search.setOnFocusChangeListener((view, focused) -> callback.run());
    }

    boolean isSearching() { return search.hasFocus(); }

    void prepare() {
        entries.clear();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Set<String> seen = new LinkedHashSet<>();
        for (ResolveInfo info : packages.queryIntentActivities(intent, 0)) {
            ActivityInfo activity = info.activityInfo;
            if (activity == null || activity.packageName.equals(getContext().getPackageName())
                    || !seen.add(activity.packageName)) continue;
            entries.add(new Entry(info.loadLabel(packages).toString(), activity.packageName,
                    new ComponentName(activity.packageName, activity.name).flattenToString(), info));
        }
        Collator c = Collator.getInstance(Locale.TAIWAN);
        entries.sort((first, second) -> c.compare(first.label, second.label));
        search.setText("");
        filter("");
        requestFocus();
    }

    void dismissKeyboard() {
        InputMethodManager ime = getContext().getSystemService(InputMethodManager.class);
        if (search.hasFocus()) ime.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
        requestFocus();
    }

    void remember(String component) {
        ComponentName name = ComponentName.unflattenFromString(component);
        if (name == null) return;
        LinkedHashSet<String> history = new LinkedHashSet<>();
        history.add(name.getPackageName());
        for (String old : prefs.getString(RECENTS, "").split("\n")) {
            if (history.size() == LIMIT) break;
            if (!old.isEmpty()) history.add(old);
        }
        prefs.edit().putString(RECENTS, String.join("\n", history)).apply();
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private void filter(String value) {
        rows.clear();
        String query = value.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            Set<String> recentlyUsed = new LinkedHashSet<>();
            for (String name : prefs.getString(RECENTS, "").split("\n")) {
                for (Entry entry : entries) {
                    if (entry.packageName.equals(name) && recentlyUsed.add(name)) {
                        if (rows.isEmpty()) rows.add(Entry.header(getContext().getString(R.string.ui_recently_used)));
                        rows.add(entry);
                        break;
                    }
                }
            }
            if (recentlyUsed.size() < entries.size()) {
                if (!recentlyUsed.isEmpty()) rows.add(Entry.header(getContext().getString(R.string.ui_all_apps)));
                for (Entry entry : entries) {
                    if (!recentlyUsed.contains(entry.packageName)) rows.add(entry);
                }
            }
        } else {
            for (Entry entry : entries) {
                if (entry.label.toLowerCase(Locale.ROOT).contains(query)
                        || entry.packageName.toLowerCase(Locale.ROOT).contains(query)) rows.add(entry);
            }
        }
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        list.setVisibility(rows.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private static final class Entry {
        final String label, packageName, component;
        final ResolveInfo info;
        android.graphics.drawable.Drawable.ConstantState icon;
        Entry(String label, String packageName, String component, ResolveInfo info) {
            this.label = label;
            this.packageName = packageName;
            this.component = component;
            this.info = info;
        }
        static Entry header(String title) { return new Entry(title, null, null, null); }
    }

    private final class PickerAdapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Entry getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return isEnabled(position) ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return getItem(position).info != null; }

        @Override public View getView(int position, View reusable, ViewGroup parent) {
            Entry entry = getItem(position);
            if (entry.info == null) {
                TextView header = reusable instanceof TextView ? (TextView) reusable : new TextView(getContext());
                header.setText(entry.label);
                header.setTextColor(0xffb6cbff);
                header.setTextSize(12);
                header.setTypeface(null, Typeface.BOLD);
                header.setPadding(dp(8), 0, 0, 0);
                header.setGravity(Gravity.CENTER_VERTICAL);
                header.setLayoutParams(new AbsListLayoutParams(-1, dp(32)));
                return header;
            }
            AppRow row = reusable instanceof AppRow ? (AppRow) reusable : new AppRow(getContext());
            row.label.setText(entry.label);
            if (entry.icon == null) {
                android.graphics.drawable.Drawable drawable = entry.info.loadIcon(packages);
                entry.icon = drawable.getConstantState();
                row.icon.setImageDrawable(drawable);
            } else {
                row.icon.setImageDrawable(entry.icon.newDrawable(getResources()));
            }
            return row;
        }
    }

    private static final class AbsListLayoutParams extends android.widget.AbsListView.LayoutParams {
        AbsListLayoutParams(int width, int height) { super(width, height); }
    }

    private final class AppRow extends LinearLayout {
        final ImageView icon;
        final TextView label;
        AppRow(Context context) {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(8), 0, dp(4), 0);
            setLayoutParams(new AbsListLayoutParams(-1, dp(48)));
            icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(31), dp(31)));
            label = new TextView(context);
            label.setTextColor(0xffedf2ff);
            label.setTextSize(15);
            label.setSingleLine();
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LayoutParams lp = new LayoutParams(0, -2, 1);
            lp.leftMargin = dp(10);
            addView(label, lp);
        }
    }
}
