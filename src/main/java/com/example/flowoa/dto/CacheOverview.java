package com.example.flowoa.dto;

import java.util.ArrayList;
import java.util.List;

public class CacheOverview {

    private boolean online;
    private String memoryUsed = "-";
    private long connectedClients;
    private long uptimeDays;
    private long hits;
    private long misses;
    private String redisVersion = "-";
    private List<CacheInfo> caches = new ArrayList<>();

    public boolean isOnline() {
        return online;
    }

    public void setOnline(boolean online) {
        this.online = online;
    }

    public String getMemoryUsed() {
        return memoryUsed;
    }

    public void setMemoryUsed(String memoryUsed) {
        this.memoryUsed = memoryUsed;
    }

    public long getConnectedClients() {
        return connectedClients;
    }

    public void setConnectedClients(long connectedClients) {
        this.connectedClients = connectedClients;
    }

    public long getUptimeDays() {
        return uptimeDays;
    }

    public void setUptimeDays(long uptimeDays) {
        this.uptimeDays = uptimeDays;
    }

    public long getHits() {
        return hits;
    }

    public void setHits(long hits) {
        this.hits = hits;
    }

    public long getMisses() {
        return misses;
    }

    public void setMisses(long misses) {
        this.misses = misses;
    }

    public String getRedisVersion() {
        return redisVersion;
    }

    public void setRedisVersion(String redisVersion) {
        this.redisVersion = redisVersion;
    }

    public List<CacheInfo> getCaches() {
        return caches;
    }

    public void setCaches(List<CacheInfo> caches) {
        this.caches = caches;
    }
}
