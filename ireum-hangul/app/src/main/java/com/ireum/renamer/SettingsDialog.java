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
    private static final String[] ENGINES = {"google", "hy-mt2", "hy-mt3"};
    private static final int NOTIFICATION_REQUEST = 801;

    private SettingsDialog() { }

    static void show(MainActivity owner, RenameSession session) {
        int save = session.prefs.getBoolean("copy", false) ? 1 : 0;
        int style = ListStyle.from(session.prefs.getInt("list_style", 0)).ordinal();
        boolean clear = session.prefs.getBoolean("auto_clear", true);
        List<String> settings = new ArrayList<>(Arrays.asList(
                "기본 저장 방식 · " + SAVE[save],
                "목록 모양 · " + ListStyle.values()[style].label,
                "완료 항목 자동 정리 · " + (clear ? "켜짐" : "꺼짐"),
                "번역 모델 · " + modelLabel(session.engine()),
                "원본 언어 · " + displayLanguage(session.language()),
                "Google 언어 모델 다운로드",
                "번역 사용량과 비용",
                "내 규칙",
                "수정한 번역 기억",
                "내용으로 이름 짓기 · " + session.aiProvider().label + " (" + session.aiModel(session.aiProvider()) + ")"
                        + (session.hasAiKey() ? "" : " · 키 없음"),
                "이름 바꾼 기록·되돌리기",
                "화면 테마 · " + Palette.LABELS[themeIndex(owner)],
                "폴더 자동 정리 · " + (FolderWatch.enabled(owner) ? FolderWatch.folders(owner).size() + "개 폴더" : "꺼짐")));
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
                            choose(owner, "목록 모양", ListStyle.labels(), style, selected -> {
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
                            folderWatch(owner, session);
                            break;
                        case 13:
                            enableNotifications(owner, session);
                            break;
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private static final int PHOTOS_REQUEST = 802;

    /** 폴더 자동 정리: 지켜볼 사진 폴더를 고른다. 새 사진이 생기면 알림으로 알려 준다. */
    private static void folderWatch(MainActivity owner, RenameSession session) {
        if (!FolderWatch.supported(Build.VERSION.SDK_INT)) {
            new AlertDialog.Builder(owner).setTitle("폴더 자동 정리")
                    .setMessage("안드로이드 7 이상에서 쓸 수 있어요.").setPositiveButton("확인", null).show();
            return;
        }
        if (!FolderWatch.canRead(owner)) {
            String permission = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                    : Manifest.permission.READ_EXTERNAL_STORAGE;
            boolean asked = session.prefs.getBoolean("asked_photos_watch", false);
            if (asked && !owner.shouldShowRequestPermissionRationale(permission)) {
                new AlertDialog.Builder(owner).setTitle("사진 접근 권한이 필요해요")
                        .setMessage("새 사진을 알아채려면 사진 전체에 접근할 수 있어야 해요. 앱 정보 → 권한 → 사진에서 '항상 모두 허용'을 골라 주세요.")
                        .setNegativeButton("취소", null)
                        .setPositiveButton("설정 열기", (dialog, which) -> {
                            try {
                                owner.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", owner.getPackageName(), null)));
                            } catch (ActivityNotFoundException ignored) {
                                owner.toastText("설정을 열 수 없어요.");
                            }
                        }).show();
            } else {
                session.prefs.edit().putBoolean("asked_photos_watch", true).apply();
                owner.toastText("사진 접근을 허용한 뒤 다시 눌러 주세요.");
                owner.requestPermissions(new String[]{permission}, PHOTOS_REQUEST);
            }
            return;
        }
        new Thread(() -> {
            List<FolderWatch.Folder> folders;
            try {
                folders = FolderWatch.list(owner.getContentResolver());
            } catch (RuntimeException e) {
                folders = new ArrayList<>();
            }
            List<FolderWatch.Folder> found = folders;
            owner.runOnUiThread(() -> {
                if (owner.isFinishing() || owner.isDestroyed()) return;
                if (found.isEmpty()) {
                    owner.toastText("사진이 있는 폴더를 찾지 못했어요.");
                    return;
                }
                java.util.Set<String> chosen = FolderWatch.enabled(owner)
                        ? FolderWatch.folders(owner) : new java.util.HashSet<>();
                String[] labels = new String[found.size()];
                boolean[] checked = new boolean[found.size()];
                for (int i = 0; i < found.size(); i++) {
                    FolderWatch.Folder folder = found.get(i);
                    labels[i] = folder.name + " · " + folder.count + "장";
                    checked[i] = chosen.contains(folder.id);
                }
                AlertDialog.Builder builder = new AlertDialog.Builder(owner)
                        .setTitle("지켜볼 폴더")
                        .setMultiChoiceItems(labels, checked, (dialog, index, on) -> checked[index] = on)
                        .setNegativeButton("취소", null)
                        .setPositiveButton("저장", (dialog, which) -> {
                            java.util.Set<String> picked = new java.util.HashSet<>();
                            for (int i = 0; i < checked.length; i++) if (checked[i]) picked.add(found.get(i).id);
                            if (picked.isEmpty()) {
                                FolderWatch.disable(owner);
                                owner.toastText("폴더 자동 정리를 껐어요.");
                            } else {
                                FolderWatch.enable(owner, picked);
                                owner.toastText("새 사진이 생기면 알림으로 알려 드려요.");
                                if (Build.VERSION.SDK_INT >= 33 && owner.checkSelfPermission(
                                        Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                                    enableNotifications(owner, session);
                                }
                            }
                            session.changed();
                        });
                if (FolderWatch.enabled(owner)) {
                    builder.setNeutralButton("끄기", (dialog, which) -> {
                        FolderWatch.disable(owner);
                        session.changed();
                    });
                }
                builder.show();
            });
        }, "folder-list").start();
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
                "Gemini 모델 · " + session.aiModel(AiProvider.GEMINI),
                "Claude 모델 · " + session.aiModel(AiProvider.CLAUDE),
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
                    } else if (choice <= 2) {
                        AiProvider provider = choice == 1 ? AiProvider.GEMINI : AiProvider.CLAUDE;
                        if (session.hasAiKey(provider)) models(owner, session, provider);
                        else aiKey(owner, session, provider, () -> models(owner, session, provider));
                    } else {
                        aiKey(owner, session, choice == 3 ? AiProvider.GEMINI : AiProvider.CLAUDE, null);
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    /** 키로 그 회사의 모델 목록을 받아 고르게 한다. 목록을 못 받으면 기본 모델과 직접 입력만 보여 준다. */
    private static void models(MainActivity owner, RenameSession session, AiProvider provider) {
        owner.toastText(provider.label + " 모델 목록을 불러오는 중이에요.");
        String key = session.aiKey(provider);
        new Thread(() -> {
            List<AiModels.Model> fetched;
            String problem = null;
            try {
                fetched = AiModels.fetch(provider, key);
                if (fetched.isEmpty()) problem = "쓸 수 있는 모델을 찾지 못했어요.";
            } catch (GeminiTitles.Failure failure) {
                fetched = new ArrayList<>();
                problem = failure.getMessage();
            } catch (Exception e) {
                fetched = new ArrayList<>();
                problem = "모델 목록을 받지 못했어요. 인터넷 연결을 확인하세요.";
            }
            List<AiModels.Model> found = fetched;
            String note = problem;
            owner.runOnUiThread(() -> {
                if (owner.isFinishing() || owner.isDestroyed()) return;
                String chosen = session.aiModel(provider);
                List<AiModels.Model> list = AiModels.withChoice(found, chosen);
                if (found.isEmpty()) list = AiModels.withChoice(AiModels.withChoice(list, provider.defaultModel), chosen);
                List<AiModels.Model> options = list;
                String[] labels = new String[options.size() + 1];
                int selected = -1;
                for (int i = 0; i < options.size(); i++) {
                    AiModels.Model model = options.get(i);
                    labels[i] = (model.label.equals(model.id) ? model.id : model.label + " · " + model.id)
                            + (model.id.equals(provider.defaultModel) ? " (기본)" : "");
                    if (model.id.equals(chosen)) selected = i;
                }
                labels[options.size()] = "직접 입력…";
                AlertDialog.Builder builder = new AlertDialog.Builder(owner)
                        .setTitle(provider.label + " 모델" + (note == null ? "" : " · " + note))
                        .setSingleChoiceItems(labels, selected, (dialog, index) -> {
                            dialog.dismiss();
                            if (index == options.size()) {
                                typeModel(owner, session, provider);
                            } else {
                                session.setAiModel(provider, options.get(index).id);
                                session.changed();
                                owner.toastText(provider.label + " 모델: " + options.get(index).id);
                            }
                        })
                        .setNegativeButton("취소", null);
                if (!chosen.equals(provider.defaultModel)) {
                    builder.setNeutralButton("기본값으로", (dialog, which) -> {
                        session.setAiModel(provider, null);
                        session.changed();
                    });
                }
                builder.show();
            });
        }, "model-list").start();
    }

    private static void typeModel(MainActivity owner, RenameSession session, AiProvider provider) {
        EditText input = new EditText(owner);
        input.setSingleLine(true);
        input.setHint(provider.defaultModel);
        input.setText(session.aiModel(provider));
        input.setSelectAllOnFocus(true);
        LinearLayout body = new LinearLayout(owner);
        int pad = (int) (20 * owner.getResources().getDisplayMetrics().density);
        body.setPadding(pad, pad / 2, pad, 0);
        body.addView(input, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(owner)
                .setTitle(provider.label + " 모델 이름")
                .setMessage("예: " + provider.defaultModel + ". 틀린 이름이면 이름 짓기를 할 때 알려 드려요.")
                .setView(body)
                .setNegativeButton("취소", null)
                .setPositiveButton("저장", null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String model = input.getText().toString().trim();
            if (!AiModels.validModel(model)) {
                input.setError("영문·숫자·점(.)·붙임표(-)·밑줄(_)만 쓸 수 있어요.");
                return;
            }
            session.setAiModel(provider, model);
            session.changed();
            dialog.dismiss();
        }));
        dialog.show();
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
