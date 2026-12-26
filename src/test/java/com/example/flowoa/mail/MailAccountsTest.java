package com.example.flowoa.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;

import com.example.flowoa.domain.Department;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.domain.Role;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

class MailAccountsTest {
    @TempDir Path home;
    private final EmployeeRepository employees = mock(EmployeeRepository.class);
    private final MailService mail = mock(MailService.class);
    private final MockEnvironment env = new MockEnvironment();
    private final MailAccounts accounts = new MailAccounts(employees, mail, env);
    private final MailDirectory directory = new MailDirectory(employees, accounts);
    private final Employee admin = employee(1, "admin", "管理部");
    private final Employee staff = employee(9, "zhangwei", "产品部");

    @BeforeEach
    void setUp() throws IOException {
        env.setProperty("user.home", home.toString());
        Path file = Files.createDirectories(home.resolve(".flowoa/mail/local")).resolve("accounts.json");
        credentials(file, """
                {"admin":{"address":"oa-admin@flowoa.test","password":"private"},
                 "zhangwei":{"address":"zhangwei@flowoa.test","password":"secret"}}
                """);
        when(mail.status()).thenReturn(new MailService.Status("ready", "local", "flowoa.test"));
    }

    @Test
    void directoryAndAccessUseStableSeededIdentityAndAnOrdinaryAdminMailbox() throws Exception {
        var disabled = employee(8, "finance2", "财务部");
        disabled.setEnabled(false);
        var unlinked = employee(13, "newuser", "技术部");
        assertThat(directory.available(new OaUserDetails(admin), List.of(admin, disabled, staff, unlinked)))
                .containsOnlyKeys(9L, 1L).containsEntry(9L, "zhangwei@flowoa.test").containsEntry(1L, "oa-admin@flowoa.test");
        assertThat(directory.recipient(9).email()).isEqualTo("zhangwei@flowoa.test");
        assertThat(directory.available(new OaUserDetails(unlinked), List.of(staff))).isEmpty();
        assertThatThrownBy(() -> directory.recipient(13)).isInstanceOf(MailException.class);
        admin.setEmail("admin@flowoa.test");
        var credentials = accounts.current(new OaUserDetails(admin));
        assertThat(credentials.address()).isEqualTo("oa-admin@flowoa.test");
        assertThat(credentials.toString()).doesNotContain("private");
        assertThat(new ObjectMapper().writeValueAsString(credentials)).doesNotContain("private", "password");
    }

    @Test
    void disabledReassignedOrOutdatedSessionsFailClosed() {
        var oldSession = new OaUserDetails(staff);
        staff.setEnabled(false);
        assertThat(directory.available(new OaUserDetails(admin), List.of(staff))).isEmpty();
        assertThatThrownBy(() -> directory.recipient(9)).isInstanceOf(MailException.class);
        assertThatThrownBy(() -> accounts.current(oldSession)).isInstanceOf(MailException.class);
        staff.setEnabled(true);
        assertThatThrownBy(() -> accounts.current(oldSession)).isInstanceOf(MailException.class);
        var reassigned = employee(99, "zhangwei", "客服部");
        assertThatThrownBy(() -> accounts.current(new OaUserDetails(reassigned))).isInstanceOf(MailException.class);
        assertThat(directory.available(new OaUserDetails(admin), List.of(reassigned))).isEmpty();
        assertThatThrownBy(() -> directory.recipient(99)).isInstanceOf(MailException.class);
    }

    @Test
    void externalRequiresAnExplicitFileAndMatchingEmployeeId() throws IOException {
        when(mail.status()).thenReturn(new MailService.Status("ready", "external", "example.org"));
        var actor = new OaUserDetails(staff);
        assertThatThrownBy(() -> accounts.current(actor)).isInstanceOf(MailException.class);
        Path file = home.resolve("external.json");
        env.setProperty("OA_MAIL_ACCOUNTS_FILE", file.toString());
        credentials(file, """
                {"zhangwei":{"employeeId":9,"address":"wei@example.org","password":"external"}}
                """);
        assertThat(accounts.current(actor).address()).isEqualTo("wei@example.org");
        credentials(file, """
                {"zhangwei":{"employeeId":10,"address":"wei@example.org","password":"external"}}
                """);
        assertThatThrownBy(() -> accounts.current(actor)).isInstanceOf(MailException.class);
        when(mail.status()).thenReturn(new MailService.Status("unavailable", "external", "example.org"));
        assertThatThrownBy(accounts::directory).isInstanceOf(MailException.class);
    }

    @Test
    void malformedOrPublicFilesCannotLeakCredentialsOrBindAReservedAccount() throws IOException {
        when(mail.status()).thenReturn(new MailService.Status("ready", "external", "flowoa.test"));
        Path file = home.resolve("external.json");
        env.setProperty("OA_MAIL_ACCOUNTS_FILE", file.toString());
        var actor = new OaUserDetails(staff);
        for (String address : List.of("admin@flowoa.test", "v@external.test", "v\r\n@flowoa.test")) {
            credentials(file, """
                    {"zhangwei":{"employeeId":9,"address":"%s","password":"do-not-log"}}
                    """.formatted(address));
            assertThatThrownBy(() -> accounts.current(actor)).isInstanceOf(MailException.class)
                    .hasMessageNotContaining("do-not-log").hasNoCause();
        }
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            credentials(file, """
                    {"zhangwei":{"employeeId":9,"address":"wei@flowoa.test","password":"do-not-log"}}
                    """);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
            assertThatThrownBy(() -> accounts.current(actor)).isInstanceOf(MailException.class);
        }
    }

    private void credentials(Path file, String text) throws IOException {
        Files.writeString(file, text);
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    private Employee employee(long id, String name, String department) {
        var employee = new Employee();
        employee.setId(id);
        employee.setUsername(name);
        employee.setFullName(name);
        employee.setRole(id == 1 ? Role.ADMIN : Role.EMPLOYEE);
        employee.setDepartment(new Department());
        employee.getDepartment().setName(department);
        when(employees.findById(id)).thenReturn(Optional.of(employee));
        return employee;
    }
}
