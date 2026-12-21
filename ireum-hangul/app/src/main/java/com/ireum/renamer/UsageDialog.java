package com.ireum.renamer;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

final class UsageDialog {
    private static final String[] ENGINES = {"google", "hy-mt2", "hy-mt3"};
    private static final String[] LABELS = {"Google 기기 번역", "Hy-MT2", "Hy-MT3"};
    private static final String PREFS = "api_usage";

    private UsageDialog() { }

    static void recordTranslation(Context context, String engine) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putLong("count_" + engine, prefs.getLong("count_" + engine, 0) + 1).apply();
    }

    static void recordDownload(Context context, String engine, long bytes) {
        if (bytes <= 0) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        prefs.edit().putLong("bytes_" + engine, prefs.getLong("bytes_" + engine, 0) + bytes).apply();
    }

    static void show(Activity activity) {
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        StringBuilder content = new StringBuilder();
        for (int i = 0; i < ENGINES.length; i++) {
            String engine = ENGINES[i];
            long count = prefs.getLong("count_" + engine, 0);
            long bytes = prefs.getLong("bytes_" + engine, 0);
            content.append(LABELS[i]).append("\n번역 ").append(count).append("건 · 모델 내려받기 ")
                    .append(String.format(Locale.KOREAN, "%.1f MB", bytes / 1_000_000.0))
                    .append("\n번역 API 비용 0원\n\n");
        }
        for (AiProvider provider : AiProvider.values()) {
            long ai = prefs.getLong("count_" + provider.id, 0);
            content.append("내용으로 이름 짓기 (").append(provider.label).append(")\n사진 ").append(ai)
                    .append("장 전송 · 요금은 입력한 API 키의 ").append(provider.company).append(" 계정에 청구돼요.\n\n");
        }
        content.append("기기에서 처리한 완료 건수를 표시해요. 별도 유료 번역 API를 호출하지 않아요. 통신사 데이터 요금은 사용 환경에 따라 달라질 수 있어요.");
        new AlertDialog.Builder(activity).setTitle("번역 사용량과 비용")
                .setMessage(content.toString()).setPositiveButton("확인", null).show();
    }
}
