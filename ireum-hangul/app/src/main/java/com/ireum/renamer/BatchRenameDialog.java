package com.ireum.renamer;

import android.app.Activity;
import android.app.AlertDialog;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BatchRenameDialog {
    private final Activity activity;
    private final RenameSession session;
    private final List<RenameSession.Row> files;
    private final Set<RenameSession.Row> checked;
    private final Map<RenameSession.Row, String> previews = new HashMap<>();
    private final FileChoices choices = new FileChoices();
    private final EditText baseName;
    private final TextView error;
    private final CheckBox selectAll;
    private final AlertDialog dialog;
    private final Runnable refresh = this::updatePreview;
    private List<RenameSession.Row> pending = Collections.emptyList();

    static void show(Activity activity, RenameSession session) {
        List<RenameSession.Row> editable = new ArrayList<>();
        for (RenameSession.Row row : session.rows) {
            if (row.canEdit()) {
                editable.add(row);
            }
        }
        if (!editable.isEmpty()) {
            new BatchRenameDialog(activity, session, editable).dialog.show();
        }
    }

    private BatchRenameDialog(Activity activity, RenameSession session, List<RenameSession.Row> files) {
        this.activity = activity;
        this.session = session;
        this.files = files;
        checked = new HashSet<>(session.workRows());
        checked.retainAll(new HashSet<>(files));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(24), dp(6), dp(24), dp(4));
        body.setFocusableInTouchMode(true);
        baseName = new EditText(activity);
        baseName.setId(View.generateViewId());
        baseName.setSingleLine(true);
        baseName.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        baseName.setImeOptions(EditorInfo.IME_ACTION_DONE);
        baseName.setHint("여행 사진");
        TextView label = new TextView(activity);
        label.setText("공통 이름");
        label.setLabelFor(baseName.getId());
        body.addView(label);
        body.addView(baseName, new LinearLayout.LayoutParams(-1, -2));

        error = new TextView(activity);
        error.setTextColor(Palette.of(activity).red);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        body.addView(error);
        selectAll = new CheckBox(activity);
        selectAll.setMinHeight(dp(48));
        selectAll.setOnClickListener(view -> {
            checked.clear();
            if (selectAll.isChecked()) {
                checked.addAll(files);
            }
            updatePreview();
        });
        body.addView(selectAll, new LinearLayout.LayoutParams(-1, -2));

        ListView list = new ListView(activity);
        list.setItemsCanFocus(true);
        list.setAdapter(choices);
        body.addView(list, new LinearLayout.LayoutParams(-1, -2, 1));
        dialog = new AlertDialog.Builder(activity)
                .setTitle("일괄 이름 수정")
                .setView(body)
                .setNegativeButton("취소", null)
                .setPositiveButton("미리보기 적용", null)
                .create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        body.requestFocus();
        dialog.setOnDismissListener(ignored -> baseName.removeCallbacks(refresh));
        dialog.setOnShowListener(ignored -> {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                if (!pending.isEmpty()) {
                    session.previewBatch(pending, baseName.getText().toString().trim());
                    dialog.dismiss();
                }
            });
            baseName.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable text) {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                    baseName.removeCallbacks(refresh);
                    baseName.postDelayed(refresh, files.size() > 300 ? 160 : 0);
                }
            });
            updatePreview();
        });
    }

    private void updatePreview() {
        baseName.removeCallbacks(refresh);
        List<RenameSession.Row> selection = new ArrayList<>(checked.size());
        for (RenameSession.Row row : files) {
            if (checked.contains(row)) {
                selection.add(row);
            }
        }
        String name = baseName.getText().toString().trim();
        List<String> names = session.batchNames(selection, name);
        boolean ready = !selection.isEmpty() && names.size() == selection.size();
        previews.clear();
        if (ready) {
            for (int index = 0; index < selection.size(); index++) {
                RenameSession.Row row = selection.get(index);
                previews.put(row, FilenameRules.completeName(names.get(index), row.extension()));
            }
        }
        pending = ready ? selection : Collections.emptyList();
        boolean invalid = !ready && !name.isEmpty() && !selection.isEmpty();
        if (invalid) {
            String problem = FilenameRules.validationError(name, "");
            error.setText(problem != null ? problem : "번호와 확장자를 포함한 이름이 너무 길어요. 공통 이름을 줄여 주세요.");
        }
        error.setVisibility(invalid ? View.VISIBLE : View.GONE);
        selectAll.setChecked(selection.size() == files.size());
        selectAll.setText("전체 선택 (" + files.size() + "개 중 " + selection.size() + "개)");
        choices.notifyDataSetChanged();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(ready);
    }

    private int dp(int size) {
        return Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    private final class FileChoices extends BaseAdapter {
        @Override public int getCount() { return files.size(); }
        @Override public RenameSession.Row getItem(int position) { return files.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            FileChoice item = recycled instanceof FileChoice ? (FileChoice) recycled : new FileChoice();
            RenameSession.Row row = getItem(position);
            String preview = previews.get(row);
            item.original.setText(row.originalName);
            item.original.setChecked(checked.contains(row));
            item.original.setOnClickListener(view -> {
                if (item.original.isChecked()) {
                    checked.add(row);
                } else {
                    checked.remove(row);
                }
                updatePreview();
            });
            item.preview.setVisibility(preview == null ? View.GONE : View.VISIBLE);
            item.preview.setText(preview == null ? "" : "새 이름 · " + preview);
            return item;
        }
    }

    private final class FileChoice extends LinearLayout {
        final CheckBox original;
        final TextView preview;

        FileChoice() {
            super(activity);
            setOrientation(VERTICAL);
            original = new CheckBox(activity);
            original.setMinHeight(dp(48));
            original.setMaxLines(2);
            original.setEllipsize(TextUtils.TruncateAt.END);
            addView(original, new LayoutParams(-1, -2));
            preview = new TextView(activity);
            preview.setPaddingRelative(original.getCompoundPaddingStart(), 0, 0, dp(8));
            preview.setMaxLines(2);
            preview.setEllipsize(TextUtils.TruncateAt.END);
            addView(preview, new LayoutParams(-1, -2));
        }
    }
}
