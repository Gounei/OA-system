package com.example.flowoa.service;

import java.time.YearMonth;

public final class CacheNames {

    public static final String DASHBOARD = "dashboardStats";
    public static final String FLOWS = "flows";
    public static final String DEPARTMENTS = "departments";
    public static final String UNREAD_COUNTS = "unreadCounts";
    public static final String PENDING_COUNTS = "pendingCounts";

    public static String dashboard(Long owner, YearMonth month) {
        return (owner == null ? "company" : "mine:" + owner) + ":" + month;
    }

    private CacheNames() {
    }
}
