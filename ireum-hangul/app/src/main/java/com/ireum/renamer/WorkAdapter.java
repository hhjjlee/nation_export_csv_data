package com.ireum.renamer;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.ireum.renamer.RenameSession.Row;

final class WorkAdapter extends BaseAdapter {
    private static final int CARD = 0;
    private static final int COMPACT = 1;
    private static final int COMPARE = 2;
    private final Palette.Colors colors;
    private final int INK, MUTED, BLUE, RED, GREEN, LINE;

    private final MainActivity owner;
    private final RenameSession session;
    private List<Row> rows = Collections.emptyList();
    private Map<Row, String> conflicts = Collections.emptyMap();
    private int style;
    private boolean copyMode;

    WorkAdapter(MainActivity owner, RenameSession session) {
        this.owner = owner;
        this.session = session;
        colors = Palette.of(owner);
        INK = colors.ink;
        MUTED = colors.muted;
        BLUE = colors.accent;
        RED = colors.red;
        GREEN = colors.green;
        LINE = colors.line;
    }

    void update(List<Row> rows, Map<Row, String> conflicts) {
        this.rows = rows;
        this.conflicts = conflicts;
        int preferred = session.prefs.getInt("list_style", CARD);
        style = preferred == COMPACT || preferred == COMPARE ? preferred : CARD;
        copyMode = session.prefs.getBoolean("copy", false);
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Row getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public int getViewTypeCount() { return 3; }
    @Override public int getItemViewType(int position) { return style; }

    @Override
    public View getView(int position, View recycled, ViewGroup parent) {
        FileView view = recycled instanceof FileView ? (FileView) recycled : new FileView(style);
        view.bind(getItem(position));
        return view;
    }

    private final class FileView extends LinearLayout {
        private final int layout;
        private final TextView status;
        private final TextView original;
        private final TextView newLabel;
        private final TextView proposed;
        private final TextView source;
        private final TextView note;
        private final Button action;
        private final LinearLayout after;
        private Button edit;
        private Button language;
        private Button retry;
        private Row row;

        FileView(int layout) {
            super(owner);
            this.layout = layout;
            setOrientation(VERTICAL);
            boolean compact = layout == COMPACT;
            boolean compare = layout == COMPARE;
            boolean sideBySide = compare && owner.getResources().getConfiguration().screenWidthDp >= 350
                    && owner.getResources().getConfiguration().fontScale <= 1.25f;
            LinearLayout card = column();
            card.setBackground(surface(colors.card, compact ? 0 : 16, !compact));
            int inset = dp(compact ? 10 : 14);
            card.setPadding(inset, dp(compact ? 5 : 8), dp(8), dp(compact ? 5 : 8));
            addView(card, new LayoutParams(-1, -2));
            if (compact) {
                View divider = new View(owner);
                divider.setBackgroundColor(LINE);
                addView(divider, new LayoutParams(-1, dp(1)));
            } else {
                setPadding(0, 0, 0, dp(9));
            }

            LinearLayout heading = line();
            LinearLayout names = column();
            status = text(12, BLUE, true);
            original = text(compact || compare ? 14 : 16, INK, !compare);
            if (!compare) {
                original.setMaxLines(compact ? 2 : 3);
                original.setEllipsize(TextUtils.TruncateAt.END);
            }
            if (compact) {
                names.addView(original);
            }
            names.addView(status);
            if (layout == CARD) {
                append(names, original, 3);
            }
            heading.addView(names, new LayoutParams(0, -2, 1));
            action = button(compact ? "⋮" : "×", MUTED);
            action.setTextSize(22);
            action.setOnClickListener(view -> {
                if (compact) {
                    showActions(view, row);
                } else {
                    session.remove(row);
                }
            });
            heading.addView(action, new LayoutParams(dp(48), dp(48)));
            card.addView(heading);

            after = column();
            newLabel = text(11, BLUE, true);
            after.addView(newLabel);
            proposed = text(compact || compare ? 14 : 15, INK, true);
            append(after, proposed, 2);
            source = text(11, MUTED, false);
            source.setText("Google 번역 제공");
            append(after, source, 3);
            if (!compact) {
                panel(after, colors.soft);
            }
            if (compare) {
                LinearLayout pair = sideBySide ? line() : column();
                pair.setGravity(Gravity.TOP);
                pair.setBaselineAligned(false);
                LinearLayout before = column();
                panel(before, colors.before);
                TextView title = text(11, MUTED, true);
                title.setText("변경 전");
                before.addView(title);
                append(before, original, 2);
                if (sideBySide) {
                    pair.addView(before, new LayoutParams(0, -2, 1));
                    LayoutParams next = new LayoutParams(0, -2, 1);
                    next.leftMargin = dp(7);
                    pair.addView(after, next);
                } else {
                    pair.addView(before);
                    append(pair, after, 6);
                }
                card.addView(pair);
            } else {
                append(compact ? names : card, after, compact ? 4 : 7);
            }

            note = text(13, MUTED, false);
            append(card, note, 6);
            if (!compact) {
                LinearLayout controls = line();
                controls.setGravity(Gravity.END);
                retry = button("원본 재시도", BLUE);
                retry.setOnClickListener(view -> {
                    if (row.preferCopy && (row.document.canRename || row.mediaUri != null)) {
                        session.retryOriginal(row);
                    } else {
                        owner.pickFiles();
                    }
                });
                language = button("원본 언어", BLUE);
                language.setOnClickListener(view -> SettingsDialog.language(owner, session, row));
                edit = button("이름 수정", BLUE);
                edit.setOnClickListener(view -> {
                    if (row.canEdit()) {
                        editName(row);
                    } else {
                        owner.pickFiles();
                    }
                });
                controls.addView(retry);
                controls.addView(language);
                controls.addView(edit);
                append(card, controls, 2);
            }
        }

        void bind(Row current) {
            row = current;
            boolean busy = session.activity != null;
            boolean canEdit = row.canEdit();
            boolean canRetry = row.preferCopy && (row.document.canRename || row.mediaUri != null);
            String originalName = row.originalName == null ? "이름을 읽을 수 없는 파일" : row.originalName;
            String next = row.done ? row.document.name : row.proposedName();
            String error = copyMode || row.done ? null : conflicts.get(row);
            if (error == null) {
                error = row.error;
            }
            if (error == null && !canEdit && !row.done) {
                error = row.document.error;
            }
            boolean copyOnly = canEdit && !row.supportsRename();
            if (row.done) {
                status.setText(row.savedCopy ? "사본 저장 완료" : "이름 수정 완료");
                status.setTextColor(GREEN);
            } else if (!canEdit || error != null) {
                status.setText("확인 필요");
                status.setTextColor(RED);
            } else if (next == null) {
                status.setText("번역 대기");
                status.setTextColor(MUTED);
            } else if (copyOnly || copyMode) {
                status.setText("사본 저장 대기");
                status.setTextColor(BLUE);
            } else {
                status.setText(row.hasChange() ? "적용 대기" : "이름 유지");
                status.setTextColor(row.hasChange() ? BLUE : MUTED);
            }
            original.setText(originalName);
            newLabel.setText(row.savedCopy ? "저장된 이름" : layout == COMPARE ? "변경 후" : "새 이름");
            proposed.setText(next);
            after.setVisibility(next == null ? GONE : VISIBLE);
            source.setVisibility(row.google ? VISIBLE : GONE);
            String message = error;
            if (message == null && copyOnly && !copyMode) {
                message = "사본을 저장하거나 파일 선택기에서 원본을 다시 고르세요.";
            }
            note.setText(message);
            note.setTextColor(error != null && !row.done ? RED : MUTED);
            note.setVisibility(message == null ? GONE : VISIBLE);
            action.setEnabled(!busy);
            action.setContentDescription(originalName + (layout == COMPACT ? " 작업 메뉴" : " 목록에서 빼기"));
            if (layout != COMPACT) {
                edit.setVisibility(row.done ? GONE : VISIBLE);
                edit.setText(canEdit ? "이름 수정" : "파일 다시 선택");
                edit.setContentDescription(originalName + " " + edit.getText());
                edit.setEnabled(!busy);
                language.setVisibility(canEdit ? VISIBLE : GONE);
                language.setEnabled(!busy);
                retry.setText(canRetry ? "원본 재시도" : "다시 선택");
                retry.setVisibility(canEdit && (canRetry || copyOnly) ? VISIBLE : GONE);
                retry.setEnabled(!busy);
            }
        }
    }

    private void showActions(View anchor, Row row) {
        PopupMenu menu = new PopupMenu(owner, anchor);
        if (row.canEdit()) {
            action(menu, "이름 수정", () -> editName(row));
            action(menu, "원본 언어", () -> SettingsDialog.language(owner, session, row));
            if (row.preferCopy && (row.document.canRename || row.mediaUri != null)) {
                action(menu, "원본 재시도", () -> session.retryOriginal(row));
            }
        }
        if (!row.done && !row.supportsRename()) {
            action(menu, "파일 다시 선택", owner::pickFiles);
        }
        action(menu, "목록에서 빼기", () -> session.remove(row));
        menu.show();
    }

    private void action(PopupMenu menu, String label, Runnable task) {
        menu.getMenu().add(label).setOnMenuItemClickListener(item -> {
            if (session.activity == null) {
                task.run();
            }
            return true;
        });
    }

    private void editName(Row row) {
        ScrollView scroll = new ScrollView(owner);
        LinearLayout body = column();
        body.setPadding(dp(22), dp(10), dp(22), dp(6));
        scroll.addView(body);
        TextView original = text(14, MUTED, false);
        original.setText("원래 이름 · " + row.originalName);
        body.addView(original);

        EditText input = new EditText(owner);
        input.setSingleLine(true);
        input.setHint("새 이름");
        input.setImeOptions(EditorInfo.IME_ACTION_DONE);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setText(row.proposedStem == null ? FilenameRules.stem(row.originalName) : row.proposedStem);
        input.setSelectAllOnFocus(true);
        append(body, input, 10);
        TextView preview = text(14, BLUE, true);
        append(body, preview, 6);
        CheckBox remember = new CheckBox(owner);
        remember.setMinHeight(dp(48));
        remember.setText("수정본 기억");
        remember.setChecked(row.remember);
        append(body, remember, 8);
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle("이름 수정")
                .setView(scroll)
                .setNegativeButton("취소", null)
                .setPositiveButton("미리보기 적용", null)
                .create();
        String extension = row.extension();
        dialog.setOnShowListener(ignored -> {
            Button apply = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Runnable validate = () -> {
                String value = input.getText().toString().trim();
                String problem = FilenameRules.validationError(value, extension);
                apply.setEnabled(problem == null);
                preview.setTextColor(problem == null ? BLUE : RED);
                preview.setText(problem == null ? FilenameRules.completeName(value, extension) : problem);
            };
            input.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable value) { validate.run(); }
            });
            validate.run();
            apply.setOnClickListener(view -> {
                if (session.activity == null && row.canEdit()) {
                    session.edit(row, input.getText().toString().trim(), remember.isChecked());
                    dialog.dismiss();
                }
            });
        });
        dialog.show();
    }

    private TextView text(int size, int color, boolean bold) {
        TextView view = new TextView(owner);
        view.setTextColor(color);
        view.setTextSize(size);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private Button button(String label, int color) {
        Button button = new Button(owner, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextColor(color);
        button.setTextSize(13);
        button.setMinimumWidth(dp(48));
        button.setMinWidth(dp(48));
        button.setMinHeight(dp(48));
        button.setPadding(dp(8), 0, dp(8), 0);
        return button;
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(owner);
        box.setOrientation(LinearLayout.VERTICAL);
        return box;
    }

    private LinearLayout line() {
        LinearLayout box = new LinearLayout(owner);
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    private void panel(LinearLayout box, int fill) {
        box.setBackground(surface(fill, 9, false));
        box.setPadding(dp(9), dp(7), dp(9), dp(7));
    }

    private GradientDrawable surface(int fill, int radius, boolean stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke) {
            shape.setStroke(dp(1), LINE);
        }
        return shape;
    }

    private void append(LinearLayout box, View view, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(gap);
        box.addView(view, params);
    }

    private int dp(int units) {
        return Math.round(units * owner.getResources().getDisplayMetrics().density);
    }
}
