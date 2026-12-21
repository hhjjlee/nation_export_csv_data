package com.ireum.renamer;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.IntentSender;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.ireum.renamer.RenameSession.Row;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class MainActivity extends Activity {
    private static final int FILES = 10, ALBUM = 11, GALLERY = 12, FOLDER = 13, WRITE = 14;
    private Palette.Colors colors = Palette.DAY;
    private int BLUE, PAPER, INK, PALE, MUTED, CARD, ON_BLUE;
    private final Runnable update = this::render;
    private RenameSession session;
    private RenameApplication app;
    private WorkAdapter adapter;
    private TextView count, message, empty;
    private LinearLayout sources, tools, controls, hero;
    private Button settings, language, batch, ai, all, share, clear, primary, other, translate, stop;
    private ProgressBar progress;
    private RenameSession.Activity lastActivity;
    private String checkpoint;
    private boolean externalSave;
    private boolean resumed;

    @Override protected void onCreate(Bundle saved) {
        colors = Palette.apply(this);
        BLUE = colors.accent;
        PAPER = colors.page;
        INK = colors.ink;
        PALE = colors.pale;
        MUTED = colors.muted;
        CARD = colors.card;
        ON_BLUE = colors.onAccent;
        super.onCreate(saved);
        app = (RenameApplication) getApplication();
        session = app.session();
        if (saved != null) {
            checkpoint = saved.getString("save");
            externalSave = saved.getBoolean("external");
            if (PendingSave.restore(this, session, checkpoint)) {
                session.restoreApprovalIndex(saved.getInt("authorizedThrough"));
            }
        }
        LinearLayout root = column();
        root.setBackgroundColor(PAPER);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.addView(toolbar());
        ListView list = new ListView(this);
        list.setPadding(dp(16), 0, dp(16), dp(8));
        list.setClipToPadding(false);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setItemsCanFocus(true);
        list.addHeaderView(header(), null, false);
        adapter = new WorkAdapter(this, session);
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(footer());
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(PAPER);
            WindowInsetsController bars = getWindow().getInsetsController();
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (bars != null) bars.setSystemBarsAppearance(colors.dark ? 0 : mask, mask);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return insets;
            });
            root.requestApplyInsets();
        }
        render();
        if (saved == null) receiveShare(getIntent());
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        session.listener = update;
        lastActivity = null;
        render();
        FolderWatch.schedule(this);
    }

    @Override protected void onPause() {
        resumed = false;
        if (session.listener == update) session.listener = null;
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (externalSave) {
            if (checkpoint == null) checkpoint = PendingSave.save(this, session);
            out.putString("save", checkpoint);
            out.putBoolean("external", true);
            out.putInt("authorizedThrough", session.approvalIndex());
        }
        super.onSaveInstanceState(out);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        receiveShare(intent);
    }

    private void receiveShare(Intent intent) {
        if (FolderWatch.ACTION_OPEN.equals(intent.getAction())) {
            openWatchedPhotos();
            return;
        }
        if (Intent.ACTION_SEND.equals(intent.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()))
            collect(intent, AutoNaming.isAutoShare(intent.getComponent() == null ? null
                    : intent.getComponent().getClassName()));
    }

    /** 폴더 자동 정리 알림을 눌렀을 때: 새 사진을 목록에 올리고 바로 이름을 짓는다. */
    private void openWatchedPhotos() {
        new Thread(() -> {
            List<Uri> photos = FolderWatch.newPhotos(this);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (photos.isEmpty()) {
                    toast("새 사진이 없어요.");
                    return;
                }
                FolderWatch.markSeen(this);
                session.select(photos, Collections.emptyMap(), true);
            });
        }, "folder-watch-open").start();
    }

    private void collect(Intent intent, boolean autoName) {
        Set<Uri> items = new LinkedHashSet<>();
        if (intent.getData() != null) items.add(intent.getData());
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) items.add(clip.getItemAt(i).getUri());
        }
        try {
            Bundle extras = intent.getExtras();
            Object stream = extras == null ? null : extras.get(Intent.EXTRA_STREAM);
            if (stream instanceof Uri) items.add((Uri) stream);
            if (stream instanceof List<?>) {
                for (Object item : (List<?>) stream) if (item instanceof Uri) items.add((Uri) item);
            }
        } catch (RuntimeException ignored) {
            // Some senders only expose readable files in ClipData.
        }
        items.remove(null);
        if (items.isEmpty()) toast("선택한 파일을 불러올 수 없어요.");
        else session.select(items, Collections.emptyMap(), autoName);
    }

    private View toolbar() {
        LinearLayout bar = line();
        pad(bar, 18, 6, 14, 6);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.app_icon);
        bar.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView title = label("이름한글", 20, INK, true);
        pad(title, 10, 0, 0, 0);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        settings = action("설정", BLUE, PAPER, () -> SettingsDialog.show(this, session));
        bar.addView(settings);
        Button help = action("?", INK, CARD, this::help);
        help.setTextSize(19);
        help.setContentDescription("도움말");
        bar.addView(help, new LinearLayout.LayoutParams(dp(48), dp(48)));
        return bar;
    }

    private View header() {
        LinearLayout header = column();
        hero = column();
        hero.setBackground(surface(PALE, 24));
        pad(hero, 22, 22, 22, 22);
        hero.addView(label("파일 이름을\n한국어로", 29, INK, true));
        append(hero, label("사진과 파일을 골라 한 번에 바꿔요.", 14, MUTED, false), 8);
        append(header, hero, 6);
        sources = line();
        equal(sources, action("사진 앨범", ON_BLUE, BLUE, this::album));
        equal(sources, action("갤러리", BLUE, CARD, this::gallery));
        equal(sources, action("파일 선택", BLUE, CARD, this::pickFiles));
        append(header, sources, 12);
        tools = line();
        language = action("", BLUE, PALE, () -> SettingsDialog.language(this, session, null));
        batch = action("일괄 이름 수정", BLUE, PALE, () -> BatchRenameDialog.show(this, session));
        ai = action("내용으로 이름 짓기", BLUE, PALE, this::nameByContent);
        equal(tools, language);
        equal(tools, batch);
        equal(tools, ai);
        append(header, tools, 8);
        LinearLayout heading = line();
        count = label("", 17, INK, true);
        heading.addView(count, new LinearLayout.LayoutParams(0, -2, 1));
        all = action("전체 보기", BLUE, PAPER, () -> {
            session.batchRows.clear();
            session.notice = null;
            session.changed();
        });
        heading.addView(all);
        share = action("완료 공유", BLUE, PAPER, this::share);
        heading.addView(share);
        clear = action("정리", MUTED, PAPER, () -> {
            session.clearDone();
            session.notice = "완료한 항목을 목록에서 정리했어요.";
            session.changed();
        });
        clear.setContentDescription("완료 항목 정리");
        heading.addView(clear);
        heading.setMinimumHeight(dp(52));
        append(header, heading, 8);
        empty = label("사진 앨범에서 날짜별로 고르거나\n갤러리에서 직접 선택하세요.", 15, MUTED, false);
        empty.setGravity(Gravity.CENTER);
        empty.setLineSpacing(dp(4), 1);
        empty.setBackground(surface(CARD, 18));
        pad(empty, 14, 30, 14, 30);
        append(header, empty, 4);
        return header;
    }

    private View footer() {
        LinearLayout root = column();
        pad(root, 16, 8, 16, 12);
        message = label("", 13, MUTED, false);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(message);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setProgressTintList(ColorStateList.valueOf(BLUE));
        append(root, progress, 5);
        translate = action("", BLUE, PALE, null);
        append(root, translate, 6);
        controls = line();
        primary = action("", ON_BLUE, BLUE, null);
        other = action("", BLUE, CARD, null);
        stop = action("작업 중지", INK, CARD, session::stop);
        equal(controls, primary);
        equal(controls, other);
        equal(controls, stop);
        append(root, controls, 6);
        return root;
    }

    private void render() {
        RenameSession.Activity activity = session.activity;
        boolean busy = activity != null;
        if (busy) {
            String status;
            boolean canStop = true;
            switch (activity) {
                case SELECTING: status = "파일을 불러오는 중"; canStop = false; break;
                case CHOOSING_FOLDER: status = "사본을 저장할 폴더를 선택하세요."; canStop = false; break;
                case AUTHORIZING: status = "안드로이드에서 원본 변경을 허용하세요."; canStop = false; break;
                case MODEL_DOWNLOAD: status = "번역 모델을 내려받는 중"; break;
                case MODEL_REMOVAL: status = "모델 삭제 중"; canStop = false; break;
                case TRANSLATING: status = "이름 번역 중"; break;
                case NAMING: status = "사진 내용으로 이름 짓는 중"; break;
                case RENAMING: status = "원본 이름 수정 중"; break;
                default: status = "사본 저장 중";
            }
            String engine = activity == RenameSession.Activity.NAMING && session.namingLabel != null
                    ? "\n이름 짓기: " + session.namingLabel
                    : activity == RenameSession.Activity.TRANSLATING
                    ? "\n번역: " + SettingsDialog.modelLabel(session.engine()) : "";
            message.setText(status + (canStop ? "  " + session.progress + " / " + session.total : "") + engine);
            progress.setIndeterminate(!canStop);
            progress.setMax(session.total);
            progress.setProgress(session.progress);
            visible(stop, canStop);
            visible(controls, canStop);
            visible(primary, false);
            visible(other, false);
            visible(translate, false);
            visible(progress, true);
            visible(message, true);
            if (resumed && session.request != null && !externalSave) launchConsent();
            if (activity == lastActivity) return;
        }
        lastActivity = activity;
        List<Row> scope = session.workRows();
        boolean scoped = !session.batchRows.isEmpty();
        boolean any = !scope.isEmpty();
        visible(hero, !any);
        visible(empty, !any && !busy);
        count.setText((scoped ? "선택한 파일 " : "작업 목록 ") + scope.size() + "개");
        settings.setEnabled(!busy);
        for (int i = 0; i < sources.getChildCount(); i++) sources.getChildAt(i).setEnabled(!busy);
        language.setText("원본 · " + SettingsDialog.displayLanguage(session.language()));
        language.setEnabled(!busy);
        batch.setEnabled(!busy);
        ai.setEnabled(!busy);
        visible(all, scoped && !busy);
        boolean completed = false;
        for (Row row : session.rows) if (row.done) { completed = true; break; }
        visible(clear, completed && !busy);
        visible(share, !busy && !session.completedFiles().isEmpty());
        Map<Row, String> conflicts = busy ? Collections.emptyMap() : session.conflicts(scope);
        adapter.update(new ArrayList<>(scope), session.copyMode() ? Collections.emptyMap() : conflicts);
        List<Row> changes = new ArrayList<>();
        List<Row> copies = new ArrayList<>();
        List<Row> waiting = new ArrayList<>();
        for (Row row : scope) {
            if (!row.canEdit()) continue;
            if (row.proposedStem == null) waiting.add(row);
            else {
                copies.add(row);
                if (row.hasChange() && row.supportsRename() && !conflicts.containsKey(row)) changes.add(row);
            }
        }
        visible(tools, !waiting.isEmpty() || !copies.isEmpty());
        if (busy) return;
        visible(progress, false);
        visible(stop, false);
        visible(controls, true);
        visible(primary, true);
        boolean ready = !copies.isEmpty();
        boolean copyFirst = session.copyMode() || changes.isEmpty();
        visible(other, !changes.isEmpty());
        visible(translate, ready && !waiting.isEmpty());
        String translatorName = SettingsDialog.modelLabel(session.engine());
        String translateLabel = waiting.size() + "개 번역 · " + translatorName;
        Runnable translating = () -> session.translate(waiting, session.language());
        bind(translate, translateLabel, translating);
        String hint = session.notice;
        if (ready) {
            Button original = copyFirst ? other : primary;
            Button copy = copyFirst ? primary : other;
            bind(original, changes.size() + "개 원본 이름 수정", () -> session.rename(changes));
            bind(copy, copies.size() + "개 사본 저장", () -> chooseFolder(copies));
            if (hint == null) hint = copyFirst ? "사본을 저장할 하위 폴더를 골라 주세요." : "새 이름을 확인한 뒤 적용하세요.";
            if (!session.copyMode() && !conflicts.isEmpty()) hint = "같은 폴더에서 겹치는 이름을 수정하세요.";
            if (changes.isEmpty() && !session.copyMode() && conflicts.isEmpty()) {
                boolean unchanged = true;
                for (Row row : copies) if (row.hasChange()) { unchanged = false; break; }
                if (unchanged) hint = "원본과 같은 이름이에요. 이름을 수정하거나 사본을 저장하세요.";
            }
        } else if (!waiting.isEmpty()) {
            bind(primary, translateLabel, translating);
            if (hint == null) hint = "번역하거나 일괄 이름 수정으로 직접 입력하세요.";
        } else {
            bind(primary, "사진 앨범 열기", this::album);
        }
        message.setText(hint);
        visible(message, hint != null);
    }

    /** 사진 내용을 보고 이름 짓기. 키가 없으면 키 입력부터 하고, 보내기 전에 몇 장을 어디로 보내는지 매번 확인한다. */
    private void nameByContent() {
        AiProvider provider = session.aiProvider();
        if (!session.hasAiKey(provider)) {
            SettingsDialog.aiKey(this, session, provider, this::nameByContent);
            return;
        }
        List<Row> targets = session.contentTargets();
        if (targets.isEmpty()) {
            toast("이름을 지을 사진이 없어요. 직접 넣은 이름과 이미 AI가 지은 이름은 건너뛰어요.");
            return;
        }
        boolean first = !session.aiConsent();
        String text = "사진 " + targets.size() + "장을 줄여서 " + provider.fullName + "로 보내 이름을 지어요."
                + (first ? "\n\n사진 내용이 " + provider.toCompany + " 전송돼요. 개인정보나 민감한 문서가 담긴 사진은 빼고 보내세요. "
                + "원본 사진은 바뀌지 않고, 지은 이름은 미리보기에서 확인한 뒤 적용해요. 요금은 입력한 키의 "
                + provider.company + " 계정에 청구될 수 있어요." : "");
        new android.app.AlertDialog.Builder(this)
                .setTitle(first ? "사진을 " + provider.toCompany + " 보내도 될까요?" : "내용으로 이름 짓기 · " + provider.label)
                .setMessage(text)
                .setNegativeButton("취소", null)
                .setPositiveButton(first ? "동의하고 보내기" : "보내기", (dialog, which) -> {
                    session.setAiConsent(provider, true);
                    session.nameByContent(targets, provider);
                }).show();
    }

    @Override protected void onDestroy() {
        if (adapter != null) adapter.close();
        super.onDestroy();
    }

    private void launchConsent() {
        PendingIntent intent = session.request;
        session.request = null;
        externalSave = true;
        try {
            startIntentSenderForResult(intent.getIntentSender(), WRITE, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | RuntimeException e) {
            externalSave = false;
            session.mediaApproval(false);
            toast("권한 화면을 열 수 없어요. 파일 선택기에서 원본을 다시 고르세요.");
        }
    }

    private void album() {
        startActivityForResult(new Intent(this, AlbumActivity.class), ALBUM);
    }

    private void gallery() {
        for (String pkg : new String[]{"com.sec.android.gallery3d", "com.samsung.android.gallery3d"}) {
            for (String action : new String[]{Intent.ACTION_GET_CONTENT, Intent.ACTION_PICK}) {
                Intent intent = new Intent(action).setPackage(pkg);
                if (Intent.ACTION_PICK.equals(action))
                    intent.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
                else intent.setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                try {
                    startActivityForResult(intent, GALLERY);
                    return;
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    // Samsung versions expose different picker actions.
                }
            }
        }
        documents("image/*");
    }

    void pickFiles() { documents("*/*"); }

    private void documents(String mime) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType(mime)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            startActivityForResult(intent, FILES);
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("이 기기에서는 파일 선택기를 열 수 없어요. 다른 앱에서 이름한글 앨범으로 공유하세요.");
        }
    }

    private void chooseFolder(List<Row> copies) {
        if (!session.chooseFolder(copies)) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        externalSave = true;
        try {
            startActivityForResult(intent, FOLDER);
        } catch (RuntimeException e) {
            externalSave = false;
            session.folderResult(null, "폴더 선택기를 열 수 없어요. 시스템 파일 앱을 확인하세요.");
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == WRITE || code == FOLDER) {
            externalSave = false;
            PendingSave.discard(this, checkpoint);
            checkpoint = null;
            if (session.pending == null) {
                toast("작업 정보를 불러올 수 없어요. 파일을 다시 선택해 주세요.");
                return;
            }
            if (code == WRITE) {
                session.mediaApproval(result == RESULT_OK);
                return;
            }
            Uri folder = data == null ? null : data.getData();
            if (result != RESULT_OK) {
                session.folderResult(null, "사본 저장을 취소했어요.");
            } else if (folder == null || !"content".equals(folder.getScheme())
                    || (Build.VERSION.SDK_INT >= 24 && !DocumentsContract.isTreeUri(folder))) {
                session.folderResult(null, "저장 가능한 하위 폴더를 선택하세요.");
            } else {
                session.folderResult(folder, null);
            }
        } else if (code == ALBUM) {
            if (result == RESULT_FIRST_USER) gallery();
            else if (result == RESULT_OK) app.importAlbumSelection();
        } else if ((code == FILES || code == GALLERY) && result == RESULT_OK && data != null) {
            collect(data, false);
        }
    }

    private void share() {
        ArrayList<Uri> uris = new ArrayList<>(session.completedFiles());
        if (uris.isEmpty()) return;
        if (uris.size() > 500) {
            toast("공유할 파일이 많아요. 갤러리에서 나눠서 공유하세요.");
            return;
        }
        boolean multi = uris.size() > 1;
        Intent send = new Intent(multi ? Intent.ACTION_SEND_MULTIPLE : Intent.ACTION_SEND);
        send.setType("*/*");
        if (multi) send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        else send.putExtra(Intent.EXTRA_STREAM, uris.get(0));
        ClipData clip = ClipData.newRawUri("완료한 파일", uris.get(0));
        for (int i = 1; i < uris.size(); i++) clip.addItem(new ClipData.Item(uris.get(i)));
        send.setClipData(clip);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "완료한 파일 공유"));
        } catch (RuntimeException e) {
            toast("공유할 수 없어요. 저장한 폴더에서 파일을 다시 확인하세요.");
        }
    }

    private void help() {
        new AlertDialog.Builder(this).setTitle("사용 방법").setMessage(
                "사진 앨범에서 목록, 썸네일, 자세히 보기를 선택할 수 있어요. 갤러리는 삼성 갤러리를 우선 열어요.\n\n"
                + "파일 여러 개를 고른 뒤 번역하거나 일괄 이름 수정에서 공통 이름과 번호를 미리 보세요. 확장자는 유지돼요.\n\n"
                + "원본 이름 수정은 안드로이드의 변경 허용이 필요할 수 있어요. 읽기 전용 사진은 사진 앨범이나 파일 선택기에서 원본을 다시 골라 주세요.\n\n"
                + "사본 저장은 쓰기 가능한 하위 폴더를 고르세요. 이름이 겹치면 번호가 붙어요.\n\n"
                + "권한과 폴더 선택을 마치면 앱을 벗어나도 작업이 계속돼요. 설정에서 작업 알림을 켤 수 있어요.\n\n"
                + "번역은 기기에서 처리해요. 모델을 처음 받을 때 인터넷 연결이 필요해요.")
                .setPositiveButton("확인", null).show();
    }

    private void bind(Button button, String text, Runnable task) {
        button.setText(text);
        button.setOnClickListener(view -> task.run());
    }

    private Button action(String text, int color, int fill, Runnable task) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{colors.disabledText, color}));
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setStateListAnimator(null);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.ripple), surface(fill, 14), null));
        pad(button, 7, 6, 7, 6);
        if (task == null) button.setText(text);
        else bind(button, text, task);
        return button;
    }

    private void equal(LinearLayout row, View item) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) params.leftMargin = dp(7);
        row.addView(item, params);
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private LinearLayout line() {
        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    private void append(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        parent.addView(child, params);
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private void visible(View view, boolean show) { view.setVisibility(show ? View.VISIBLE : View.GONE); }
    private void pad(View view, int left, int top, int right, int bottom) {
        view.setPadding(dp(left), dp(top), dp(right), dp(bottom));
    }
    private void toast(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }
    void toastText(String text) { toast(text); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
