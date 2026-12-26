package com.kja.migboard;

import com.kja.migboard.account.*;
import java.nio.file.*;
import java.sql.*;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"mig.demo-seed=false"})
@AutoConfigureMockMvc
class LegacyAccountMigrationTest {
    private static final String URL=prepareLegacyDatabase();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",()->URL);
    }
    private static String prepareLegacyDatabase() {
        try {
            String url="jdbc:sqlite:"+Files.createTempFile(Path.of("target"),"legacy-roles-",".sqlite").toAbsolutePath();
            try(var connection=DriverManager.getConnection(url);var statement=connection.createStatement()) {
                // 이전 릴리스의 4종 역할 제약을 가진 DB를 먼저 준비합니다.
                statement.execute("""
                    CREATE TABLE app_account(id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE,
                    owner_key TEXT NOT NULL UNIQUE, display_name TEXT NOT NULL, password_hash TEXT NOT NULL,
                    role TEXT NOT NULL CHECK(role IN ('ADMIN','BUSINESS','DA','ETL')), enabled INTEGER NOT NULL DEFAULT 1,
                    version INTEGER NOT NULL DEFAULT 1, created_at TEXT NOT NULL, updated_at TEXT NOT NULL, deleted_at TEXT)
                    """);
                try(var insert=connection.prepareStatement("INSERT INTO app_account(username,owner_key,display_name,password_hash,role,created_at,updated_at) VALUES(?,?,?,?,?,?,?)")) {
                    var encoder=new BCryptPasswordEncoder();
                    for(String[] row:new String[][]{{"admin","ADMIN"},{"business","BUSINESS"},{"da","DA"},{"etl","ETL"}}) {
                        insert.setString(1,row[0]); insert.setString(2,row[0]); insert.setString(3,row[0]);
                        insert.setString(4,encoder.encode("old-"+row[0]+"-password")); insert.setString(5,row[1]);
                        insert.setString(6,Instant.now().toString()); insert.setString(7,Instant.now().toString()); insert.executeUpdate();
                    }
                }
            }
            return url;
        } catch(Exception e) { throw new IllegalStateException(e); }
    }
    @Autowired MockMvc mvc;
    @Autowired AccountMapper accounts;
    @Autowired AccountBootstrap bootstrap;
    @Test void oldRolesRetireWithoutChangingRetainedCredentialsAndCannotReturn() throws Exception {
        for(String username:new String[]{"da","etl"}) {
            var retired=accounts.byUsername(username);
            assertThat(retired.role()).isEqualTo("ADMIN"); assertThat(retired.enabled()).isFalse();
            assertThat(retired.deletedAt()).isNotNull(); assertThat(retired.version()).isEqualTo(2);
            assertThat(accounts.usernameReserved(username)).isTrue();
            mvc.perform(formLogin().user(username).password("old-"+username+"-password")).andExpect(unauthenticated());
        }
        var admin=(MockHttpSession)mvc.perform(formLogin().user("admin").password("old-admin-password"))
            .andExpect(authenticated().withRoles("ADMIN")).andReturn().getRequest().getSession(false);
        mvc.perform(get("/admin/accounts").session(admin)).andExpect(status().isOk());
        mvc.perform(get("/etl/plans").session(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/etl/plans").session(admin)).andExpect(status().isOk());
        mvc.perform(formLogin().user("business").password("old-business-password")).andExpect(authenticated().withRoles("BUSINESS"));
        bootstrap.run(null);
        assertThat(accounts.byUsername("da").version()).isEqualTo(2);
        try(var connection=DriverManager.getConnection(URL);var statement=connection.createStatement()) {
            try(var rows=statement.executeQuery("SELECT COUNT(*) FROM app_account WHERE deleted_at IS NULL AND enabled=1")) {
                rows.next(); assertThat(rows.getInt(1)).isEqualTo(2);
            }
            assertThatThrownBy(()->statement.executeUpdate("UPDATE app_account SET role='DA' WHERE username='business'"))
                .isInstanceOf(SQLException.class).hasMessageContaining("Unsupported account role");
        }
    }
}
