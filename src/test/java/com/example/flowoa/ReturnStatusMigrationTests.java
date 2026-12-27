package com.example.flowoa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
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

    @Test
    void legacyTypesCanAcceptRoomApplicationsWithoutChangingRowsOrUniqueKeys() {
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:legacy_types;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
        var tables = List.of("approval_flows", "applications", "application_drafts");
        for (String table : tables) {
            jdbc.execute("create table " + table + " (id bigint primary key, "
                    + "type enum('EXPENSE','LEAVE','PROCUREMENT','SEAL','TRIP') not null)");
            jdbc.update("insert into " + table + " values (1,'SEAL')");
        }
        jdbc.execute("create unique index uk_flow_type on approval_flows(type)");
        var migration = new ReturnStatusMigration(jdbc);
        migration.run(null);
        migration.run(null);
        for (String table : tables) {
            jdbc.update("insert into " + table + " values (2,'ROOM')");
            assertThat(jdbc.queryForList("select type from " + table + " order by id", String.class))
                    .containsExactly("SEAL", "ROOM");
        }
        assertThatThrownBy(() -> jdbc.update("insert into approval_flows values (3,'ROOM')"))
                .isInstanceOf(DuplicateKeyException.class);
    }
}
