package com.example.flowoa.config;

import java.util.Arrays;
import java.util.stream.Collectors;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.TaskStatus;

/** Hibernate update 不会扩展旧版 H2 的原生 ENUM。只在本地 H2 自动建表模式补齐已知旧枚举。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name = "spring.jpa.hibernate.ddl-auto", havingValue = "update")
public class ReturnStatusMigration implements ApplicationRunner {
    private final JdbcTemplate jdbc;

    public ReturnStatusMigration(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        String database = jdbc.execute((ConnectionCallback<String>) c -> c.getMetaData().getDatabaseProductName());
        if (!"H2".equals(database)) return;
        extend("applications", "status", ApplicationStatus.values());
        extend("approval_tasks", "status", TaskStatus.values());
        extend("approval_flows", "type", ApplicationType.values());
        extend("applications", "type", ApplicationType.values());
        extend("application_drafts", "type", ApplicationType.values());
    }

    private void extend(String table, String column, Enum<?>[] values) {
        var previous = jdbc.queryForList("""
                select e.value_name from information_schema.enum_values e
                join information_schema.columns c on e.object_schema = c.table_schema
                  and e.object_name = c.table_name and e.enum_identifier = c.dtd_identifier
                where e.object_schema = current_schema() and lower(c.table_name) = ?
                  and lower(c.column_name) = ?
                """, String.class, table, column);
        if (previous.isEmpty()) return;
        var allowed = Arrays.stream(values).map(Enum::name).sorted().toList();
        if (!allowed.containsAll(previous)) throw new IllegalStateException(table + "." + column + " 含有未知值，请核对数据后升级");
        if (previous.containsAll(allowed)) return;
        String names = allowed.stream().map(s -> "'" + s + "'").collect(Collectors.joining(","));
        jdbc.execute("alter table " + table + " alter column " + column + " enum(" + names + ") not null");
    }
}
