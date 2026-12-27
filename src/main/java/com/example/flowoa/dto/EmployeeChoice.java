package com.example.flowoa.dto;

/** 选人所需的展示字段。搜索支持邮箱，但结果不会返回邮箱和账号资料。 */
public record EmployeeChoice(Long id, String name, String code, String unit, String job) {}
