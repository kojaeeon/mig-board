package com.kja.migboard;

import com.kja.migcommon.ApprovalBundle;
import java.nio.file.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:sqlite:file:contracttest?mode=memory&cache=shared","mig.demo-seed=false","MIGBOARD_BUSINESS_PASSWORD=test-business","MIGBOARD_ADMIN_PASSWORD=test-admin"})
@AutoConfigureMockMvc
class ContractWorkflowTest {
    static Path keys,evidenceKeys;
    @DynamicPropertySource static void properties(DynamicPropertyRegistry reg)throws Exception{
        keys=Files.createTempDirectory("mig-web-test-keys");ApprovalBundle.generateKeys(keys);
        reg.add("mig.approval-private-key",()->keys.resolve("approval-private.key").toString());
        evidenceKeys=Files.createTempDirectory("mig-evidence-test-keys");ApprovalBundle.generateKeys(evidenceKeys);
        reg.add("mig.evidence-public-key",()->evidenceKeys.resolve("approval-public.key").toString());
    }
    @Autowired MockMvc mvc;
    @Test void draftReturnEditApproveAndImmutableExport()throws Exception{
        String md=Files.readString(Path.of("../examples/02_oracle_to_tibero_TB_SALES.md"));
        // Real multipart form request, separate authenticated roles and CSRF.
        var file=new MockMultipartFile("file","sales.md","text/markdown",md.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        mvc.perform(multipart("/contracts").file(file).with(user("business").roles("BUSINESS"))).andExpect(status().isForbidden());
        String redirect=mvc.perform(multipart("/contracts").file(file).with(user("business").roles("BUSINESS")).with(csrf()))
            .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertNotNull(redirect);assertTrue(redirect.startsWith("/contracts?id="));String id=redirect.substring(redirect.indexOf('=')+1);
        String route="/contracts/"+id;
        mvc.perform(get("/contracts").param("id",id).with(user("other").roles("BUSINESS"))).andExpect(status().isNotFound());
        mvc.perform(get("/contracts").param("id",id).with(user("business").roles("BUSINESS"))).andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("CODE_MAP")));
        mvc.perform(get(route+"/versions/1/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        action(route,"submit",1,"business","BUSINESS",null,null);
        mvc.perform(post(route+"/transition").param("action","approve").param("version","2").with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().isForbidden());
        action(route,"return",2,"admin","ADMIN",null,"코드 확인");
        String modified=md.replace("영업정보 이관", "영업정보 이관 보완");
        action(route,"edit",3,"business","BUSINESS",modified,null);
        action(route,"submit",4,"business","BUSINESS",null,null);
        action(route,"approve",5,"admin","ADMIN",null,"승인");
        byte[] bundle=mvc.perform(get(route+"/versions/6/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        var actual=ApprovalBundle.verify(bundle,ApprovalBundle.publicKey(keys.resolve("approval-public.key")));
        assertEquals(modified,actual.markdown());assertEquals(6,actual.version());
        var report=new com.kja.migcommon.ExecutionEvidence(id,6,actual.mdSha256(),java.util.UUID.randomUUID().toString(),
            java.time.Instant.now().toString(),java.time.Instant.now().toString(),"COMPLETED",true,2,2,2,"a".repeat(64),"ALL_ROWS_MATCH");
        byte[] signed=report.sign(ApprovalBundle.privateKey(evidenceKeys.resolve("approval-private.key")));
        var evidenceFile=new MockMultipartFile("file","evidence.json","application/json",signed);
        mvc.perform(multipart("/contracts/evidence").file(evidenceFile).param("id",id).param("version","6").with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(multipart("/contracts/evidence").file(evidenceFile).param("id",id).param("version","6").with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().is3xxRedirection()).andExpect(flash().attributeExists("notice"));
        mvc.perform(multipart("/contracts/evidence").file(evidenceFile).param("id",id).param("version","6").with(user("admin").roles("ADMIN")).with(csrf())).andExpect(flash().attributeExists("error"));
        mvc.perform(get("/contracts").param("id",id).param("version","6").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("H2 실습")));
        mvc.perform(get(route+"/versions/6/bundle").with(user("business").roles("BUSINESS"))).andExpect(status().isForbidden());
        mvc.perform(get("/contracts/plans").with(user("business").roles("BUSINESS"))).andExpect(status().isForbidden());
        String planUrl=mvc.perform(post("/contracts/plans").with(user("admin").roles("ADMIN")).with(csrf()).param("name","approved set").param("members",id+":6"))
            .andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        assertTrue(planUrl.startsWith("/contracts/plans?id="));
        String planId=planUrl.substring(planUrl.indexOf('=')+1);
        byte[] planBundle=mvc.perform(get("/contracts/plans/"+planId+"/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertEquals(actual,com.kja.migcommon.CutoverPlan.verify(planBundle,ApprovalBundle.publicKey(keys.resolve("approval-public.key"))).documents().get(0));
        action(route,"successor",6,"business","BUSINESS",null,null);
        byte[] again=mvc.perform(get(route+"/versions/6/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertArrayEquals(bundle,again);
        assertArrayEquals(planBundle,mvc.perform(get("/contracts/plans/"+planId+"/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        mvc.perform(post("/contracts/plans").with(user("admin").roles("ADMIN")).with(csrf()).param("name","draft must fail").param("members",id+":7")).andExpect(flash().attributeExists("error"));
        mvc.perform(get(route+"/versions/7/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
    }
    @Test void editRuleThroughGridAndDownloadReview()throws Exception{
        String md=Files.readString(Path.of("../examples/02_oracle_to_tibero_TB_SALES.md"));
        String redirect=mvc.perform(post("/contracts").param("markdown",md).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        String id=redirect.substring(redirect.indexOf('=')+1), route="/contracts/"+id;
        mvc.perform(post(route+"/rule").param("version","1").param("target","STATUS_CD").param("source","ST_CD")
            .param("operation","CODE_MAP").param("nullPolicy","REJECT").param("codeLines","A=11\nS=22\nC=33").param("note","검토 규칙")
            .with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(get(route+"/versions/2/review").with(user("business").roles("BUSINESS"))).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.containsString("A=11")));
    }

    @Test void approvedResolvedMdRequiresLedgerApprovalAndMappingEditAuthorization()throws Exception{
        String md=Files.readString(Path.of("../examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md"));
        String redirect=mvc.perform(post("/contracts").param("markdown",md).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        String id=redirect.substring(redirect.indexOf('=')+1),route="/contracts/"+id;
        String mapping=com.kja.migcommon.RuleEditor.mappingYaml(md);
        mvc.perform(get(route+"/versions/1/approved-md").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post(route+"/mapping").param("version","1").param("mapping",mapping).with(user("business").roles("BUSINESS"))).andExpect(status().isForbidden());
        mvc.perform(post(route+"/mapping").param("version","1").param("mapping",mapping).with(user("admin").roles("ADMIN")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post(route+"/mapping").param("version","1").param("mapping",mapping.replace("AUTO_COPY","EXPLICIT")).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(flash().attributeExists("error"));
        mvc.perform(post(route+"/mapping").param("version","1").param("mapping",mapping).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(post(route+"/mapping").param("version","1").param("mapping",mapping).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(flash().attributeExists("error"));
        action(route,"submit",2,"business","BUSINESS",null,null);action(route,"approve",3,"admin","ADMIN",null,"approved");
        String approved=mvc.perform(get(route+"/versions/4/approved-md").with(user("business").roles("BUSINESS"))).andExpect(status().isOk())
            .andExpect(header().string("Content-Disposition",org.hamcrest.Matchers.containsString("approved.md")))
            .andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(approved.contains("status: APPROVED"));assertTrue(approved.contains("RESOLVED_AUTO_1"));assertTrue(approved.contains("default: EXPLICIT"));
        mvc.perform(get(route+"/versions/4/approved-md").with(user("other").roles("BUSINESS"))).andExpect(status().isNotFound());
        mvc.perform(post(route+"/mapping").param("version","4").param("mapping",mapping).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().isForbidden());
        // The exported approval metadata alone never authorizes execution on re-import.
        String copied=mvc.perform(post("/contracts").param("markdown",approved).with(user("business").roles("BUSINESS")).with(csrf())).andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
        String copiedId=copied.substring(copied.indexOf('=')+1);
        mvc.perform(get("/contracts/"+copiedId+"/versions/1/approved-md").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get("/contracts/"+copiedId+"/versions/1/bundle").with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        action(route,"successor",4,"business","BUSINESS",null,null);
        String historical=mvc.perform(get(route+"/versions/4/approved-md").with(user("business").roles("BUSINESS"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(approved,historical);
    }
    void action(String route,String action,int version,String name,String role,String markdown,String note)throws Exception{
        var r=post(route+"/transition").param("action",action).param("version",""+version).with(user(name).roles(role)).with(csrf());
        if(markdown!=null)r.param("markdown",markdown);if(note!=null)r.param("note",note);
        mvc.perform(r).andExpect(status().is3xxRedirection());
    }
}
