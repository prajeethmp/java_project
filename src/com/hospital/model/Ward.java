package com.hospital.model;

public record Ward(
        String name,
        int totalBeds,
        int availableBeds
) {
}
