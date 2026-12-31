package org.vosk.demo;

import android.text.Html;


import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class FreeTranslator {
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .callTimeout(5, TimeUnit.SECONDS).build();
    private final String language;
    private final int[] failures = new int[2];

    FreeTranslator(String language) {
        this.language = language;
    }

    String translate(String source, BooleanSupplier stopped, java.util.function.Consumer<String> progress) {
        for (int index = 0; index < failures.length && !stopped.getAsBoolean(); index++) {
            if (failures[index] >= 2) continue;
            progress.accept(index == 0 ? "Google" : "MyMemory");
            try {
                String result = index == 0 ? google(source) : myMemory(source, stopped);
                failures[index] = 0;
                return result;
            } catch (Exception failure) {
                failures[index]++;
            }
        }
        return null;
    }

    private String google(String source) throws Exception {
        HttpUrl url = new HttpUrl.Builder().scheme("https").host("translate.googleapis.com")
                .addPathSegments("translate_a/single").addQueryParameter("client", "gtx")
                .addQueryParameter("sl", language).addQueryParameter("tl", "zh-CN")
                .addQueryParameter("dt", "t").addQueryParameter("q", source).build();
        JSONArray segments = new JSONArray(get(url)).getJSONArray(0);
        StringBuilder translated = new StringBuilder();
        for (int i = 0; i < segments.length(); i++) {
            JSONArray segment = segments.getJSONArray(i);
            if (!segment.isNull(0)) translated.append(segment.getString(0));
        }
        return requireText(translated.toString());
    }

    private String myMemory(String source, BooleanSupplier stopped) throws Exception {
        StringBuilder translated = new StringBuilder();
        for (String chunk : chunks(source)) {
            if (stopped.getAsBoolean()) throw new IOException("Translation interrupted");
            HttpUrl url = new HttpUrl.Builder().scheme("https").host("api.mymemory.translated.net")
                    .addPathSegment("get").addQueryParameter("q", chunk)
                    .addQueryParameter("langpair", language + "|zh-CN").build();
            JSONObject response = new JSONObject(get(url));
            if (response.getInt("responseStatus") != 200 || response.optBoolean("quotaFinished")) {
                throw new IOException("MyMemory request failed");
            }
            String result = response.getJSONObject("responseData").getString("translatedText");
            translated.append(requireText(Html.fromHtml(result, Html.FROM_HTML_MODE_LEGACY).toString()));
        }
        return requireText(translated.toString());
    }

    static List<String> chunks(String text) {
        List<String> chunks = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = start;
            int lastSpace = start;
            int bytes = 0;
            while (end < text.length()) {
                int codePoint = text.codePointAt(end);
                int length = Character.charCount(codePoint);
                int size = text.substring(end, end + length).getBytes(StandardCharsets.UTF_8).length;
                if (bytes + size > 500) break;
                bytes += size;
                end += length;
                if (Character.isWhitespace(codePoint)) lastSpace = end;
            }
            if (end < text.length() && lastSpace > start) end = lastSpace;
            String chunk = text.substring(start, end).trim();
            if (!chunk.isEmpty()) chunks.add(chunk);
            start = end;
        }
        return chunks;
    }

    private static String get(HttpUrl url) throws IOException {
        try (Response response = HTTP.newCall(new Request.Builder().url(url).build()).execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IOException("Translation request failed");
            }
            return response.body().string();
        }
    }

    private static String requireText(String text) throws IOException {
        if (text == null || text.trim().isEmpty()) throw new IOException("Empty translation");
        return text.trim();
    }
}
