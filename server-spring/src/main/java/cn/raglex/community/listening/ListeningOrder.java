package cn.raglex.community.listening;

import cn.raglex.community.shared.ApiError;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

final class ListeningOrder {
    private ListeningOrder() {}

    record Policy(boolean priority, boolean senior, LocalDate registrationUntil, LocalDate expiresOn) {
        boolean open(LocalDate today) {
            return expiresOn == null || !today.isAfter(expiresOn);
        }
    }

    static boolean recent(String publishedAt, Instant now) {
        if (publishedAt == null || publishedAt.isBlank()) return false;
        try {
            Instant published = Instant.parse(publishedAt);
            return !published.isAfter(now) && !published.isBefore(now.minus(Duration.ofDays(7)));
        } catch (DateTimeParseException legacyTimestamp) {
            return false;
        }
    }

    static boolean applies(List<String> buildings, String building) {
        return building.isEmpty() || buildings.isEmpty() || buildings.contains(building);
    }

    static String building(String input) {
        if (input == null || input.isBlank()) return "";
        if (input.matches("[1-9][0-9]{0,3}号楼")) return input;
        throw new ApiError(400, "请选择有效楼栋");
    }

    static LocalDate date(String input) {
        if (input == null || input.isEmpty()) return null;
        try {
            if (!input.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || input.startsWith("0000"))
                throw new DateTimeParseException("date", input, 0);
            return LocalDate.parse(input);
        } catch (DateTimeParseException invalid) {
            throw new ApiError(400, "日期格式为 YYYY-MM-DD");
        }
    }
}

