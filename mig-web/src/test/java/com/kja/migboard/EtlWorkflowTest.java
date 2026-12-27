package com.kja.migboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
    "spring.datasource.url=jdbc:sqlite:file:etltest?mode=memory&cache=shared",
    "mig.demo-seed=false", "mig.demo-directory=./target/etl-tests",
    "MIGBOARD_BUSINESS_PASSWORD=test-business", "MIGBOARD_ADMIN_PASSWORD=test-admin"
})
@AutoConfigureMockMvc
class EtlWorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    private JsonNode postJson(String path,Object body,int status) throws Exception {
        var response=mvc.perform(post("/api/etl"+path).with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)))
            .andExpect(status().is(status)).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }
    private JsonNode getJson(String path) throws Exception {
        return json.readTree(mvc.perform(get("/api/etl"+path).with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    private Map<String,Object> input(JsonNode demo) {
        return new HashMap<>(Map.of("name","SQLite test plan", "track","ORACLE_TIBERO",
            "sourceId",demo.get("sourceId").asLong(),"targetId",demo.get("targetId").asLong(),
            "mappingIds",List.of(demo.get("mappingId").asLong()),"batchSize",5,"note","테스트 데이터"));
    }
    private String targetUrl(JsonNode demo) throws Exception {
        for(var c:getJson("/connections")) if(c.get("id").asLong()==demo.get("targetId").asLong()) return c.get("endpoint").asText();
        throw new AssertionError("target missing");
    }
    @Test void sqliteMigrationAndMismatchDetection() throws Exception {
        var demo=postJson("/demo",Map.of(),200);
        var plan=postJson("/plans",input(demo),200);
        long id=plan.get("id").asLong(); String path="/plans/"+id;
        var before=getJson(path+"/comparison");
        assertThat(before.get("sourceCount").asInt()).isEqualTo(12);
        assertThat(before.get("targetCount").asInt()).isZero();
        assertThat(before.get("sourceOnlyCount").asInt()).isEqualTo(12);
        assertThat(before.get("rows").get(0).get("sourceValue").asText()).isEqualTo("0000000001");
        assertThat(before.get("rows").get(0).get("targetValue").isNull()).isTrue();
        assertThat(before.get("rows").get(0).get("status").asText()).isEqualTo("SOURCE_ONLY");
        assertThat(plan.get("mappings").get(0).get("version").asInt()).isEqualTo(3);
        postJson(path+"/execute",Map.of(),409);
        postJson(path+"/validate",Map.of(),409);
        assertThat(postJson(path+"/check",Map.of(),200).get("status").asText()).isEqualTo("READY");
        var run=postJson(path+"/execute",Map.of(),200);
        assertThat(run.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(run.get("copied").asInt()).isEqualTo(12);
        var verified=postJson(path+"/validate",Map.of(),200);
        assertThat(verified.get("status").asText()).isEqualTo("VERIFIED");
        assertThat(verified.get("source_count").asInt()).isEqualTo(12);
        assertThat(verified.get("target_count").asInt()).isEqualTo(12);
        assertThat(verified.get("mismatch_count").asInt()).isZero();
        var compared=getJson(path+"/comparison");
        assertThat(compared.get("rows").size()).isEqualTo(12);
        assertThat(compared.get("matchedCount").asInt()).isEqualTo(12);
        assertThat(compared.get("sourceOnlyCount").asInt()).isZero();
        assertThat(compared.get("targetOnlyCount").asInt()).isZero();
        for(var row:compared.get("rows")) {
            assertThat(row.get("sourceValue").asText()).isEqualTo(row.get("targetValue").asText()).startsWith("00000000");
            assertThat(row.get("status").asText()).isEqualTo("MATCH");
        }
        postJson(path+"/execute",Map.of(),409);
        try(var connection=DriverManager.getConnection(targetUrl(demo));var statement=connection.createStatement()) {
            try(var result=statement.executeQuery("SELECT ACCT_NO FROM DEMO_ACCOUNT_TARGET ORDER BY ACCT_NO LIMIT 1")) {
                assertThat(result.next()).isTrue(); assertThat(result.getString(1)).isEqualTo("0000000001");
            }
            statement.executeUpdate("UPDATE DEMO_ACCOUNT_TARGET SET ACCT_NO='CHANGED' WHERE ACCT_NO='0000000001'");
        }
        var mismatch=postJson(path+"/validate",Map.of(),200);
        assertThat(mismatch.get("status").asText()).isEqualTo("MISMATCH");
        assertThat(mismatch.get("mismatch_count").asInt()).isEqualTo(2);
        var changed=getJson(path+"/comparison");
        assertThat(changed.get("matchedCount").asInt()).isEqualTo(11);
        assertThat(changed.get("sourceOnlyCount").asInt()).isEqualTo(1);
        assertThat(changed.get("targetOnlyCount").asInt()).isEqualTo(1);
        assertThat(changed.get("rows").size()).isEqualTo(13);
        var original=changed.get("rows").get(0);
        assertThat(original.get("sourceValue").asText()).isEqualTo("0000000001");
        assertThat(original.get("targetValue").isNull()).isTrue();
        var extra=changed.get("rows").get(12);
        assertThat(extra.get("sourceValue").isNull()).isTrue();
        assertThat(extra.get("targetValue").asText()).isEqualTo("CHANGED");
        assertThat(extra.get("status").asText()).isEqualTo("TARGET_ONLY");
        assertThat(getJson("/runs").toString()).contains("MISMATCH");
        assertThat(getJson("/plans").toString()).contains("SQLite test plan");
    }
    @Test void failedBatchRollsBackAllTargetRows() throws Exception {
        var demo=postJson("/demo",Map.of(),200);
        var plan=postJson("/plans",input(demo),200);
        String path="/plans/"+plan.get("id").asLong();
        postJson(path+"/check",Map.of(),200);
        String target=targetUrl(demo);
        try(var connection=DriverManager.getConnection(target);var statement=connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_row BEFORE INSERT ON DEMO_ACCOUNT_TARGET WHEN NEW.ACCT_NO='0000000007' BEGIN SELECT RAISE(ABORT,'test failure'); END");
        }
        assertThat(postJson(path+"/execute",Map.of(),200).get("status").asText()).isEqualTo("FAILED");
        try(var connection=DriverManager.getConnection(target);var statement=connection.createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM DEMO_ACCOUNT_TARGET")) {
            rows.next(); assertThat(rows.getInt(1)).isZero();
        }
    }
    @Test void externalConnectionsCannotExecuteAndInputsAreChecked() throws Exception {
        var demo=postJson("/demo",Map.of(),200);
        var connection=postJson("/connections",Map.of("name","ODBC config","protocol","ODBC","dbType","TIBERO","endpoint","TEST_DSN","credentialRef","TEST_PASSWORD"),200);
        var input=input(demo); input.put("sourceId",connection.get("id").asLong());
        var plan=postJson("/plans",input,200); String path="/plans/"+plan.get("id").asLong();
        assertThat(postJson(path+"/check",Map.of(),200).get("status").asText()).isEqualTo("BLOCKED");
        postJson(path+"/execute",Map.of(),400);
        mvc.perform(get("/api/etl"+path+"/comparison").with(user("admin").roles("ADMIN"))).andExpect(status().isBadRequest());
        var invalid=input(demo); invalid.put("mappingIds",List.of(demo.get("mappingId").asLong(),demo.get("mappingId").asLong()));
        postJson("/plans",invalid,400);
        invalid=input(demo); invalid.put("track","TIBERO_UPGRADE"); postJson("/plans",invalid,400);
        postJson("/connections",Map.of("name","bad","protocol","JDBC","dbType","SQLITE","endpoint","not-jdbc"),400);
    }
    @Test void deletingPlanHidesItAndPreservesHistoryAndTargetData() throws Exception {
        var demo=postJson("/demo",Map.of(),200);
        long id=postJson("/plans",input(demo),200).get("id").asLong();
        String path="/plans/"+id;
        postJson(path+"/check",Map.of(),200);
        long runId=postJson(path+"/execute",Map.of(),200).get("id").asLong();
        mvc.perform(delete("/api/etl"+path).with(user("admin").roles("ADMIN")).with(csrf()))
            .andExpect(status().isNoContent());
        for(var plan:getJson("/plans")) assertThat(plan.get("id").asLong()).isNotEqualTo(id);
        for(var run:getJson("/runs")) assertThat(run.get("plan_id").asLong()).isNotEqualTo(id);
        assertThat(jdbc.queryForObject("SELECT status FROM etl_plan WHERE id=?",String.class,id)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT status FROM etl_run WHERE id=?",String.class,runId)).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT deleted_by FROM etl_plan_deletion WHERE plan_id=?",String.class,id)).isEqualTo("admin");
        assertThat(jdbc.queryForObject("SELECT deleted_at FROM etl_plan_deletion WHERE plan_id=?",String.class,id)).isNotBlank();
        try(var connection=DriverManager.getConnection(targetUrl(demo));var statement=connection.createStatement();
            var rows=statement.executeQuery("SELECT COUNT(*) FROM DEMO_ACCOUNT_TARGET")) {
            rows.next(); assertThat(rows.getInt(1)).isEqualTo(12);
        }
        for(String action:List.of("check","execute","validate")) postJson(path+"/"+action,Map.of(),404);
        mvc.perform(get("/api/etl"+path+"/comparison").with(user("admin").roles("ADMIN"))).andExpect(status().isNotFound());
        mvc.perform(delete("/api/etl"+path).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
    }
    @Test void deletingDraftPlanAndRunningPlanProtection() throws Exception {
        var demo=postJson("/demo",Map.of(),200);
        long id=postJson("/plans",input(demo),200).get("id").asLong();
        String path="/api/etl/plans/"+id;
        jdbc.update("UPDATE etl_plan SET status='RUNNING' WHERE id=?",id);
        mvc.perform(delete(path).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isConflict());
        jdbc.update("UPDATE etl_plan SET status='DRAFT' WHERE id=?",id);
        jdbc.update("INSERT INTO etl_run(plan_id,status,started_at) VALUES(?,'RUNNING','test')",id);
        mvc.perform(delete(path).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM etl_plan_deletion WHERE plan_id=?",Integer.class,id)).isZero();
        jdbc.update("UPDATE etl_run SET status='FAILED' WHERE plan_id=?",id);
        mvc.perform(delete(path).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/etl/plans/9223372036854775807").with(user("admin").roles("ADMIN")).with(csrf()))
            .andExpect(status().isNotFound());
    }
    @Test void connectionProfilesGenerateAndRestoreConnectionDetails() throws Exception {
        var oracle=postJson("/connections",Map.of("name","Oracle 개발 원본","protocol","JDBC","dbType","ORACLE",
            "host","db.internal","database","ORCLPDB1","username","reader","credentialRef","SOURCE_PASSWORD"),200);
        assertThat(oracle.get("endpoint").asText()).isEqualTo("jdbc:oracle:thin:@//db.internal:1521/ORCLPDB1");
        assertThat(oracle.get("driver").asText()).isEqualTo("oracle.jdbc.OracleDriver");
        var sid=postJson("/connections",Map.of("name","Oracle SID","protocol","JDBC","dbType","ORACLE",
            "host","127.0.0.1","port",1522,"database","ORCL","oracleMode","SID"),200);
        assertThat(sid.get("endpoint").asText()).isEqualTo("jdbc:oracle:thin:@127.0.0.1:1522:ORCL");
        var tibero=postJson("/connections",Map.of("name","Tibero's 대상","protocol","JDBC","dbType","TIBERO",
            "host","target.internal","database","tibero"),200);
        assertThat(tibero.get("endpoint").asText()).isEqualTo("jdbc:tibero:thin:@target.internal:8629:tibero");
        assertThat(tibero.get("driver").asText()).isEqualTo("com.tmax.tibero.jdbc.TbDriver");
        var sqlite=postJson("/connections",Map.of("name","SQLite 프로필","protocol","JDBC","dbType","SQLITE",
            "database","./target/profiles/example.sqlite"),200);
        assertThat(sqlite.get("endpoint").asText()).isEqualTo("jdbc:sqlite:./target/profiles/example.sqlite");
        assertThat(sqlite.get("driver").asText()).isEqualTo("org.sqlite.JDBC");
        var custom=postJson("/connections",Map.of("name","고급 URL","protocol","JDBC","dbType","ORACLE",
            "endpoint","jdbc:oracle:thin:@CUSTOM_TNS_ALIAS","driver","custom.Driver"),200);
        assertThat(custom.get("driver").asText()).isEqualTo("custom.Driver");
        boolean restored=false;
        for(var profile:getJson("/connections")) {
            if(profile.get("id").asLong()==tibero.get("id").asLong()) {
                assertThat(profile.get("host").asText()).isEqualTo("target.internal");
                assertThat(profile.get("port").asInt()).isEqualTo(8629);
                assertThat(profile.get("database").asText()).isEqualTo("tibero");
                assertThat(profile.get("inputMode").asText()).isEqualTo("simple");
                restored=true;
            }
            if(profile.get("id").asLong()==custom.get("id").asLong()) assertThat(profile.get("inputMode").asText()).isEqualTo("advanced");
        }
        assertThat(restored).isTrue();
        assertThat(getJson("/connection-presets").size()).isEqualTo(3);
        postJson("/connections",Map.of("name","missing database","protocol","JDBC","dbType","ORACLE","host","db.internal"),400);
        postJson("/connections",Map.of("name","bad port","protocol","JDBC","dbType","TIBERO","host","db.internal","port",65536,"database","tibero"),400);
        postJson("/connections",Map.of("name","bad host","protocol","JDBC","dbType","ORACLE","host","server/path","database","test"),400);
        postJson("/connections",Map.of("name","missing DSN","protocol","ODBC","dbType","TIBERO"),400);
    }
    @Test void etlPagesAndApisAreRestricted() throws Exception {
        for(String page:List.of("plans","validation","execution","connections")) {
            mvc.perform(get("/etl/"+page).with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("data-page=\"etl-"+page+"\"")));
            mvc.perform(get("/etl/"+page).with(user("business").roles("BUSINESS"))).andExpect(status().isForbidden());
        }
        for(String role:List.of("BUSINESS","DA","ETL")) {
            mvc.perform(get("/api/etl/plans/1/comparison").with(user("other").roles(role))).andExpect(status().isForbidden());
            mvc.perform(get("/api/etl/plans").with(user("other").roles(role))).andExpect(status().isForbidden());
            mvc.perform(post("/api/etl/demo").with(user("other").roles(role)).with(csrf())).andExpect(status().isForbidden());
            mvc.perform(delete("/api/etl/plans/1").with(user("other").roles(role)).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(post("/api/etl/demo").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/etl/plans/1").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
    }
    @Test void oracleSandboxRequiresExplicitConfigurationAndAdmin() throws Exception {
        mvc.perform(get("/api/etl/sandbox-status").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.oracleEnabled").value(false));
        mvc.perform(post("/api/etl/oracle-demo").with(user("admin").roles("ADMIN")).with(csrf()))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/etl/oracle-demo").with(user("business").roles("BUSINESS")).with(csrf()))
            .andExpect(status().isForbidden());
    }

}
