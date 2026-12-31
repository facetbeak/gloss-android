package org.vosk.demo;

final class SubtitlePreview {
    final String service;
    final int percent;
    final int recognized;
    final int pending;
    final int missing;
    final String original;
    final String translating;
    final String latestOriginal;
    final String latestTranslation;

    SubtitlePreview(int percent, int recognized, int pending, int missing, String original,
                    String translating, String latestOriginal, String latestTranslation) {
        this(percent, recognized, pending, missing, original, translating, latestOriginal, latestTranslation, "");
    }

    SubtitlePreview(int percent, int recognized, int pending, int missing, String original,
                    String translating, String latestOriginal, String latestTranslation, String service) {
        this.service = service;
        this.percent = percent;
        this.recognized = recognized;
        this.pending = pending;
        this.missing = missing;
        this.original = original;
        this.translating = translating;
        this.latestOriginal = latestOriginal;
        this.latestTranslation = latestTranslation;
    }
}
