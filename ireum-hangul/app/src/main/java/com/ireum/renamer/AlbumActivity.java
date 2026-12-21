package com.ireum.renamer;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ireum.renamer.AlbumGrid.Mode;
import com.ireum.renamer.AlbumLibrary.Album;
import com.ireum.renamer.AlbumLibrary.Photo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class AlbumActivity extends Activity {
    private static final int ACCESS = 11;
    private Palette.Colors colors = Palette.DAY;
    private int PAGE, BLUE, INK, MUTED, LINE, PALE;

    private static final class State {
        AlbumLibrary library;
        Album album;
        final Set<Photo> selected = new HashSet<>();
        int first;
        boolean asked;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private State state;
    private CancellationSignal loading;
    private boolean reloadOnReturn;
    private boolean checkingPermission;
    private Mode mode = Mode.THUMBNAIL;
    private AlbumGrid grid;
    private LinearLayout controls;
    private LinearLayout modes;
    private LinearLayout chips;
    private HorizontalScrollView albums;
    private TextView selectAll;
    private TextView range;
    private TextView hint;
    private TextView expandAccess;
    private TextView status;
    private TextView retry;
    private TextView done;

    @Override protected void onCreate(Bundle saved) {
        colors = Palette.apply(this);
        PAGE = colors.page;
        BLUE = colors.accent;
        INK = colors.ink;
        MUTED = colors.muted;
        LINE = colors.line;
        PALE = colors.pale;
        super.onCreate(saved);
        Object retained = getLastNonConfigurationInstance();
        state = retained instanceof State ? (State) retained : new State();
        String stored = getPreferences(MODE_PRIVATE).getString("album_mode", mode.name());
        for (Mode option : Mode.values()) {
            if (option.name().equals(stored)) {
                mode = option;
            }
        }
        setContentView(screen());
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController bars = getWindow().getInsetsController();
            if (bars != null) {
                int dark = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                bars.setSystemBarsAppearance(colors.dark ? 0 : dark, dark);
            }
        }
        if (canRead()) {
            if (state.library != null) {
                showLibrary();
            } else {
                load();
            }
        } else if (state.asked) {
            accessNeeded();
        } else {
            requestPhotos();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (reloadOnReturn && !checkingPermission) {
            reloadOnReturn = false;
            if (canRead()) {
                load();
            } else {
                accessNeeded();
            }
        } else if (!checkingPermission && !canRead()) {
            accessNeeded();
        }
    }

    @Override protected void onPause() {
        grid.finishDrag();
        super.onPause();
    }

    @Override protected void onStop() {
        super.onStop();
        // Android 14 can revoke individual photo grants while the app is away.
        if (!checkingPermission && state.library != null) {
            state.first = grid.firstPhoto();
            reloadOnReturn = true;
        }
    }

    @Override public Object onRetainNonConfigurationInstance() {
        state.first = grid.firstPhoto();
        return state;
    }

    @Override protected void onDestroy() {
        if (loading != null) {
            loading.cancel();
        }
        worker.shutdownNow();
        grid.close();
        super.onDestroy();
    }

    private boolean fullAccess() {
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean canRead() {
        return fullAccess() || (Build.VERSION.SDK_INT >= 34
                && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                == PackageManager.PERMISSION_GRANTED);
    }

    private void requestPhotos() {
        state.asked = true;
        checkingPermission = true;
        String[] permissions;
        if (Build.VERSION.SDK_INT >= 34) {
            permissions = new String[]{Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED};
        } else if (Build.VERSION.SDK_INT >= 33) {
            permissions = new String[]{Manifest.permission.READ_MEDIA_IMAGES};
        } else {
            permissions = new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
        }
        requestPermissions(permissions, ACCESS);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == ACCESS) {
            checkingPermission = false;
            if (canRead()) {
                load();
            } else {
                accessNeeded();
            }
        }
    }

    private void accessNeeded() {
        if (loading != null) {
            loading.cancel();
            loading = null;
        }
        state.library = null;
        state.album = null;
        state.selected.clear();
        String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (shouldShowRequestPermissionRationale(permission)) {
            showStatus("사진 접근을 허용하면 앨범별로 사진을 고를 수 있어요.", "사진 접근 허용", this::requestPhotos);
        } else {
            showStatus("앨범을 보려면 앱 권한에서 사진 접근을 허용하세요.\n갤러리에서 직접 고를 수도 있어요.",
                    "앱 권한 설정", () -> {
                        reloadOnReturn = true;
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", getPackageName(), null)));
                    });
        }
    }

    private void load() {
        if (loading != null) {
            loading.cancel();
        }
        CancellationSignal stop = new CancellationSignal();
        loading = stop;
        showStatus("사진을 불러오고 있어요.", null, null);
        Set<Uri> priorSelection = new HashSet<>();
        for (Photo photo : state.selected) {
            priorSelection.add(photo.uri());
        }
        String priorAlbum = state.album == null ? "" : state.album.key;
        worker.execute(() -> {
            try {
                AlbumLibrary library = AlbumLibrary.read(getContentResolver(), stop);
                List<Photo> restored = new ArrayList<>();
                if (!priorSelection.isEmpty()) {
                    for (Photo photo : library.all.photos) {
                        if (priorSelection.contains(photo.uri())) {
                            restored.add(photo);
                        }
                    }
                }
                runOnUiThread(() -> {
                    if (loading != stop || stop.isCanceled()) {
                        return;
                    }
                    loading = null;
                    state.library = library;
                    state.selected.clear();
                    state.selected.addAll(restored);
                    state.album = library.all;
                    for (Album album : library.albums) {
                        if (priorAlbum.equals(album.key)) {
                            state.album = album;
                            break;
                        }
                    }
                    showLibrary();
                });
            } catch (OperationCanceledException ignored) {
                // A new query or configuration change takes over.
            } catch (RuntimeException error) {
                runOnUiThread(() -> {
                    if (loading == stop && !stop.isCanceled()) {
                        loading = null;
                        showStatus("사진을 불러오지 못했어요. 갤러리에서 직접 고를 수도 있어요.", "다시 시도", this::load);
                    }
                });
            }
        });
    }

    private View screen() {
        LinearLayout root = group(true);
        root.setBackgroundColor(PAGE);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
        }
        LinearLayout top = group(false);
        top.setPadding(dp(6), 0, dp(10), 0);
        TextView back = action("‹", this::finish);
        back.setTextSize(30);
        back.setTextColor(INK);
        back.setContentDescription("뒤로");
        top.addView(back, new LinearLayout.LayoutParams(dp(48), dp(50)));
        top.addView(label("사진 선택", 21, INK, true), new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(action("갤러리에서 선택", () -> {
            setResult(RESULT_FIRST_USER);
            finish();
        }));
        root.addView(top, new LinearLayout.LayoutParams(-1, -2));

        controls = group(true);
        LinearLayout choices = group(false);
        choices.setPadding(dp(16), dp(3), dp(16), dp(6));
        modes = group(false);
        modes.setBackground(surface(colors.track, 14, 0));
        modes.setPadding(dp(3), dp(3), dp(3), dp(3));
        for (Mode option : Mode.values()) {
            TextView tab = action(option.label, () -> {
                if (mode != option) {
                    mode = option;
                    getPreferences(MODE_PRIVATE).edit().putString("album_mode", mode.name()).apply();
                    highlightMode();
                    grid.display(state.album, mode, grid.firstPhoto());
                }
            });
            tab.setMinHeight(dp(42));
            modes.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
        }
        highlightMode();
        choices.addView(modes, new LinearLayout.LayoutParams(-1, -2));
        controls.addView(choices);
        albums = new HorizontalScrollView(this);
        albums.setHorizontalScrollBarEnabled(false);
        chips = group(false);
        chips.setPadding(dp(16), 0, dp(8), 0);
        albums.addView(chips);
        controls.addView(albums, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout tools = group(false);
        tools.setPadding(dp(8), 0, dp(14), 0);
        selectAll = action("전체 선택", () -> grid.toggleAll());
        range = action("범위 선택", () -> grid.toggleRange());
        tools.addView(selectAll);
        tools.addView(range);
        hint = label("", 12, MUTED, false);
        hint.setGravity(Gravity.END);
        tools.addView(hint, new LinearLayout.LayoutParams(0, -2, 1));
        controls.addView(tools);
        controls.setVisibility(View.GONE);
        root.addView(controls);
        expandAccess = action("선택한 사진만 표시 중 · 접근할 사진 추가", this::requestPhotos);
        expandAccess.setVisibility(View.GONE);
        root.addView(expandAccess, new LinearLayout.LayoutParams(-1, -2));

        grid = new AlbumGrid(this, state.selected, this::updateSelection);
        grid.setVisibility(View.GONE);
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        status = label("사진 접근 권한을 확인하고 있어요.", 16, MUTED, false);
        status.setPadding(dp(24), dp(10), dp(24), dp(10));
        status.setGravity(Gravity.CENTER);
        root.addView(status, new LinearLayout.LayoutParams(-1, 0, 1));
        retry = action("", () -> { });
        retry.setVisibility(View.GONE);
        root.addView(retry, new LinearLayout.LayoutParams(-1, -2));
        done = action("사진을 선택하세요", this::submit);
        done.setTextSize(16);
        done.setMinHeight(dp(52));
        done.setVisibility(View.GONE);
        LinearLayout.LayoutParams bottom = new LinearLayout.LayoutParams(-1, -2);
        bottom.setMargins(dp(16), dp(8), dp(16), dp(12));
        root.addView(done, bottom);
        return root;
    }

    private void highlightMode() {
        for (int index = 0; index < modes.getChildCount(); index++) {
            TextView tab = (TextView) modes.getChildAt(index);
            boolean current = index == mode.ordinal();
            tab.setSelected(current);
            tab.setBackground(current ? surface(colors.card, 11, 0) : null);
            tab.setTextColor(current ? BLUE : MUTED);
        }
    }

    private void showStatus(String message, String retryText, Runnable callback) {
        controls.setVisibility(View.GONE);
        grid.setVisibility(View.GONE);
        done.setVisibility(View.GONE);
        expandAccess.setVisibility(View.GONE);
        status.setVisibility(View.VISIBLE);
        status.setText(message);
        retry.setVisibility(callback == null ? View.GONE : View.VISIBLE);
        retry.setText(retryText);
        retry.setOnClickListener(callback == null ? null : view -> callback.run());
    }

    private void showLibrary() {
        if (state.library.all.photos.isEmpty()) {
            if (fullAccess()) {
                showStatus("기기에서 볼 수 있는 사진이 없어요.", "다시 불러오기", this::load);
            } else {
                showStatus("볼 수 있는 사진을 추가해 주세요.", "사진 추가 허용", this::requestPhotos);
            }
            return;
        }
        status.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        controls.setVisibility(View.VISIBLE);
        grid.setVisibility(View.VISIBLE);
        done.setVisibility(View.VISIBLE);
        expandAccess.setVisibility(fullAccess() ? View.GONE : View.VISIBLE);
        chips.removeAllViews();
        for (Album album : state.library.albums) {
            TextView chip = action(album.title + "  " + album.photos.size(), () -> {
                if (state.album != album) {
                    state.album = album;
                    highlightAlbum();
                    grid.display(album, mode, 0);
                }
            });
            chip.setPadding(dp(13), dp(8), dp(13), dp(8));
            chip.setMinHeight(dp(42));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
            size.rightMargin = dp(7);
            chips.addView(chip, size);
        }
        highlightAlbum();
        grid.display(state.album, mode, state.first);
        state.first = 0;
    }

    private void highlightAlbum() {
        for (int index = 0; index < chips.getChildCount(); index++) {
            TextView chip = (TextView) chips.getChildAt(index);
            boolean current = state.library.albums.get(index) == state.album;
            chip.setSelected(current);
            chip.setTextColor(current ? colors.onAccent : INK);
            chip.setBackground(surface(current ? BLUE : colors.card, 14, current ? BLUE : LINE));
            if (current) {
                chip.post(() -> albums.smoothScrollTo(Math.max(0, chip.getLeft() - dp(16)), 0));
            }
        }
    }

    private void updateSelection() {
        selectAll.setText(grid.allSelected() ? "전체 해제" : "전체 선택");
        range.setText(grid.inRangeMode() ? "범위 취소" : "범위 선택");
        hint.setText(grid.selectionHint());
        boolean enabled = !state.selected.isEmpty();
        done.setEnabled(enabled);
        done.setText(enabled ? state.selected.size() + "장 작업 목록에 추가" : "사진을 선택하세요");
        done.setBackground(surface(enabled ? BLUE : colors.disabled, 16, 0));
        done.setTextColor(enabled ? colors.onAccent : MUTED);
    }

    private void submit() {
        if (state.selected.isEmpty()) {
            return;
        }
        List<Uri> result = new ArrayList<>(state.selected.size());
        Map<Uri, String> names = new HashMap<>();
        for (Photo photo : state.library.all.photos) {
            if (state.selected.contains(photo)) {
                Uri uri = photo.uri();
                result.add(uri);
                names.put(uri, photo.name);
            }
        }
        ((RenameApplication) getApplication()).setAlbumSelection(result, names);
        setResult(RESULT_OK);
        finish();
    }

    private LinearLayout group(boolean vertical) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(vertical ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        if (!vertical) {
            view.setGravity(Gravity.CENTER_VERTICAL);
        }
        return view;
    }

    private TextView action(String value, Runnable action) {
        TextView view = label(value, 14, BLUE, true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(9), dp(5), dp(9), dp(5));
        view.setMinHeight(dp(48));
        view.setFocusable(true);
        view.setOnClickListener(v -> action.run());
        return view;
    }

    private TextView label(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private GradientDrawable surface(int fill, int radius, int line) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(radius));
        shape.setColor(fill);
        if (line != 0) {
            shape.setStroke(dp(1), line);
        }
        return shape;
    }

    private int dp(int units) {
        return Math.round(units * getResources().getDisplayMetrics().density);
    }
}
