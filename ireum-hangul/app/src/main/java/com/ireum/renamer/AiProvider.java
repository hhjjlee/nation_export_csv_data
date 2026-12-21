package com.ireum.renamer;

import android.os.CancellationSignal;

import java.io.IOException;

/** 사진 내용으로 이름을 지을 때 쓰는 AI 서비스. */
enum AiProvider {
    GEMINI("gemini", "Gemini", "Google Gemini", "Google", "Google로", "gemini_key", "consent", GeminiTitles.MODEL),
    CLAUDE("claude", "Claude", "Anthropic Claude", "Anthropic", "Anthropic으로", "claude_key", "consent_claude",
            ClaudeTitles.MODEL);

    final String id;
    final String label;
    final String fullName;
    final String company;
    /** 조사까지 붙인 회사 이름(구글로, 앤트로픽으로). */
    final String toCompany;
    final String keyPref;
    /** 사진을 받는 회사가 다르므로 동의도 서비스마다 따로 받는다. */
    final String consentPref;
    final String defaultModel;

    AiProvider(String id, String label, String fullName, String company, String toCompany, String keyPref, String consentPref,
               String defaultModel) {
        this.id = id;
        this.label = label;
        this.fullName = fullName;
        this.company = company;
        this.toCompany = toCompany;
        this.keyPref = keyPref;
        this.consentPref = consentPref;
        this.defaultModel = defaultModel;
    }

    static AiProvider from(String id) {
        for (AiProvider provider : values()) {
            if (provider.id.equals(id)) return provider;
        }
        return GEMINI;
    }

    String modelPref() {
        return id + "_model";
    }

    String title(String key, String model, byte[] jpeg, CancellationSignal signal)
            throws GeminiTitles.Failure, IOException {
        return this == CLAUDE ? ClaudeTitles.title(key, model, jpeg, signal) : GeminiTitles.title(key, model, jpeg, signal);
    }
}
