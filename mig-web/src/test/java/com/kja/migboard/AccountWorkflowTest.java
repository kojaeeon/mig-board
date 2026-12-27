package com.kja.migboard;

import com.fasterxml.jackson.databind.*;
import com.kja.migboard.account.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:sqlite:file:accounttest?mode=memory&cache=shared", "mig.demo-seed=false",
    "MIGBOARD_ADMIN_PASSWORD=test-admin", "MIGBOARD_BUSINESS_PASSWORD=test-business"})
@AutoConfigureMockMvc
class AccountWorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired AccountMapper accounts;
    @Autowired AccountBootstrap bootstrap;
    @Autowired BCryptPasswordEncoder encoder;
    private JsonNode create(String username,String password,int status) throws Exception {
        return json.readTree(mvc.perform(post("/api/admin/accounts").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("username",username,"displayName","업무 담당자","password",password))))
            .andExpect(status().is(status)).andReturn().getResponse().getContentAsByteArray());
    }
    private JsonNode update(long id,String username,String password,boolean enabled,int version,int status) throws Exception {
        return json.readTree(mvc.perform(put("/api/admin/accounts/"+id).with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(Map.of("username",username,"displayName","수정된 담당자","password",password,"enabled",enabled,"version",version))))
            .andExpect(status().is(status)).andReturn().getResponse().getContentAsByteArray());
    }
    private MockHttpSession login(String username,String password) throws Exception {
        return (MockHttpSession)mvc.perform(formLogin().user(username).password(password)).andExpect(authenticated().withUsername(username))
            .andReturn().getRequest().getSession(false);
    }
    @Test void lifecyclePreservesOwnershipAndRevokesSessions() throws Exception {
        var account=create("analyst01","original-pass",200); long id=account.get("id").asLong();
        assertThat(account.has("passwordHash")).isFalse();
        var stored=accounts.find(id);
        assertThat(stored.passwordHash()).isNotEqualTo("original-pass"); assertThat(encoder.matches("original-pass",stored.passwordHash())).isTrue();
        var session=login("analyst01","original-pass");
        String mapping="""
            {"track":"ORACLE_TIBERO","sourceTable":"SOURCE","sourceColumn":"ID","targetTable":"TARGET","targetColumn":"ID","businessName":"담당 매핑","transformRule":"보존"}
            """;
        var result=mvc.perform(post("/api/mappings").session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapping))
            .andExpect(status().isCreated()).andReturn();
        long mappingId=json.readTree(result.getResponse().getContentAsByteArray()).get("id").asLong();
        update(id,"analyst02","",true,1,200);
        mvc.perform(get("/api/mappings").session(session)).andExpect(status().isUnauthorized());
        var renamed=login("analyst02","original-pass");
        mvc.perform(put("/api/mappings/"+mappingId+"?version=1").session(renamed).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(mapping))
            .andExpect(status().isOk()).andExpect(jsonPath("$.owner").value("analyst01"));
        mvc.perform(get("/api/mappings/"+mappingId+"/history").session(renamed)).andExpect(jsonPath("$[0].actor").value("analyst02"));
        update(id,"analyst02","changed-pass",true,2,200);
        mvc.perform(get("/api/mappings").session(renamed)).andExpect(status().isUnauthorized());
        mvc.perform(formLogin().user("analyst02").password("original-pass")).andExpect(unauthenticated());
        var changed=login("analyst02","changed-pass");
        update(id,"analyst02","",false,3,200);
        mvc.perform(get("/api/mappings").session(changed)).andExpect(status().isUnauthorized());
        mvc.perform(formLogin().user("analyst02").password("changed-pass")).andExpect(unauthenticated());
        update(id,"analyst02","",true,4,200);
        var enabled=login("analyst02","changed-pass");
        mvc.perform(delete("/api/admin/accounts/"+id).with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content("{\"version\":5}")).andExpect(status().isOk());
        mvc.perform(get("/api/mappings").session(enabled)).andExpect(status().isUnauthorized());
        mvc.perform(formLogin().user("analyst02").password("changed-pass")).andExpect(unauthenticated());
        create("analyst01","replacement-pass",409); create("analyst02","replacement-pass",409);
        mvc.perform(get("/api/admin/accounts/"+id+"/history").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("changed-pass"))));
        assertThat(accounts.find(id).deletedAt()).isNotNull();
    }
    @Test void inputValidationConcurrencyAndAdministrativeBoundaries() throws Exception {
        for(String role:new String[]{"BUSINESS","DA","ETL"}) {
            mvc.perform(get("/admin/accounts").with(user("other").roles(role))).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/accounts").with(user("other").roles(role)).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        }
        mvc.perform(get("/admin/accounts").with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
        mvc.perform(post("/api/admin/accounts").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        create("Bad Username","long-password",400); create("validname","short",400);
        create("validname","가".repeat(30),400);
        var account=create("concurrent01","long-password",200); long id=account.get("id").asLong();
        update(id,"concurrent01","",true,1,200); update(id,"concurrent01","",true,1,409);
        update(accounts.byUsername("admin").id(),"admin","changed-pass",true,1,404);
        mvc.perform(get("/api/admin/accounts").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("passwordHash"))));
    }
    @Test void bootstrapKeepsRenamedAccountAndStoredPassword() throws Exception {
        var business=accounts.byUsername("business");
        update(business.id(),"renamedbusiness","persisted-pass",true,business.version(),200);
        bootstrap.run(null);
        assertThat(accounts.byUsername("business")).isNull();
        assertThat(accounts.byUsername("renamedbusiness").ownerKey()).isEqualTo("business");
        login("renamedbusiness","persisted-pass");
    }
}
