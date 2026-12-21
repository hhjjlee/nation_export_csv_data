package com.ireum.renamer;

import android.Manifest;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class SettingsDialog {
    private static final String[] SAVE = {"원본 이름 수정", "사본 저장"};
    private static final String[] STYLES = {"카드형", "간단 목록형", "변경 전후 비교형"};
    private static final String[] ENGINES = {"google", "hy-mt2", "hy-mt3"};
    private static final int NOTIFICATION_REQUEST = 801;

    private SettingsDialog() { }

    static void show(MainActivity owner, RenameSession session) {
        int save = session.prefs.getBoolean("copy", false) ? 1 : 0;
        int style = session.prefs.getInt("list_style", 0);
        boolean clear = session.prefs.getBoolean("auto_clear", true);
        List<String> settings = new ArrayList<>(Arrays.asList(
                "기본 저장 방식 · " + SAVE[save],
                "목록 모양 · " + STYLES[style],
                "완료 항목 자동 정리 · " + (clear ? "켜짐" : "꺼짐"),
                "번역 모델 · " + modelLabel(session.engine()),
                "원본 언어 · " + displayLanguage(session.language()),
                "Google 언어 모델 다운로드",
                "번역 사용량과 비용",
                "내 규칙",
                "수정한 번역 기억",
                "내용으로 이름 짓기 · " + session.aiProvider().label + (session.hasAiKey() ? "" : " (키 없음)"),
                "이름 바꾼 기록·되돌리기",
                "화면 테마 · " + Palette.LABELS[themeIndex(owner)]));
        if (Build.VERSION.SDK_INT >= 33 && !owner.getSystemService(NotificationManager.class)
                .areNotificationsEnabled()) {
            settings.add("백그라운드 작업 알림 켜기");
        }
        new AlertDialog.Builder(owner)
                .setTitle("설정")
                .setItems(settings.toArray(new String[0]), (dialog, choice) -> {
                    switch (choice) {
                        case 0:
                            choose(owner, "기본 저장 방식", SAVE, save, selected -> {
                                session.prefs.edit().putBoolean("copy", selected == 1).apply();
                                session.changed();
                            });
                            break;
                        case 1:
                            choose(owner, "목록 모양", STYLES, style, selected -> {
                                session.prefs.edit().putInt("list_style", selected).apply();
                                session.changed();
                            });
                            break;
                        case 2:
                            choose(owner, "완료 항목 자동 정리",
                                    new String[]{"저장 후 목록에서 빼기", "목록에 남겨 두기"},
                                    clear ? 0 : 1, selected -> session.setAutoClear(selected == 0));
                            break;
                        case 3:
                            models(owner, session);
                            break;
                        case 4:
                            language(owner, session, null);
                            break;
                        case 5:
                            showLanguageList(owner, session, null, true);
                            break;
                        case 6:
                            UsageDialog.show(owner);
                            break;
                        case 7:
                            session.titles.showRules(owner, session::rulesChanged);
                            break;
                        case 8:
                            session.titles.showCorrections(owner, session::rulesChanged);
                            break;
                        case 9:
                            contentNaming(owner, session);
                            break;
                        case 10:
                            HistoryDialog.show(owner, session);
                            break;
                        case 11:
                            choose(owner, "화면 테마", Palette.LABELS, themeIndex(owner), selected -> {
                                Palette.setMode(owner, Palette.MODES[selected]);
                                owner.recreate();
                            });
                            break;
                        case 12:
                            enableNotifications(owner, session);
                            break;
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private static int themeIndex(Context context) {
        return Arrays.asList(Palette.MODES).indexOf(Palette.mode(context));
    }

    private interface Choice {
        void select(int index);
    }

    private static void choose(MainActivity owner, String title, String[] labels,
                               int current, Choice choice) {
        new AlertDialog.Builder(owner)
                .setTitle(title)
                .setSingleChoiceItems(labels, current, (dialog, index) -> {
                    dialog.dismiss();
                    choice.select(index);
                })
                .setNegativeButton("취소", null)
                .show();
    }

    static String modelLabel(String engine) {
        if ("hy-mt2".equals(engine)) {
            return "Hy-MT2";
        }
        if ("hy-mt3".equals(engine)) {
            return "Hy-MT3";
        }
        return "Google 번역";
    }

    private static void models(MainActivity owner, RenameSession session) {
        String[] options = new String[ENGINES.length];
        for (int i = 0; i < ENGINES.length; i++) {
            String key = ENGINES[i];
            String status = session.engine().equals(key) ? " · 사용 중"
                    : session.translator.installed(key) && i > 0 ? " · 설치됨" : "";
            options[i] = modelLabel(key) + " · " + session.translator.languageTags(key).length
                    + "개 언어" + status;
        }
        new AlertDialog.Builder(owner)
                .setTitle("번역 모델")
                .setItems(options, (dialog, index) -> {
                    if (index == 0) {
                        session.selectEngine("google");
                    } else {
                        qualityModel(owner, session, ENGINES[index]);
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private static void qualityModel(MainActivity owner, RenameSession session, String engine) {
        String label = modelLabel(engine);
        AlertDialog.Builder dialog = new AlertDialog.Builder(owner).setTitle(label);
        if (!TranslationEngine.qualitySupported()) {
            dialog.setMessage("이 모델은 Android 9 이상의 64비트 기기에서 사용할 수 있어요.")
                    .setPositiveButton("확인", null).show();
            return;
        }
        String size = "hy-mt2".equals(engine) ? "1.13 GB" : "1.35 GB";
        if (session.translator.installed(engine)) {
            dialog.setMessage("기기에 저장한 모델로 파일 이름을 번역해요.")
                    .setPositiveButton("이 모델 사용", (ignored, button) -> session.selectEngine(engine))
                    .setNeutralButton("삭제", (ignored, button) ->
                            new AlertDialog.Builder(owner)
                                    .setTitle(label + " 모델을 삭제할까요?")
                                    .setMessage("이 모델을 다시 사용하려면 약 " + size + "를 내려받아야 해요.")
                                    .setPositiveButton("삭제", (confirm, index) -> session.removeModel(engine))
                                    .setNegativeButton("취소", null)
                                    .show());
        } else {
            dialog.setMessage("약 " + size + "의 모델을 내려받으면 기기에서 바로 번역할 수 있어요.")
                    .setPositiveButton("내려받고 사용", (ignored, button) -> session.download(engine, null));
        }
        dialog.setNegativeButton("닫기", null).show();
    }

    static String displayLanguage(String tag) {
        if (tag == null || tag.isEmpty()) {
            return "자동 감지";
        }
        switch (tag) {
            case "zh":
                return "중국어";
            case "zh-Hant":
                return "중국어 번체";
            case "yue":
                return "광둥어";
            default:
                return Locale.forLanguageTag(tag).getDisplayName(Locale.KOREAN);
        }
    }

    static void language(MainActivity owner, RenameSession session, RenameSession.Row row) {
        showLanguageList(owner, session, row, false);
    }

    private static void showLanguageList(MainActivity owner, RenameSession session,
                                         RenameSession.Row row, boolean pack) {
        String engine = pack ? "google" : session.engine();
        List<String> tags = new ArrayList<>(Arrays.asList(session.translator.languageTags(engine)));
        tags.remove("ko");
        Collator order = Collator.getInstance(Locale.KOREAN);
        Collections.sort(tags, (left, right) -> order.compare(displayLanguage(left), displayLanguage(right)));
        if (!pack) {
            tags.add(0, null);
        }
        LinearLayout body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        int inset = Math.round(20 * owner.getResources().getDisplayMetrics().density);
        body.setPadding(inset, 0, inset, 0);
        body.setFocusableInTouchMode(true);
        EditText search = new EditText(owner);
        search.setHint("언어 이름 또는 코드 검색");
        search.setSingleLine(true);
        body.addView(search, new LinearLayout.LayoutParams(-1, -2));
        ListView list = new ListView(owner);
        body.addView(list, new LinearLayout.LayoutParams(-1, -2));
        List<String> shown = new ArrayList<>();
        ArrayAdapter<String> adapter = new ArrayAdapter<>(owner, android.R.layout.simple_list_item_1);
        list.setAdapter(adapter);
        Runnable filter = () -> {
            String text = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            adapter.setNotifyOnChange(false);
            adapter.clear();
            shown.clear();
            for (String tag : tags) {
                String label = displayLanguage(tag);
                if (tag != null) {
                    label += " · " + tag;
                }
                if (label.toLowerCase(Locale.ROOT).contains(text)) {
                    shown.add(tag);
                    adapter.add(label);
                }
            }
            adapter.notifyDataSetChanged();
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable text) { filter.run(); }
        });
        filter.run();
        String title = pack ? "Google 번역 언어 다운로드" : row == null ? "원본 언어" : "이 파일의 원본 언어";
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle(title)
                .setView(body)
                .setNegativeButton("닫기", null)
                .create();
        list.setOnItemClickListener((parent, view, index, id) -> {
            String selected = shown.get(index);
            dialog.dismiss();
            if (pack) {
                new AlertDialog.Builder(owner)
                        .setTitle(displayLanguage(selected) + " → 한국어")
                        .setMessage("기기에 필요한 언어 모델을 내려받아요. 모델 하나당 약 30 MB가 필요해요.")
                        .setPositiveButton("다운로드", (confirm, button) -> session.download("google", selected))
                        .setNegativeButton("취소", null)
                        .show();
            } else if (row != null) {
                session.translate(Collections.singletonList(row), selected);
            } else {
                session.setLanguage(selected);
            }
        });
        body.requestFocus();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
    }

    /** 쓸 AI 서비스를 고르고 서비스마다 키를 넣는다. */
    private static void contentNaming(MainActivity owner, RenameSession session) {
        AiProvider current = session.aiProvider();
        String[] items = {
                "사용할 AI · " + current.label,
                "Gemini API 키 · " + (session.hasAiKey(AiProvider.GEMINI) ? "있음" : "없음"),
                "Claude API 키 · " + (session.hasAiKey(AiProvider.CLAUDE) ? "있음" : "없음")};
        new AlertDialog.Builder(owner)
                .setTitle("내용으로 이름 짓기")
                .setItems(items, (dialog, choice) -> {
                    if (choice == 0) {
                        AiProvider[] all = AiProvider.values();
                        String[] labels = new String[all.length];
                        for (int i = 0; i < all.length; i++) labels[i] = all[i].fullName;
                        choose(owner, "사용할 AI", labels, current.ordinal(), selected -> {
                            AiProvider picked = all[selected];
                            session.setAiProvider(picked);
                            session.changed();
                            if (!session.hasAiKey(picked)) aiKey(owner, session, picked, null);
                        });
                    } else {
                        aiKey(owner, session, choice == 1 ? AiProvider.GEMINI : AiProvider.CLAUDE, null);
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    /** AI 서비스의 API 키를 입력·삭제한다. 키는 이 기기의 앱 저장소에만 두고 그 회사 요청 헤더로만 보낸다. */
    static void aiKey(MainActivity owner, RenameSession session, AiProvider provider, Runnable saved) {
        EditText input = new EditText(owner);
        input.setSingleLine(true);
        input.setHint(provider.label + " API 키 붙여 넣기");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout body = new LinearLayout(owner);
        int pad = (int) (20 * owner.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, 0);
        body.addView(input, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog.Builder builder = new AlertDialog.Builder(owner)
                .setTitle(provider.label + " API 키")
                .setMessage("사진 내용을 보고 이름을 지을 때 쓰는 본인의 키예요. 키는 이 기기의 앱 안에만 저장되고, 사진을 보낼 때만 "
                        + provider.toCompany + " 전송돼요. 사용 요금은 키의 " + provider.company + " 계정에 청구돼요."
                        + (provider == AiProvider.CLAUDE ? "\n\n키는 Claude Console(platform.claude.com)의 API Keys에서 만들 수 있어요." : ""))
                .setView(body)
                .setNegativeButton("취소", null)
                .setPositiveButton("저장", null);
        if (session.hasAiKey(provider)) {
            builder.setNeutralButton("키 삭제", (dialog, which) -> {
                session.setAiKey(provider, "");
                session.setAiConsent(provider, false);
                session.changed();
            });
        }
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String key = GeminiTitles.tidyKey(input.getText().toString());
            if (!GeminiTitles.validKey(key)) {
                input.setError(key.isEmpty() ? "키를 붙여 넣어 주세요."
                        : key.length() < 20 ? "키가 너무 짧아요. 키 전체를 붙여 넣어 주세요."
                        : "키 중간에 공백이나 한글이 들어 있어요. 키만 다시 붙여 넣어 주세요.");
                return;
            }
            session.setAiKey(provider, key);
            session.changed();
            dialog.dismiss();
            if (saved != null) saved.run();
        }));
        dialog.show();
    }

    private static void enableNotifications(MainActivity owner, RenameSession session) {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        if (owner.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
                && (!session.prefs.getBoolean("asked_notifications", false)
                || owner.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))) {
            session.prefs.edit().putBoolean("asked_notifications", true).apply();
            owner.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
            return;
        }
        try {
            owner.startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, owner.getPackageName()));
        } catch (ActivityNotFoundException missing) {
            owner.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + owner.getPackageName())));
        }
    }
}
