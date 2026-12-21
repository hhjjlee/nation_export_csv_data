package com.ireum.renamer;

import android.app.AlertDialog;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 이름 바꾼 기록. 한 번에 바꾼 파일을 한 묶음으로 보여 주고, 고른 묶음의 옛 이름을 미리보기로 올린다.
 * 실제로 되돌리는 것은 사용자가 미리보기를 확인하고 "원본 이름 수정"을 누를 때다.
 */
final class HistoryDialog {
    private HistoryDialog() { }

    static void show(MainActivity owner, RenameSession session) {
        List<List<RenameHistory.Entry>> batches = RenameHistory.batches(session.history.list());
        AlertDialog.Builder dialog = new AlertDialog.Builder(owner)
                .setTitle("이름 바꾼 기록")
                .setNegativeButton("닫기", null);
        if (batches.isEmpty()) {
            dialog.setMessage("원본 이름을 바꾸면 여기에 기록돼요. 기록에서 고른 파일을 이전 이름으로 되돌릴 수 있어요. (사본 저장은 원본이 그대로라 기록하지 않아요.)");
            dialog.show();
            return;
        }
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.KOREA);
        String[] labels = new String[batches.size()];
        for (int i = 0; i < labels.length; i++) {
            List<RenameHistory.Entry> batch = batches.get(i);
            // 묶음 안에서는 나중에 바꾼 파일이 앞에 있다. 처음 바꾼 파일을 대표로 보여 준다.
            RenameHistory.Entry first = batch.get(batch.size() - 1);
            labels[i] = format.format(new Date(first.time)) + " · " + batch.size() + "개\n"
                    + first.oldName + " → " + first.newName + (batch.size() > 1 ? " 외" : "");
        }
        dialog.setItems(labels, (ignored, index) -> choose(owner, session, batches.get(index)));
        dialog.setNeutralButton("기록 지우기", (ignored, which) -> new AlertDialog.Builder(owner)
                .setTitle("기록을 모두 지울까요?")
                .setMessage("파일 이름은 그대로 두고 기록만 지워요. 지우면 되돌릴 수 없어요.")
                .setNegativeButton("취소", null)
                .setPositiveButton("지우기", (confirm, button) -> session.history.clear())
                .show());
        dialog.show();
    }

    private static void choose(MainActivity owner, RenameSession session, List<RenameHistory.Entry> batch) {
        String[] labels = new String[batch.size()];
        boolean[] checked = new boolean[batch.size()];
        for (int i = 0; i < labels.length; i++) {
            RenameHistory.Entry entry = batch.get(i);
            labels[i] = entry.newName + "\n→ " + entry.oldName;
            checked[i] = true;
        }
        new AlertDialog.Builder(owner)
                .setTitle("옛 이름으로 되돌릴 파일")
                .setMultiChoiceItems(labels, checked, (ignored, index, isChecked) -> checked[index] = isChecked)
                .setNegativeButton("취소", (ignored, which) -> show(owner, session))
                .setPositiveButton("미리보기에 올리기", (ignored, which) -> {
                    List<RenameHistory.Entry> picked = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) picked.add(batch.get(i));
                    if (picked.isEmpty()) owner.toastText("되돌릴 파일을 골라 주세요.");
                    else session.undo(picked);
                })
                .show();
    }
}
