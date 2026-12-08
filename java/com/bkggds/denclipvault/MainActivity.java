package com.bkggds.denclipvault;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * DenClipVault — framework-only clipboard vault: folders, type badges, search/sort,
 * pinned items, undo delete and a 3-layer capture (resume, foreground service, accessibility).
 * All UI text lives in res/values/strings.xml (English default) and res/values-vi.
 */
public class MainActivity extends Activity implements ClipStore.Listener {

    private static final int[] FOLDER_COLORS = U.FOLDER_COLORS;
    private static final int MAX_ROWS = 300;

    private ClipStore store;

    private LinearLayout column;
    private FrameLayout root;
    private ScrollView listScroll;
    private LinearLayout listContainer;
    private EditText search;
    private TextView countView;
    private HorizontalScrollView folderScroll;
    private HorizontalScrollView typeScroll;
    private LinearLayout folderRow;
    private LinearLayout typeRow;

    private List<Folder> folders = new ArrayList<>();
    private List<Clip> clips = new ArrayList<>();
    private Map<Long, String> folderNames = new HashMap<>();
    private final Set<Long> expanded = new HashSet<>();

    private Long selectedFolderId;
    private String selectedType;
    private String query = "";
    private String sort = "newest";

    private final Map<Long, Integer> folderCounts = new HashMap<>();
    private AlertDialog folderDialog;
    private boolean scrollTopAfterReload;

    private Clip pendingUndo;
    private boolean compact = true;
    private boolean keyboardOpen;

    private ClipboardManager clipboard;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final Runnable searchRunnable = new Runnable() {
        @Override
        public void run() {
            query = search.getText().toString();
            reload();
        }
    };

    private final Runnable hideUndoRunnable = new Runnable() {
        @Override
        public void run() {
            pendingUndo = null;
            rebuildList();
        }
    };

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener =
            new ClipboardManager.OnPrimaryClipChangedListener() {
                @Override
                public void onPrimaryClipChanged() {
                    captureClipboard();
                }
            };

    // ------------------------------------------------------------------- lifecycle

    @Override
    protected void attachBaseContext(Context newBase) {
        super.attachBaseContext(LocaleHelper.wrap(newBase));
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = ClipStore.get(this);
        buildRoot();
        store.addListener(this);
        store.io.execute(() -> store.seedIfEmpty());
        reload();
    }

    @Override
    protected void onResume() {
        super.onResume();
        store.addListener(this);
        if (clipboard == null) {
            clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        }
        if (clipboard != null) clipboard.addPrimaryClipChangedListener(clipListener);
        captureClipboard();
        reload();
    }

    @Override
    protected void onPause() {
        if (clipboard != null && clipListener != null) {
            try {
                clipboard.removePrimaryClipChangedListener(clipListener);
            } catch (Throwable ignored) {
            }
        }
        store.removeListener(this);
        super.onPause();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyResponsiveLayout();
        rebuildList();
        reload();
    }

    private void captureClipboard() {
        final String text = U.readClipboard(this);
        if (text == null) return;
        store.io.execute(() -> store.capture(text));
    }

    // ------------------------------------------------------------------ store callbacks

    @Override
    public void onChanged() {
        reload();
    }

    @Override
    public void onMessage(String text) {
        toast(text);
    }

    private void reload() {
        final String q = query;
        final Long f = selectedFolderId;
        final String t = selectedType;
        final String s = sort;
        store.io.execute(() -> {
            final List<Clip> found = store.clips(q, f, t, s);
            final List<Folder> fs = store.folders();
            final Map<Long, String> names = new HashMap<>();
            for (Folder fo : fs) names.put(fo.id, fo.name);
            final Map<Long, Integer> counts = store.counts();
            final int total = store.total();
            store.onMain(() -> render(found, fs, names, counts, total));
        });
    }

    private void render(List<Clip> found, List<Folder> fs, Map<Long, String> names,
                        Map<Long, Integer> counts, int total) {
        folders = fs;
        clips = found;
        folderNames = names;
        folderCounts.clear();
        folderCounts.putAll(counts);
        countView.setText(total == found.size()
                ? getString(R.string.count_saved, total)
                : getString(R.string.count_filtered, found.size(), total));
        rebuildList();
        rebuildFolderChips(counts, total);
        rebuildTypeChips();
        if (scrollTopAfterReload && listScroll != null) {
            scrollTopAfterReload = false;
            listScroll.post(() -> listScroll.smoothScrollTo(0, 0));
        }
    }

    // ------------------------------------------------------------------------- UI

    private void buildRoot() {
        root = new FrameLayout(this);
        root.setBackgroundColor(getColor(R.color.bg));

        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setFitsSystemWindows(true);
        root.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        column.addView(buildHeader());
        column.addView(buildSearchRow());

        folderScroll = new HorizontalScrollView(this);
        folderScroll.setHorizontalScrollBarEnabled(false);
        folderScroll.setClipToPadding(false);
        folderRow = new LinearLayout(this);
        folderRow.setOrientation(LinearLayout.HORIZONTAL);
        folderRow.setPadding(U.dp(this, 12), U.dp(this, 3), U.dp(this, 12), U.dp(this, 3));
        folderScroll.addView(folderRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(folderScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        typeScroll = new HorizontalScrollView(this);
        typeScroll.setHorizontalScrollBarEnabled(false);
        typeRow = new LinearLayout(this);
        typeRow.setOrientation(LinearLayout.HORIZONTAL);
        typeRow.setPadding(U.dp(this, 12), U.dp(this, 3), U.dp(this, 12), U.dp(this, 5));
        typeScroll.addView(typeRow, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        column.addView(typeScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        listScroll = new ScrollView(this);
        listScroll.setFillViewport(true);
        listScroll.setClipToPadding(false);
        listScroll.setVerticalScrollBarEnabled(false);
        listScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        listScroll.setPadding(U.dp(this, 12), U.dp(this, 2), U.dp(this, 12), U.dp(this, 92));

        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(listContainer, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        column.addView(listScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView fab = new TextView(this);
        fab.setText(getString(R.string.add_glyph));
        fab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        fab.setGravity(Gravity.CENTER);
        fab.setTextColor(getColor(R.color.on_primary));
        fab.setBackground(U.rounded(getColor(R.color.primary), U.dp(this, 28)));
        fab.setElevation(U.dp(this, 8));
        fab.setContentDescription(getString(R.string.editor_new));
        fab.setOnClickListener(v -> showEditor(null));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                U.dp(this, 56), U.dp(this, 56), Gravity.BOTTOM | Gravity.END);
        fabLp.setMargins(0, 0, U.dp(this, 20), U.dp(this, 22));
        root.addView(fab, fabLp);

        root.getViewTreeObserver().addOnGlobalLayoutListener(this::applyResponsiveLayout);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            root.setOnApplyWindowInsetsListener((v, insets) -> {
                boolean ime = insets.isVisible(android.view.WindowInsets.Type.ime());
                if (ime != keyboardOpen) {
                    keyboardOpen = ime;
                    applyResponsiveLayout();
                }
                return insets;
            });
        }
        setContentView(root);
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(U.dp(this, 18), U.dp(this, 12), U.dp(this, 8), 0);

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextColor(getColor(R.color.text));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setLetterSpacing(-0.02f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titles.addView(title);

        countView = new TextView(this);
        countView.setTextColor(getColor(R.color.text_dim));
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        countView.setPadding(0, U.dp(this, 2), 0, 0);
        titles.addView(countView);
        header.addView(titles, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView settings = new TextView(this);
        settings.setText(getString(R.string.settings_glyph));
        settings.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        settings.setTextColor(getColor(R.color.primary));
        settings.setGravity(Gravity.CENTER);
        settings.setBackground(U.rounded(getColor(R.color.chip_bg), U.dp(this, 20)));
        settings.setOnClickListener(v -> showSettings());
        settings.setContentDescription(getString(R.string.settings_title));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(U.dp(this, 40), U.dp(this, 40));
        slp.setMargins(U.dp(this, 6), 0, U.dp(this, 6), 0);
        header.addView(settings, slp);

        return header;
    }

    private View buildSearchRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(U.dp(this, 12), U.dp(this, 10), U.dp(this, 12), U.dp(this, 4));

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(U.rounded(getColor(R.color.search_bg), U.dp(this, 22)));
        box.setPadding(U.dp(this, 12), 0, U.dp(this, 6), 0);

        TextView lens = new TextView(this);
        lens.setText("\u2315");
        lens.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        lens.setTextColor(getColor(R.color.text_dim));
        box.addView(lens);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint(getString(R.string.search_hint));
        search.setHintTextColor(getColor(R.color.text_dim));
        search.setTextColor(getColor(R.color.text));
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setBackground(null);
        search.setPadding(U.dp(this, 8), U.dp(this, 10), U.dp(this, 8), U.dp(this, 10));
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                ui.removeCallbacks(searchRunnable);
                ui.postDelayed(searchRunnable, 250L);
            }
        });
        box.addView(search, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(box, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView sortButton = new TextView(this);
        sortButton.setText(getString(R.string.sort_glyph));
        sortButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        sortButton.setTextColor(getColor(R.color.primary));
        sortButton.setGravity(Gravity.CENTER);
        sortButton.setBackground(U.rounded(getColor(R.color.chip_bg), U.dp(this, 18)));
        sortButton.setOnClickListener(v -> showSortMenu(v));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(U.dp(this, 40), U.dp(this, 40));
        slp.setMargins(U.dp(this, 8), 0, 0, 0);
        row.addView(sortButton, slp);

        return row;
    }

    private void applyResponsiveLayout() {
        int widthDp = getResources().getConfiguration().screenWidthDp;
        compact = widthDp < 600;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            Rect visible = new Rect();
            root.getWindowVisibleDisplayFrame(visible);
            int screenHeight = root.getRootView().getHeight();
            keyboardOpen = screenHeight > 0 && screenHeight - visible.bottom > screenHeight * 0.18;
        }

        int hPad = U.dp(this, compact ? 12 : 18);
        if (listScroll != null) listScroll.setPadding(hPad, U.dp(this, 2), hPad, U.dp(this, 92));
        boolean hideExtras = compact && keyboardOpen;
        if (folderScroll != null) folderScroll.setVisibility(hideExtras ? View.GONE : View.VISIBLE);
        if (typeScroll != null) typeScroll.setVisibility(hideExtras ? View.GONE : View.VISIBLE);
    }

    private TextView chip(String label, boolean selected, Runnable onClick) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setPadding(U.dp(this, 13), U.dp(this, 8), U.dp(this, 13), U.dp(this, 8));
        tv.setBackground(U.stroked(
                getColor(selected ? R.color.chip_selected : R.color.card),
                selected ? U.withAlpha(getColor(R.color.primary), 140) : getColor(R.color.divider),
                U.dp(this, 18), selected ? U.dp(this, 1) : U.dp(this, 1)));
        tv.setTextColor(getColor(selected ? R.color.primary : R.color.text));
        if (selected) tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, U.dp(this, 7), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void rebuildFolderChips(Map<Long, Integer> counts, int total) {
        if (folderRow == null) return;
        folderRow.removeAllViews();
        folderRow.addView(chip(getString(R.string.chip_all, total), selectedFolderId == null, () -> {
            selectedFolderId = null;
            reload();
        }));
        for (final Folder f : folders) {
            int count = counts.containsKey(f.id) ? counts.get(f.id) : 0;
            boolean selected = selectedFolderId != null && selectedFolderId == f.id;
            folderRow.addView(chip(getString(R.string.chip_folder_count, f.name, count), selected, () -> {
                selectedFolderId = f.id;
                reload();
            }));
        }
        folderRow.addView(chip(getString(R.string.chip_new_folder), false, this::showFolderManager));
    }

    private void rebuildTypeChips() {
        if (typeRow == null) return;
        typeRow.removeAllViews();
        typeRow.addView(chip(getString(R.string.type_any), selectedType == null, () -> {
            selectedType = null;
            reload();
        }));
        String[] types = {U.TEXT, U.LINK, U.EMAIL, U.PHONE, U.OTP, U.CODE};
        for (final String type : types) {
            boolean selected = type.equals(selectedType);
            typeRow.addView(chip(U.typeLabel(this, type), selected, () -> {
                selectedType = type.equals(selectedType) ? null : type;
                reload();
            }));
        }
    }

    // ------------------------------------------------------------------------ list

    private void rebuildList() {
        if (listContainer == null) return;
        listContainer.removeAllViews();

        boolean animate = search == null || !search.hasFocus();
        if (pendingUndo != null) {
            View undo = buildUndoCard();
            listContainer.addView(undo);
            if (animate) animateIn(undo, 0);
        }

        if (clips.isEmpty()) {
            boolean filtering = (query != null && !query.trim().isEmpty())
                    || selectedFolderId != null || selectedType != null;
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(U.dp(this, 24), U.dp(this, 64), U.dp(this, 24), U.dp(this, 24));

            TextView heading = new TextView(this);
            heading.setText(R.string.empty_title);
            heading.setTextColor(getColor(R.color.text));
            heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            empty.addView(heading);

            TextView body = new TextView(this);
            body.setText(filtering ? getString(R.string.empty_no_match) : getString(R.string.empty_body));
            body.setTextColor(getColor(R.color.text_dim));
            body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            body.setGravity(Gravity.CENTER);
            body.setPadding(0, U.dp(this, 8), 0, 0);
            empty.addView(body);

            listContainer.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return;
        }

        int limit = Math.min(clips.size(), MAX_ROWS);
        for (int i = 0; i < limit; i++) {
            View card = buildCard(clips.get(i));
            listContainer.addView(card);
            if (animate) animateIn(card, i);
        }
        if (clips.size() > limit) {
            TextView more = new TextView(this);
            more.setText(getString(R.string.more_items, clips.size() - limit));
            more.setTextColor(getColor(R.color.text_dim));
            more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            more.setGravity(Gravity.CENTER);
            more.setPadding(0, U.dp(this, 14), 0, U.dp(this, 14));
            listContainer.addView(more);
        }
    }

    private View buildUndoCard() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(U.stroked(getColor(R.color.card),
                U.withAlpha(getColor(R.color.primary), 90), U.dp(this, 14), U.dp(this, 1)));
        bar.setPadding(U.dp(this, 16), U.dp(this, 8), U.dp(this, 10), U.dp(this, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, U.dp(this, 4), 0, U.dp(this, 6));
        bar.setLayoutParams(lp);

        TextView msg = new TextView(this);
        msg.setText(getString(R.string.undo_deleted));
        msg.setTextColor(getColor(R.color.text));
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        bar.addView(msg, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView undo = pill(getString(R.string.undo_action), getColor(R.color.primary));
        undo.setOnClickListener(v -> undoDelete());
        bar.addView(undo, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, U.dp(this, 38)));

        return bar;
    }

    /**
     * Fades a card in with a small upward slide. Only the first screenful is animated so a
     * 300-row list still opens fast, and it is skipped while the search field has focus
     * (every keystroke rebuilds the list and would otherwise flicker).
     */
    private void animateIn(View view, int index) {
        if (index > 11) return;
        view.setAlpha(0f);
        view.setTranslationY(U.dp(this, 14));
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(index * 26L)
                .setDuration(230L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    /** Small rounded text button (used for Copy / Undo). */
    private TextView pill(String label, int color) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.02f);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(getColor(R.color.on_primary));
        tv.setBackground(U.rounded(color, U.dp(this, 12)));
        tv.setPadding(U.dp(this, 16), 0, U.dp(this, 16), 0);
        return tv;
    }

    private View buildCard(final Clip clip) {
        final String type = clip.type == null ? U.TEXT : clip.type;
        final int accent = U.typeColor(this, type);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackground(U.stroked(getColor(R.color.card),
                getColor(R.color.divider), U.dp(this, 16), U.dp(this, 1)));
        row.setElevation(U.dp(this, 1));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.setMargins(0, U.dp(this, 4), 0, U.dp(this, 4));
        row.setLayoutParams(rowLp);

        // left type stripe
        View stripe = new View(this);
        stripe.setBackground(U.rounded(accent, U.dp(this, 3)));
        LinearLayout.LayoutParams stripeLp = new LinearLayout.LayoutParams(
                U.dp(this, 4), LinearLayout.LayoutParams.MATCH_PARENT);
        stripeLp.setMargins(U.dp(this, 8), U.dp(this, 12), 0, U.dp(this, 12));
        row.addView(stripe, stripeLp);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        leftLp.setMargins(U.dp(this, 10), U.dp(this, 12), 0, U.dp(this, 12));
        row.addView(left, leftLp);

        TextView badge = new TextView(this);
        badge.setText(U.typeLabel(this, type));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setLetterSpacing(0.04f);
        badge.setTextColor(accent);
        badge.setPadding(U.dp(this, 8), U.dp(this, 3), U.dp(this, 8), U.dp(this, 3));
        badge.setBackground(U.rounded(U.withAlpha(accent, 30), U.dp(this, 20)));
        left.addView(badge, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final TextView content = new TextView(this);
        content.setText(clip.content);
        content.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        content.setTextColor(getColor(R.color.text));
        content.setEllipsize(TextUtils.TruncateAt.END);
        content.setPadding(0, U.dp(this, 7), 0, 0);
        content.setLineSpacing(U.dp(this, 3), 1f);
        content.setMaxLines(expanded.contains(clip.id) ? 80 : 3);
        if (U.OTP.equals(type) || U.CODE.equals(type)) content.setTypeface(Typeface.MONOSPACE);
        left.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView meta = new TextView(this);
        String head = (clip.pinned ? getString(R.string.card_pinned) + "  ·  " : "")
                + U.relativeTime(clip.createdAt) + "  ·  "
                + U.folderName(folderNames, clip.folderId);
        meta.setText(getString(R.string.card_meta, head, clip.content.length()));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        meta.setTextColor(getColor(R.color.text_dim));
        meta.setPadding(0, U.dp(this, 7), 0, 0);
        left.addView(meta, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setGravity(Gravity.CENTER_HORIZONTAL);
        right.setPadding(U.dp(this, 6), U.dp(this, 12), U.dp(this, 10), U.dp(this, 10));
        row.addView(right, new LinearLayout.LayoutParams(
                U.dp(this, 76), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView copy = pill(getString(R.string.btn_copy), getColor(R.color.primary));
        copy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        copy.setSingleLine(true);
        copy.setMaxLines(1);
        copy.setPadding(U.dp(this, 4), 0, U.dp(this, 4), 0);
        copy.setOnClickListener(v -> onCopy(clip));
        right.addView(copy, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, U.dp(this, 38)));

        Button more = new Button(this);
        more.setText(getString(R.string.more_glyph));
        more.setAllCaps(false);
        more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        more.setTextColor(getColor(R.color.text_dim));
        more.setGravity(Gravity.CENTER);
        more.setMinWidth(0);
        more.setMinimumWidth(0);
        more.setMinHeight(0);
        more.setMinimumHeight(0);
        more.setPadding(0, 0, 0, 0);
        more.setBackground(new ColorDrawable(Color.TRANSPARENT));
        more.setFocusable(false);
        more.setContentDescription(getString(R.string.menu_options));
        more.setOnClickListener(v -> onMore(clip, v));
        LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(U.dp(this, 46), U.dp(this, 40));
        moreLp.setMargins(0, U.dp(this, 2), 0, 0);
        right.addView(more, moreLp);

        row.setOnClickListener(v -> {
            if (expanded.contains(clip.id)) expanded.remove(clip.id);
            else expanded.add(clip.id);
            rebuildList();
        });
        row.setOnLongClickListener(v -> {
            onMore(clip, v);
            return true;
        });

        return row;
    }

    // ---------------------------------------------------------------------- menus

    private void showSortMenu(View anchor) {
        PopupMenu pm = new PopupMenu(this, anchor);
        String[][] options = {
                {"newest", getString(R.string.sort_newest)},
                {"oldest", getString(R.string.sort_oldest)},
                {"az", getString(R.string.sort_az)},
        };
        for (int i = 0; i < options.length; i++) {
            boolean active = options[i][0].equals(sort);
            pm.getMenu().add(0, i, i, (active ? "\u2713 " : "") + options[i][1]);
        }
        pm.setOnMenuItemClickListener(item -> {
            sort = options[item.getItemId()][0];
            reload();
            return true;
        });
        pm.show();
    }

    public void onCopy(Clip clip) {
        if (U.copyClipboard(this, clip.content)) {
            store.markSelfCopy(clip.content);
            toast(getString(R.string.msg_copied));
        } else {
            toast(getString(R.string.msg_copy_failed));
        }
    }

    public void onMore(final Clip clip, View anchor) {
        final String[] items = {
                getString(clip.pinned ? R.string.menu_unpin : R.string.menu_pin),
                getString(R.string.menu_edit),
                getString(R.string.menu_move),
                getString(R.string.menu_copy_text),
                getString(R.string.menu_delete),
        };
        String title = clip.content.length() > 42
                ? clip.content.substring(0, 42) + "…" : clip.content;
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            if (!clip.pinned) scrollTopAfterReload = true;
                            store.io.execute(() -> store.setPinned(clip, !clip.pinned));
                            break;
                        case 1:
                            showEditor(clip);
                            break;
                        case 2:
                            showMoveDialog(clip);
                            break;
                        case 3:
                            onCopy(clip);
                            break;
                        case 4:
                            deleteWithUndo(clip);
                            break;
                    }
                })
                .setNegativeButton(R.string.action_close, null)
                .show();
    }

    private void deleteWithUndo(final Clip clip) {
        store.io.execute(() -> store.delete(clip));
        pendingUndo = clip;
        rebuildList();
        ui.removeCallbacks(hideUndoRunnable);
        ui.postDelayed(hideUndoRunnable, 20000L);
    }

    private void undoDelete() {
        final Clip clip = pendingUndo;
        pendingUndo = null;
        ui.removeCallbacks(hideUndoRunnable);
        rebuildList();
        if (clip != null) store.io.execute(() -> store.restore(clip));
    }

    // -------------------------------------------------------------------- dialogs

    private interface FolderPick {
        void onPick(Long id);
    }

    private void fillFolderChips(final LinearLayout container, final Long selected,
                                 final FolderPick callback) {
        container.removeAllViews();
        container.addView(chip(getString(R.string.folder_none), selected == null, () -> {
            callback.onPick(null);
            fillFolderChips(container, null, callback);
        }));
        for (final Folder f : folders) {
            boolean isSelected = selected != null && selected == f.id;
            container.addView(chip(f.name, isSelected, () -> {
                callback.onPick(f.id);
                fillFolderChips(container, f.id, callback);
            }));
        }
    }

    private void showEditor(final Clip clip) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(U.dp(this, 18), U.dp(this, 4), U.dp(this, 18), 0);

        final EditText input = new EditText(this);
        input.setText(clip != null ? clip.content : "");
        input.setHint(getString(R.string.editor_hint));
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setMinLines(3);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTextColor(getColor(R.color.text));
        input.setHintTextColor(getColor(R.color.text_dim));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView paste = new TextView(this);
        paste.setText(getString(R.string.editor_paste));
        paste.setTextColor(getColor(R.color.primary));
        paste.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        paste.setTypeface(Typeface.DEFAULT_BOLD);
        paste.setPadding(0, U.dp(this, 6), 0, U.dp(this, 8));
        paste.setOnClickListener(v -> {
            String text = U.readClipboard(this);
            if (text != null) {
                input.setText(text);
                input.setSelection(input.getText().length());
            } else {
                toast(getString(R.string.clipboard_unreadable));
            }
        });
        box.addView(paste);

        TextView label = new TextView(this);
        label.setText(getString(R.string.editor_new_folder));
        label.setTextColor(getColor(R.color.text));
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setPadding(0, U.dp(this, 10), 0, U.dp(this, 6));
        box.addView(label);

        // One tidy row instead of a scrolling chip strip: dot + chosen folder + chevron.
        final Long[] chosen = {clip != null ? clip.folderId : null};
        LinearLayout pick = new LinearLayout(this);
        pick.setOrientation(LinearLayout.HORIZONTAL);
        pick.setGravity(Gravity.CENTER_VERTICAL);
        pick.setPadding(U.dp(this, 12), U.dp(this, 10), U.dp(this, 10), U.dp(this, 10));
        pick.setBackground(U.stroked(getColor(R.color.search_bg), getColor(R.color.divider),
                U.dp(this, 12), U.dp(this, 1)));

        final View pickDot = new View(this);
        pickDot.setBackground(U.rounded(getColor(R.color.text_dim), U.dp(this, 5)));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                U.dp(this, 10), U.dp(this, 10));
        dotLp.setMargins(0, 0, U.dp(this, 10), 0);
        pick.addView(pickDot, dotLp);

        final TextView pickLabel = new TextView(this);
        pickLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pick.addView(pickLabel, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pick.addView(chevron());
        paintFolderChoice(pickDot, pickLabel, chosen[0]);
        pick.setOnClickListener(v -> showFolderChoice(chosen[0], id -> {
            chosen[0] = id;
            paintFolderChoice(pickDot, pickLabel, id);
        }));
        box.addView(pick);

        final EditText newFolder = new EditText(this);
        newFolder.setHint(getString(R.string.editor_new_folder_hint));
        newFolder.setSingleLine(true);
        newFolder.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        newFolder.setTextColor(getColor(R.color.text));
        newFolder.setHintTextColor(getColor(R.color.text_dim));
        newFolder.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        newFolder.setPadding(U.dp(this, 2), U.dp(this, 10), U.dp(this, 2), U.dp(this, 10));
        newFolder.setMinHeight(U.dp(this, 44));
        box.addView(newFolder);

        View gap = new View(this);
        gap.setMinimumHeight(U.dp(this, 6));
        box.addView(gap, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, U.dp(this, 6)));

        new AlertDialog.Builder(this)
                .setTitle(clip == null ? R.string.editor_new : R.string.editor_edit)
                .setView(box)
                .setPositiveButton(R.string.action_save, (d, w) -> {
                    String text = input.getText().toString().trim();
                    if (text.isEmpty()) {
                        toast(getString(R.string.content_empty));
                        return;
                    }
                    final Long folderId = chosen[0];
                    final String folderName = newFolder.getText().toString().trim();
                    store.io.execute(() -> {
                        Long target = folderId;
                        if (!folderName.isEmpty()) target = store.ensureFolder(folderName);
                        if (clip == null) store.addManual(text, target);
                        else store.updateClip(clip, text, target);
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    /** Colours the "folder" row in the editor: dot in the folder colour, name or "No folder". */
    private void paintFolderChoice(View dot, TextView label, Long folderId) {
        Folder folder = null;
        if (folderId != null) {
            for (Folder f : folders) {
                if (f.id == folderId) {
                    folder = f;
                    break;
                }
            }
        }
        int color = folder != null ? folder.color : getColor(R.color.text_dim);
        dot.setBackground(U.rounded(color, U.dp(this, 5)));
        label.setText(folder != null ? folder.name : getString(R.string.folder_none));
        label.setTextColor(getColor(folder != null ? R.color.text : R.color.text_dim));
    }

    /** Single-choice folder list with colour-coded counts; used by the save dialog. */
    private void showFolderChoice(final Long selected, final FolderPick callback) {
        final List<Folder> list = new ArrayList<>(folders);
        final String[] labels = new String[list.size() + 1];
        labels[0] = getString(R.string.folder_none);
        int checked = 0;
        for (int i = 0; i < list.size(); i++) {
            Folder f = list.get(i);
            Integer count = folderCounts.get(f.id);
            labels[i + 1] = getString(R.string.chip_folder_count, f.name, count == null ? 0 : count);
            if (selected != null && selected == f.id) checked = i + 1;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.editor_folder_pick)
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    callback.onPick(which == 0 ? null : list.get(which - 1).id);
                    d.dismiss();
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void showMoveDialog(final Clip clip) {
        final List<Folder> snapshot = new ArrayList<>(folders);
        final String[] labels = new String[snapshot.size() + 1];
        labels[0] = getString(R.string.folder_none);
        for (int i = 0; i < snapshot.size(); i++) labels[i + 1] = snapshot.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle(R.string.move_title)
                .setItems(labels, (d, which) -> {
                    final Long id = which == 0 ? null : snapshot.get(which - 1).id;
                    store.io.execute(() -> store.move(clip, id));
                })
                .show();
    }

    private void showFolderManager() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(U.dp(this, 16), 0, U.dp(this, 16), U.dp(this, 2));
        scroll.addView(box);

        LinearLayout card = settingCard();
        for (int i = 0; i < folders.size(); i++) {
            if (i > 0) card.addView(rowDivider());
            card.addView(folderLine(folders.get(i)));
        }
        box.addView(card);
        box.addView(hintText(getString(R.string.folder_manager_hint)));

        folderDialog = new AlertDialog.Builder(this)
                .setTitle(R.string.folders_title)
                .setView(scroll)
                .setPositiveButton(R.string.folder_add, (d, w) -> showAddFolder())
                .setNegativeButton(R.string.action_close, null)
                .create();
        folderDialog.show();
    }

    /** Returns to the folder list after a folder action, as the previous screen. */
    private void backToFolderManager() {
        if (folderDialog != null) {
            try {
                folderDialog.dismiss();
            } catch (Throwable ignored) {
            }
            folderDialog = null;
        }
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                showFolderManager();
            }
        }, 150L);
    }

    /** One folder line: colour dot, custom name, item count, default tag, chevron. */
    private View folderLine(final Folder folder) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(U.dp(this, 14), U.dp(this, 12), U.dp(this, 12), U.dp(this, 12));

        View dot = new View(this);
        dot.setBackground(U.rounded(folder.color, U.dp(this, 5)));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                U.dp(this, 10), U.dp(this, 10));
        dotLp.setMargins(0, 0, U.dp(this, 12), 0);
        row.addView(dot, dotLp);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(folder.name);
        name.setTextColor(getColor(R.color.text));
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.addView(name);

        Integer count = folderCounts.get(folder.id);
        TextView meta = new TextView(this);
        int n = count == null ? 0 : count;
        meta.setText(getResources().getQuantityString(R.plurals.folder_items_count, n, n));
        meta.setTextColor(getColor(R.color.text_dim));
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        meta.setPadding(0, U.dp(this, 2), 0, 0);
        text.addView(meta);

        row.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (folder.isDefault) {
            TextView tag = new TextView(this);
            tag.setText(getString(R.string.folder_default_tag));
            tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tag.setTypeface(Typeface.DEFAULT_BOLD);
            tag.setTextColor(getColor(R.color.primary));
            tag.setPadding(U.dp(this, 8), U.dp(this, 3), U.dp(this, 8), U.dp(this, 3));
            tag.setBackground(U.rounded(
                    U.withAlpha(getColor(R.color.primary), 28), U.dp(this, 20)));
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tagLp.setMargins(0, 0, U.dp(this, 6), 0);
            row.addView(tag, tagLp);
        }

        row.addView(chevron());
        row.setOnClickListener(v -> showFolderOptions(folder));
        return row;
    }

    private void showFolderOptions(final Folder folder) {
        List<String> ops = new ArrayList<>();
        ops.add(getString(R.string.folder_rename));
        ops.add(getString(R.string.folder_set_default));
        if (!folder.isDefault) ops.add(getString(R.string.folder_delete));
        final String[] labels = ops.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle(folder.name)
                .setItems(labels, (d, which) -> {
                    String op = labels[which];
                    if (op.equals(getString(R.string.folder_rename))) {
                        showRenameFolder(folder);
                    } else if (op.equals(getString(R.string.folder_set_default))) {
                        store.setDefaultFolder(folder.id);
                        toast(getString(R.string.msg_folder_default_set, folder.name));
                        backToFolderManager();
                    } else if (op.equals(getString(R.string.folder_delete))) {
                        store.io.execute(() -> store.deleteFolder(folder));
                        backToFolderManager();
                    }
                })
                .setNegativeButton(R.string.action_close, null)
                .show();
    }

    private void showAddFolder() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(U.dp(this, 18), U.dp(this, 2), U.dp(this, 18), 0);

        final EditText input = new EditText(this);
        input.setHint(getString(R.string.folder_name_hint));
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        box.addView(input);

        TextView note = new TextView(this);
        note.setText(getString(R.string.folder_name_note));
        note.setTextColor(getColor(R.color.text_dim));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        note.setPadding(0, U.dp(this, 6), 0, 0);
        box.addView(note);

        new AlertDialog.Builder(this)
                .setTitle(R.string.folder_new_title)
                .setView(box)
                .setPositiveButton(R.string.action_create, (d, w) -> {
                    final String name = input.getText().toString().trim();
                    final int color = FOLDER_COLORS[folders.size() % FOLDER_COLORS.length];
                    store.io.execute(() -> {
                        boolean ok = store.addFolder(name, color);
                        if (ok) backToFolderManager();
                        else ui.postDelayed(MainActivity.this::showAddFolder, 150L);
                    });
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void showRenameFolder(final Folder folder) {
        final EditText input = new EditText(this);
        input.setText(folder.name);
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle(R.string.folder_rename_title)
                .setView(input)
                .setPositiveButton(R.string.action_save, (d, w) ->
                        store.io.execute(() -> {
                            if (store.renameFolder(folder, input.getText().toString())) {
                                store.postMessage(getString(R.string.msg_folder_renamed));
                                backToFolderManager();
                            } else {
                                ui.postDelayed(() -> showRenameFolder(folder), 150L);
                            }
                        }))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void showSettings() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(U.dp(this, 16), 0, U.dp(this, 16), U.dp(this, 2));
        scroll.addView(box);

        // ---------------------------------------------------------- capture
        box.addView(sectionHeader(getString(R.string.settings_section_capture)));
        LinearLayout capture = settingCard();
        capture.addView(toggleRow(getString(R.string.settings_auto),
                getString(R.string.settings_auto_sub), store.autoCapture(),
                store::setAutoCapture));
        capture.addView(rowDivider());
        capture.addView(toggleRow(getString(R.string.settings_monitor),
                getString(R.string.settings_monitor_sub), store.monitorEnabled(),
                this::setMonitor));
        box.addView(capture);

        // ------------------------------------------------------ permissions
        box.addView(sectionHeader(getString(R.string.settings_section_permissions)));
        boolean enabled = U.accessibilityEnabled(this);
        LinearLayout perms = settingCard();
        perms.addView(statusRow(getString(R.string.settings_a11y_title),
                enabled ? getString(R.string.settings_a11y_on_short)
                        : getString(R.string.settings_a11y_off_short), enabled));
        perms.addView(rowDivider());
        perms.addView(actionRow(getString(R.string.settings_a11y_button), null,
                getColor(R.color.primary), this::openAccessibilitySettings));
        perms.addView(rowDivider());
        perms.addView(actionRow(getString(R.string.settings_app_button),
                getString(R.string.settings_app_sub), getColor(R.color.text),
                this::openAppSettings));
        perms.addView(hintText(getString(R.string.settings_hint)));
        box.addView(perms);

        // ---------------------------------------------------------- language
        box.addView(sectionHeader(getString(R.string.settings_section_language)));
        LinearLayout langCard = settingCard();
        LinearLayout langRow = new LinearLayout(this);
        langRow.setOrientation(LinearLayout.HORIZONTAL);
        langRow.setGravity(Gravity.CENTER_VERTICAL);
        langRow.setPadding(U.dp(this, 14), U.dp(this, 12), U.dp(this, 12), U.dp(this, 12));
        final String current = LocaleHelper.language(this);
        langRow.addView(chip("English", LocaleHelper.EN.equals(current),
                () -> switchLanguage(LocaleHelper.EN)));
        langRow.addView(chip("Tiếng Việt", LocaleHelper.VI.equals(current),
                () -> switchLanguage(LocaleHelper.VI)));
        langCard.addView(langRow);
        langCard.addView(hintText(getString(R.string.settings_language_hint)));
        box.addView(langCard);

        // -------------------------------------------------------------- data
        box.addView(sectionHeader(getString(R.string.settings_section_data)));
        LinearLayout data = settingCard();
        data.addView(actionRow(getString(R.string.settings_demo),
                getString(R.string.settings_demo_sub), getColor(R.color.text),
                () -> store.io.execute(() -> {
                    int n = store.addSamples(30);
                    store.postMessage(getString(R.string.demo_added, n));
                })));
        data.addView(rowDivider());
        data.addView(actionRow(getString(R.string.settings_clear),
                getString(R.string.settings_clear_sub), getColor(R.color.danger),
                this::confirmClearAll));
        box.addView(data);

        new AlertDialog.Builder(this)
                .setTitle(R.string.settings_title)
                .setView(scroll)
                .setPositiveButton(R.string.action_close, null)
                .show();
    }

    // ---------------------------------------------------- settings components

    private View sectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text.toUpperCase());
        tv.setTextColor(getColor(R.color.primary));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.06f);
        tv.setPadding(U.dp(this, 6), U.dp(this, 14), 0, U.dp(this, 6));
        return tv;
    }

    private LinearLayout settingCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(U.stroked(getColor(R.color.card), getColor(R.color.divider),
                U.dp(this, 14), U.dp(this, 1)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, U.dp(this, 2));
        card.setLayoutParams(lp);
        return card;
    }

    private View rowDivider() {
        View v = new View(this);
        v.setBackgroundColor(getColor(R.color.divider));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(U.dp(this, 0.8f))));
        lp.setMargins(U.dp(this, 14), 0, U.dp(this, 14), 0);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView chevron() {
        TextView tv = new TextView(this);
        tv.setText("\u203A");
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        tv.setTextColor(getColor(R.color.text_dim));
        tv.setPadding(U.dp(this, 8), 0, U.dp(this, 2), 0);
        return tv;
    }

    private View toggleRow(String title, String subtitle, boolean on,
                           final Toggle.OnChange listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(U.dp(this, 14), U.dp(this, 10), U.dp(this, 12), U.dp(this, 10));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        row.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(getColor(R.color.text));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.addView(t);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextColor(getColor(R.color.text_dim));
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        s.setPadding(0, U.dp(this, 2), U.dp(this, 6), 0);
        text.addView(s);

        final Toggle toggle = new Toggle(this, on,
                getColor(R.color.primary),
                U.withAlpha(getColor(R.color.text_dim), 90),
                getColor(R.color.on_primary),
                getColor(R.color.card));
        toggle.setOnChange(listener);
        toggle.setContentDescription(title);
        LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        toggleLp.setMargins(U.dp(this, 8), 0, U.dp(this, 2), 0);
        row.addView(toggle, toggleLp);
        row.setOnClickListener(v -> toggle.performClick());
        return row;
    }

    private View statusRow(String title, String status, boolean on) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(U.dp(this, 14), U.dp(this, 12), U.dp(this, 12), U.dp(this, 12));

        View dot = new View(this);
        dot.setBackground(U.rounded(getColor(on ? R.color.ok : R.color.text_dim), U.dp(this, 4)));
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                U.dp(this, 8), U.dp(this, 8));
        dotLp.setMargins(0, 0, U.dp(this, 12), 0);
        row.addView(dot, dotLp);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(getColor(R.color.text));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(t, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = new TextView(this);
        pill.setText(status);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pill.setTypeface(Typeface.DEFAULT_BOLD);
        pill.setTextColor(getColor(on ? R.color.ok : R.color.text_dim));
        pill.setPadding(U.dp(this, 9), U.dp(this, 4), U.dp(this, 9), U.dp(this, 4));
        pill.setBackground(U.rounded(
                U.withAlpha(getColor(on ? R.color.ok : R.color.text_dim), 26), U.dp(this, 20)));
        row.addView(pill);
        return row;
    }

    private View actionRow(String title, String subtitle, int titleColor, final Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(U.dp(this, 14), U.dp(this, 12), U.dp(this, 12), U.dp(this, 12));

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        row.addView(text, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(titleColor);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        text.addView(t);

        if (subtitle != null) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(getColor(R.color.text_dim));
            s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            s.setPadding(0, U.dp(this, 2), U.dp(this, 6), 0);
            text.addView(s);
        }

        row.addView(chevron());
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private View hintText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(getColor(R.color.text_dim));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setLineSpacing(U.dp(this, 2), 1f);
        tv.setPadding(U.dp(this, 14), U.dp(this, 8), U.dp(this, 14), U.dp(this, 10));
        return tv;
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            toast(getString(R.string.msg_a11y_failed));
        }
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            toast(getString(R.string.msg_app_settings_failed));
        }
    }

    private void switchLanguage(String lang) {
        if (lang.equals(LocaleHelper.language(this))) return;
        LocaleHelper.setLanguage(this, lang);
        recreate();
    }

    private void confirmClearAll() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.clear_title)
                .setMessage(getString(R.string.clear_message))
                .setPositiveButton(R.string.action_delete, (d, w) -> store.io.execute(store::deleteAll))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void setMonitor(boolean on) {
        if (on) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7);
            }
            try {
                startForegroundService(new Intent(this, CaptureService.class));
                store.setMonitorEnabled(true);
                toast(getString(R.string.msg_monitor_on));
            } catch (Throwable t) {
                store.setMonitorEnabled(false);
                toast(getString(R.string.msg_monitor_failed));
            }
        } else {
            try {
                stopService(new Intent(this, CaptureService.class));
            } catch (Throwable ignored) {
            }
            store.setMonitorEnabled(false);
            toast(getString(R.string.msg_monitor_off));
        }
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
