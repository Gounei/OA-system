package com.example.flowoa.web;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;

/**
 * 分页页面展示辅助工具。
 */
public final class PageSupport {

    private PageSupport() {
    }

    public static List<Integer> numbers(Page<?> page) {
        List<Integer> numbers = new ArrayList<>();
        int total = page.getTotalPages();
        if (total == 0) {
            return numbers;
        }
        int current = page.getNumber();
        int start = Math.max(0, current - 2);
        int end = Math.min(total - 1, current + 2);
        for (int i = start; i <= end; i++) {
            numbers.add(i);
        }
        return numbers;
    }

    public static int clamp(int page) {
        return Math.max(page, 0);
    }
}
