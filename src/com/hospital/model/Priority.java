package com.hospital.model;

public enum Priority {
    CRITICAL(1),
    URGENT(2),
    NORMAL(3);

    private final int rank;

    Priority(int rank) {
        this.rank = rank;
    }

    public int getRank() {
        return rank;
    }

    public static Priority fromInput(String raw) {
        if (raw == null) {
            return NORMAL;
        }
        return switch (raw.trim().toUpperCase()) {
            case "1", "CRITICAL", "C" -> CRITICAL;
            case "2", "URGENT", "U" -> URGENT;
            default -> NORMAL;
        };
    }
}
