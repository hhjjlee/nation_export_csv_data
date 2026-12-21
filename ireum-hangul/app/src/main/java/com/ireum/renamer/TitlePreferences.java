package com.ireum.renamer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;

final class TitlePreferences {
    private static final String[] STAGES = {"번역 전", "번역 후"};
    private static final String[] ACTIONS = {"문구 바꾸기", "문구 지우기", "앞에 붙이기", "뒤에 붙이기"};
    private static final int REPLACE = 0;
    private static final int DELETE = 1;
    private static final int PREFIX = 2;
    private static final int SUFFIX = 3;
    private static final String LIST_KEY = "ordered_rules";

    private final SharedPreferences settings;
    private final SharedPreferences corrections;
    private final TitleMemory memory;
    private volatile List<Rule> rules;

    TitlePreferences(Context context) {
        settings = context.getSharedPreferences("title_rules", Context.MODE_PRIVATE);
        corrections = context.getSharedPreferences("corrections", Context.MODE_PRIVATE);
        memory = new TitleMemory(new TitleMemory.Store() {
            @Override public String get(String key) {
                return corrections.getString(key, null);
            }

            @Override public void put(String key, String value) {
                corrections.edit().putString(key, value).apply();
            }

            @Override public Map<String, String> all() {
                Map<String, String> copy = new HashMap<>();
                for (Map.Entry<String, ?> item : corrections.getAll().entrySet()) {
                    if (item.getValue() instanceof String) {
                        copy.put(item.getKey(), (String) item.getValue());
                    }
                }
                return copy;
            }
        });
        rules = loadRules(settings.getString(LIST_KEY, "[]"));
    }

    String before(String title) {
        return apply(title, 0);
    }

    String after(String translated) {
        return apply(translated, 1);
    }

    private String apply(String title, int stage) {
        String result = title;
        for (Rule rule : rules) {
            if (rule.stage != stage || !rule.active) {
                continue;
            }
            switch (rule.action) {
                case REPLACE:
                    result = result.replace(rule.match, rule.value);
                    break;
                case DELETE:
                    result = result.replace(rule.match, "");
                    break;
                case PREFIX:
                    result = rule.value + result;
                    break;
                case SUFFIX:
                    result += rule.value;
                    break;
            }
            if (result.length() > 2048) {
                throw new IllegalArgumentException("규칙 적용 결과가 너무 길어요. 내 규칙을 확인하세요.");
            }
        }
        if (result.trim().isEmpty()) {
            throw new IllegalArgumentException("규칙을 적용한 이름이 비어 있어요.");
        }
        return result;
    }

    String recall(String originalStem, String languageTag) {
        return memory.recall(originalStem, languageTag);
    }

    void remember(String originalStem, String languageTag, String correctedStem) {
        memory.remember(originalStem, languageTag, correctedStem);
    }

    void showCorrections(Activity activity, Runnable changed) {
        TitleMemory.Entry[] found = memory.entries();
        List<TitleMemory.Entry> entries = new ArrayList<>(Arrays.asList(found));
        Collections.sort(entries, (left, right) -> left.key.compareTo(right.key));
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("내 사전·수정한 번역")
                .setNegativeButton("닫기", null)
                .setPositiveButton("추가", (ignored, button) -> addEntry(activity, changed));
        if (entries.isEmpty()) {
            dialog.setMessage("자주 쓰는 제목의 한글 이름을 직접 넣거나, 이름 수정에서 수정본 기억을 선택하고 저장하면 다음에 같은 제목에 그 이름을 써요. 번호·날짜가 붙은 파일도 제목이 같으면 적용돼요.");
        } else {
            String[] titles = new String[entries.size()];
            for (int index = 0; index < entries.size(); index++) {
                TitleMemory.Entry entry = entries.get(index);
                String language = entry.language.isEmpty() ? "모든 언어"
                        : Locale.forLanguageTag(entry.language).getDisplayName(Locale.KOREAN);
                titles[index] = language + " · " + entry.original + "\n→ " + entry.korean;
            }
            dialog.setItems(titles, (ignored, index) -> new AlertDialog.Builder(activity)
                    .setTitle("기억한 번역을 삭제할까요?")
                    .setMessage(titles[index])
                    .setNegativeButton("취소", null)
                    .setPositiveButton("삭제", (confirm, button) -> {
                        corrections.edit().remove(entries.get(index).key).apply();
                        changed.run();
                        showCorrections(activity, changed);
                    }).show());
            dialog.setNeutralButton("모두 삭제", (ignored, button) -> new AlertDialog.Builder(activity)
                    .setTitle("기억한 번역을 모두 지울까요?")
                    .setNegativeButton("취소", null)
                    .setPositiveButton("삭제", (confirm, which) -> {
                        corrections.edit().clear().apply();
                        changed.run();
                    }).show());
        }
        dialog.show();
    }

    private void addEntry(Activity activity, Runnable changed) {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * activity.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, 0);
        EditText original = new EditText(activity);
        original.setHint("원문 제목 (예: Grandma House)");
        original.setSingleLine(true);
        EditText korean = new EditText(activity);
        korean.setHint("한글 이름 (예: 외갓집)");
        korean.setSingleLine(true);
        body.addView(original);
        body.addView(korean);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("내 사전에 추가")
                .setView(body)
                .setNegativeButton("취소", (ignored, button) -> showCorrections(activity, changed))
                .setPositiveButton("추가", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String from = original.getText().toString().trim();
            String to = korean.getText().toString().trim();
            String error = from.isEmpty() ? "원문 제목을 입력하세요." : FilenameRules.validationError(to, "");
            if (error != null) {
                original.setError(from.isEmpty() ? error : null);
                korean.setError(from.isEmpty() ? null : error);
                return;
            }
            memory.add(from, to);
            changed.run();
            dialog.dismiss();
            showCorrections(activity, changed);
        }));
        dialog.show();
    }

    void showRules(Activity activity, Runnable changed) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("내 규칙")
                .setNegativeButton("닫기", null)
                .setPositiveButton("규칙 추가", (ignored, which) -> editRule(activity, -1, changed));
        if (rules.isEmpty()) {
            dialog.setMessage("번역 전이나 후에 문구를 바꾸거나 지우고, 제목 앞뒤에 문구를 붙일 수 있어요. 같은 단계의 규칙은 위에서부터 차례로 적용돼요.");
        } else {
            String[] titles = new String[rules.size()];
            for (int index = 0; index < rules.size(); index++) {
                titles[index] = rules.get(index).summary();
            }
            dialog.setItems(titles, (ignored, index) -> manageRule(activity, index, changed));
        }
        dialog.show();
    }

    private void manageRule(Activity activity, int index, Runnable changed) {
        Rule rule = rules.get(index);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("수정");
        actions.add(() -> editRule(activity, index, changed));
        labels.add(rule.active ? "사용 중지" : "사용하기");
        actions.add(() -> {
            List<Rule> updated = new ArrayList<>(rules);
            updated.set(index, new Rule(rule.stage, rule.action, rule.match, rule.value, !rule.active));
            saveRules(updated, activity, changed);
        });
        if (index > 0) {
            labels.add("위로 이동");
            actions.add(() -> moveRule(index, index - 1, activity, changed));
        }
        if (index + 1 < rules.size()) {
            labels.add("아래로 이동");
            actions.add(() -> moveRule(index, index + 1, activity, changed));
        }
        labels.add("삭제");
        actions.add(() -> new AlertDialog.Builder(activity)
                .setTitle("규칙을 삭제할까요?")
                .setMessage(rule.summary())
                .setNegativeButton("취소", null)
                .setPositiveButton("삭제", (confirm, which) -> {
                    List<Rule> updated = new ArrayList<>(rules);
                    updated.remove(index);
                    saveRules(updated, activity, changed);
                }).show());
        new AlertDialog.Builder(activity)
                .setTitle("규칙 관리")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton("닫기", null)
                .show();
    }

    private void moveRule(int from, int to, Activity activity, Runnable changed) {
        List<Rule> updated = new ArrayList<>(rules);
        Collections.swap(updated, from, to);
        saveRules(updated, activity, changed);
    }

    private void editRule(Activity activity, int index, Runnable changed) {
        Rule prior = index < 0 ? new Rule(0, REPLACE, "", "", true) : rules.get(index);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(22 * activity.getResources().getDisplayMetrics().density);
        body.setPadding(padding, padding / 2, padding, padding / 2);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        Spinner stage = spinner(activity, STAGES, prior.stage);
        Spinner action = spinner(activity, ACTIONS, prior.action);
        body.addView(stage);
        body.addView(action);
        EditText match = input(activity, "찾을 문구", prior.match);
        EditText value = input(activity, "", prior.value);
        body.addView(match);
        body.addView(value);
        TextView hint = new TextView(activity);
        hint.setText("대소문자와 공백을 구분해요. 확장자는 자동으로 붙어요.");
        body.addView(hint);
        action.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                match.setVisibility(position <= DELETE ? View.VISIBLE : View.GONE);
                value.setVisibility(position == DELETE ? View.GONE : View.VISIBLE);
                value.setHint(position == REPLACE ? "바꿀 문구" : "붙일 문구");
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) { }
        });
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(index < 0 ? "규칙 추가" : "규칙 수정")
                .setView(scroll)
                .setPositiveButton("저장", null)
                .setNegativeButton("취소", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int type = action.getSelectedItemPosition();
                    String find = type <= DELETE ? match.getText().toString() : "";
                    String replacement = type == DELETE ? "" : value.getText().toString();
                    if (type <= DELETE && find.isEmpty()) {
                        match.setError("찾을 문구를 입력하세요.");
                        match.requestFocus();
                        return;
                    }
                    if (type != DELETE && replacement.isEmpty()) {
                        value.setError("문구를 입력하세요.");
                        value.requestFocus();
                        return;
                    }
                    Rule updatedRule = new Rule(stage.getSelectedItemPosition(), type, find, replacement, prior.active);
                    List<Rule> updated = new ArrayList<>(rules);
                    if (index < 0) {
                        updated.add(updatedRule);
                    } else {
                        updated.set(index, updatedRule);
                    }
                    dialog.dismiss();
                    saveRules(updated, activity, changed);
                }));
        dialog.show();
    }

    private static Spinner spinner(Activity activity, String[] labels, int selection) {
        Spinner spinner = new Spinner(activity);
        ArrayAdapter<String> choices = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, labels);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(choices);
        spinner.setSelection(selection);
        spinner.setMinimumHeight(Math.round(48 * activity.getResources().getDisplayMetrics().density));
        return spinner;
    }

    private static EditText input(Activity activity, String hint, String initial) {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(255)});
        input.setHint(hint);
        input.setText(initial);
        return input;
    }

    private void saveRules(List<Rule> updated, Activity activity, Runnable changed) {
        JSONArray values = new JSONArray();
        for (Rule rule : updated) {
            values.put(rule.toJson());
        }
        settings.edit().putString(LIST_KEY, values.toString()).apply();
        rules = Collections.unmodifiableList(updated);
        changed.run();
        showRules(activity, changed);
    }

    private static List<Rule> loadRules(String serialized) {
        List<Rule> loaded = new ArrayList<>();
        try {
            JSONArray values = new JSONArray(serialized);
            for (int index = 0; index < values.length(); index++) {
                JSONObject entry = values.optJSONObject(index);
                if (entry == null) {
                    continue;
                }
                int stage = entry.optInt("stage", -1);
                int action = entry.optInt("action", -1);
                String match = entry.optString("match", "");
                String value = entry.optString("value", "");
                if (stage >= 0 && stage < STAGES.length && action >= 0 && action < ACTIONS.length
                        && (action > DELETE || !match.isEmpty()) && (action == DELETE || !value.isEmpty())) {
                    loaded.add(new Rule(stage, action, match, value, entry.optBoolean("active", true)));
                }
            }
        } catch (JSONException ignored) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(loaded);
    }

    private static final class Rule {
        final int stage;
        final int action;
        final String match;
        final String value;
        final boolean active;

        Rule(int stage, int action, String match, String value, boolean active) {
            this.stage = stage;
            this.action = action;
            this.match = match;
            this.value = value;
            this.active = active;
        }

        String summary() {
            String text = action == REPLACE ? match + " → " + value : action == DELETE ? match : value;
            return STAGES[stage] + " · " + ACTIONS[action] + (active ? "" : " · 사용 중지") + "\n" + text;
        }

        JSONObject toJson() {
            try {
                return new JSONObject().put("stage", stage).put("action", action).put("match", match)
                        .put("value", value).put("active", active);
            } catch (JSONException error) {
                throw new IllegalStateException(error);
            }
        }
    }
}
