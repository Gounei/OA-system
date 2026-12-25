package com.example.flowoa.dto;

public class CacheInfo {

    private final String name;
    private final String label;
    private final String description;
    private final long keyCount;
    private final long ttlMinutes;

    public CacheInfo(String name, String label, String description, long keyCount, long ttlMinutes) {
        this.name = name;
        this.label = label;
        this.description = description;
        this.keyCount = keyCount;
        this.ttlMinutes = ttlMinutes;
    }

    public String getName() {
        return name;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public long getKeyCount() {
        return keyCount;
    }

    public long getTtlMinutes() {
        return ttlMinutes;
    }
}
