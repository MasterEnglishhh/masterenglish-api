package com.masterenglish.api.modules.practice.service.impl;

enum ToeicPart {
    P1(
            1,
            "LISTENING",
            "Mô tả tranh",
            "Nghe 4 câu mô tả một bức ảnh, chọn câu đúng nhất. Câu mô tả không in trên đề."),
    P2(
            2,
            "LISTENING",
            "Hỏi – đáp",
            "Nghe một câu hỏi hoặc câu nói và 3 lời đáp, chọn lời đáp phù hợp."),
    P3(
            3,
            "LISTENING",
            "Đoạn hội thoại",
            "Nghe hội thoại 2–3 người, trả lời 3 câu hỏi. Một số câu dùng bảng hoặc hình."),
    P4(
            4,
            "LISTENING",
            "Bài nói ngắn",
            "Nghe bài nói của một người, trả lời 3 câu hỏi. Một số câu dùng bảng hoặc hình."),
    P5(5, "READING", "Hoàn thành câu", "Chọn từ hoặc cụm từ điền vào chỗ trống trong câu."),
    P6(
            6,
            "READING",
            "Hoàn thành đoạn văn",
            "Điền 4 chỗ trống trong một văn bản, có chỗ trống là nguyên một câu."),
    P7(
            7,
            "READING",
            "Đọc hiểu",
            "Đọc 1–3 văn bản (email, quảng cáo, tin nhắn…) và trả lời câu hỏi.");

    private final int number;
    private final String section;
    private final String titleVi;
    private final String descriptionVi;

    ToeicPart(int number, String section, String titleVi, String descriptionVi) {
        this.number = number;
        this.section = section;
        this.titleVi = titleVi;
        this.descriptionVi = descriptionVi;
    }

    int number() {
        return number;
    }

    String section() {
        return section;
    }

    String titleVi() {
        return titleVi;
    }

    String descriptionVi() {
        return descriptionVi;
    }

    static ToeicPart of(int number) {
        for (ToeicPart part : values()) {
            if (part.number == number) {
                return part;
            }
        }
        throw new IllegalArgumentException("Unknown TOEIC part: " + number);
    }
}
