package com.kja.migboard;

import com.fasterxml.jackson.databind.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Opt-in against the provisioned local training schemas; always restores the empty target. */
@SpringBootTest(properties={"spring.datasource.url=jdbc:sqlite:file:oracletest?mode=memory&cache=shared",
    "mig.demo-seed=false","MIGBOARD_ADMIN_PASSWORD=test-admin","MIGBOARD_BUSINESS_PASSWORD=test-business"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="MIG_ORACLE_SANDBOX_ENABLED",matches="true")
class OracleSandboxIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    private JsonNode post(String path,Object body) throws Exception {
        return json.readTree(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/etl"+path)
            .with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsBytes(body))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    private JsonNode comparison(long id) throws Exception {
        return json.readTree(mvc.perform(get("/api/etl/plans/"+id+"/comparison").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }
    private long plan(JsonNode demo) throws Exception {
        var ids=new ArrayList<Long>(); demo.get("mappingIds").forEach(id->ids.add(id.asLong()));
        return post("/plans",Map.of("name","Oracle integration test","track","ORACLE_TIBERO",
            "sourceId",demo.get("sourceId").asLong(),"targetId",demo.get("targetId").asLong(),
            "mappingIds",ids,"batchSize",3,"note","Local Oracle sandbox test")).get("id").asLong();
    }
    private Connection target() throws Exception {
        return DriverManager.getConnection(System.getenv().getOrDefault("MIG_ORACLE_SANDBOX_URL","jdbc:oracle:thin:@//127.0.0.1:1521/FREEPDB1"),
            "MIG_TARGET",System.getenv("MIG_ORACLE_TARGET_PASSWORD"));
    }
    @Test void copyValuesDetectSameCountCorruptionAndRollbackFailedBatch() throws Exception {
        try(var target=target();var statement=target.createStatement()) {
            try(var count=statement.executeQuery("SELECT COUNT(*) FROM MIG_ACCOUNT")) {
                count.next(); assertThat(count.getInt(1)).as("Target must be empty before test").isZero();
            }
            try {
                var demo=post("/oracle-demo",Map.of()); long id=plan(demo);
                assertThat(comparison(id).get("sourceOnlyCount").asInt()).isEqualTo(12);
                assertThat(post("/plans/"+id+"/check",Map.of()).get("status").asText()).isEqualTo("READY");
                assertThat(post("/plans/"+id+"/execute",Map.of()).get("copied").asInt()).isEqualTo(12);
                assertThat(post("/plans/"+id+"/validate",Map.of()).get("status").asText()).isEqualTo("VERIFIED");
                var c=comparison(id);
                assertThat(c.get("sourceChecksum").asText()).isEqualTo(c.get("targetChecksum").asText());
                assertThat(c.get("matchedCount").asInt()).isEqualTo(12);
                assertThat(c.get("rows").get(0).get("sourceValue").asText()).contains("0000000001","-12.50","테스트");
                assertThat(c.get("rows").get(2).get("sourceValue").asText()).contains("\"note\":null");
                statement.executeUpdate("UPDATE MIG_ACCOUNT SET BALANCE=BALANCE+1 WHERE ACCT_NO='0000000001'");
                var changed=comparison(id);
                assertThat(changed.get("sourceCount").asInt()).isEqualTo(changed.get("targetCount").asInt());
                assertThat(changed.get("differentCount").asInt()).isEqualTo(1);
                assertThat(changed.get("sourceChecksum").asText()).isNotEqualTo(changed.get("targetChecksum").asText());
                assertThat(post("/plans/"+id+"/validate",Map.of()).get("status").asText()).isEqualTo("MISMATCH");
                long blocked=plan(demo);
                assertThat(post("/plans/"+blocked+"/check",Map.of()).get("status").asText()).isEqualTo("BLOCKED");
                statement.executeUpdate("DELETE FROM MIG_ACCOUNT");
                long failed=plan(demo);
                assertThat(post("/plans/"+failed+"/check",Map.of()).get("status").asText()).isEqualTo("READY");
                // Introduce a target-side failure AFTER the readiness check; a previous batch must also roll back.
                statement.executeUpdate("ALTER TABLE MIG_ACCOUNT ADD CONSTRAINT SANDBOX_TEST_REJECT CHECK (BALANCE < 5000)");
                try {
                    assertThat(post("/plans/"+failed+"/execute",Map.of()).get("status").asText()).isEqualTo("FAILED");
                    try(var count=statement.executeQuery("SELECT COUNT(*) FROM MIG_ACCOUNT")) { count.next(); assertThat(count.getInt(1)).isZero(); }
                } finally { statement.executeUpdate("ALTER TABLE MIG_ACCOUNT DROP CONSTRAINT SANDBOX_TEST_REJECT"); }
            } finally { statement.executeUpdate("DELETE FROM MIG_ACCOUNT"); }
        }
    }
}
