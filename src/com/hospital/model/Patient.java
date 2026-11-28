package com.hospital.model;

public record Patient(
        int id,
        String name,
        String symptoms,
        Priority priority,
        String status,
        String assignedDoctor
) {
}
