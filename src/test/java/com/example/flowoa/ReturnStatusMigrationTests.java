package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import com.example.flowoa.config.ReturnStatusMigration;

class ReturnStatusMigrationTests {
    @Test
    void legacyEnumsCanBeExtendedTwiceWithoutLosingRows() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:legacy_status;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("create table applications (id bigint primary key, status enum('PENDING','APPROVED') not null)");
        jdbc.execute("create table approval_tasks (id bigint primary key, status enum('PENDING','WAITING') not null)");
        jdbc.update("insert into applications values (1,'APPROVED')");
        jdbc.update("insert into approval_tasks values (1,'WAITING')");
        var migration = new ReturnStatusMigration(jdbc);
        migration.run(null);
        migration.run(null);
        jdbc.update("insert into applications values (2,'RETURNED')");
        jdbc.update("insert into approval_tasks values (2,'RETURNED')");
        assertThat(jdbc.queryForList("select status from applications order by id", String.class))
                .containsExactly("APPROVED", "RETURNED");
        assertThat(jdbc.queryForList("select status from approval_tasks order by id", String.class))
                .containsExactly("WAITING", "RETURNED");
    }
}
