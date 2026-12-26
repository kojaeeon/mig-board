package com.kja.migboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={
  "spring.datasource.url=jdbc:sqlite:file:migboardtest?mode=memory&cache=shared",
  "mig.demo-seed=false",
  "MIGBOARD_BUSINESS_PASSWORD=test-business",
  "MIGBOARD_ADMIN_PASSWORD=test-admin"
})
@AutoConfigureMockMvc
class WorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Test void formLoginChecksPasswords() throws Exception {
        for (String name : new String[]{"business", "admin"}) {
            mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders
                .formLogin().user(name).password("test-" + name))
              .andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers
                .authenticated().withUsername(name));
        }
        mvc.perform(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders
            .formLogin().user("business").password("wrong-password"))
          .andExpect(org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated())
          .andExpect(redirectedUrl("/login?error"));
    }
    private static final String INPUT="""
      {"track":"ORACLE_TIBERO","sourceTable":"LEGACY_ACCOUNT","sourceColumn":"ACCT_NO",
       "targetTable":"ACCOUNT","targetColumn":"ACCT_NO","businessName":"계좌번호","transformRule":"앞자리 0 유지"}
      """;
    private long create() throws Exception {
        var r=mvc.perform(post("/api/mappings").with(user("business").roles("BUSINESS")).with(csrf())
          .contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isCreated())
          .andExpect(jsonPath("$.status").value("DRAFT")).andReturn();
        return json.readTree(r.getResponse().getContentAsString()).get("id").asLong();
    }
    @Test void pageAndAuthorization() throws Exception {
        mvc.perform(get("/")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/").with(user("business").roles("BUSINESS"))).andExpect(status().isOk())
          .andExpect(content().string(org.hamcrest.Matchers.containsString("MIG BOARD")));
        mvc.perform(get("/").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
          .andExpect(content().string(org.hamcrest.Matchers.containsString("data-page=\"dashboard\"")));
        mvc.perform(get("/mappings").with(user("business").roles("BUSINESS"))).andExpect(status().isOk())
          .andExpect(content().string(org.hamcrest.Matchers.containsString("data-page=\"mappings\"")));
        mvc.perform(post("/api/mappings").with(user("business").roles("BUSINESS")).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
        mvc.perform(post("/api/mappings").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
    }
    @Test void removedTrackIsRejected() throws Exception {
        mvc.perform(post("/api/mappings").with(user("business").roles("BUSINESS")).with(csrf())
          .contentType(MediaType.APPLICATION_JSON).content(INPUT.replace("ORACLE_TIBERO", "INHOUSE")))
          .andExpect(status().isBadRequest());
    }
    @Test void draftToApprovedAndImmutableHistory() throws Exception {
        long id=create();
        String path="/api/mappings/"+id;
        mvc.perform(put(path+"?version=1").with(user("other").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isConflict());
        mvc.perform(put(path+"?version=1").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT))
          .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(2));
        mvc.perform(put(path+"?version=1").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isConflict());
        mvc.perform(post(path+"/submit").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUBMITTED"));
        mvc.perform(post(path+"/approve").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}")).andExpect(status().isForbidden());
        mvc.perform(post(path+"/approve").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":3,\"note\":\"확인\"}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.version").value(4));
        mvc.perform(put(path+"?version=4").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isConflict());
        mvc.perform(get(path+"/history").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$[0].actor").value("admin")).andExpect(jsonPath("$[0].status").value("APPROVED"));
    }
    @Test void returnedRequiresReason() throws Exception {
        long id=create(); String path="/api/mappings/"+id;
        mvc.perform(post(path+"/submit").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isOk());
        mvc.perform(post(path+"/return").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}")).andExpect(status().isBadRequest());
        mvc.perform(post(path+"/return").with(user("admin").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2,\"note\":\"조건 확인\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RETURNED"));
        mvc.perform(put(path+"?version=3").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
    }
    @Test void excelTemplateAndImport() throws Exception {
        byte[] template=mvc.perform(get("/api/xlsx/template").with(user("business").roles("BUSINESS"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] xlsx;
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(template));var out=new ByteArrayOutputStream()){
            var r=wb.getSheetAt(0).createRow(1);
            String[] values={"ORACLE_TIBERO","SALES_LEGACY","ST","SALES","STATUS","영업 상태","A→01"};
            for(int i=0;i<values.length;i++)r.createCell(i).setCellValue(values[i]);wb.write(out);xlsx=out.toByteArray();
        }
        var file=new MockMultipartFile("file","mapping.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",xlsx);
        mvc.perform(multipart("/api/xlsx/import").file(file).with(user("business").roles("BUSINESS")).with(csrf()))
          .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(1));
        byte[] approved=mvc.perform(get("/api/xlsx/approved").with(user("admin").roles("ADMIN"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(approved))){
            assertThat(wb.getSheetAt(0).getRow(0).getCell(8).getStringCellValue()).isEqualTo("version");
            for(int i=1;i<=wb.getSheetAt(0).getLastRowNum();i++)assertThat(wb.getSheetAt(0).getRow(i).getCell(9).getStringCellValue()).isEqualTo("APPROVED");
        }
    }
    @Test void adminExcelImportEditApproveAndFilteredExport() throws Exception {
        byte[] xlsx;
        try(var wb=new XSSFWorkbook();var out=new ByteArrayOutputStream()) {
            var sheet=wb.createSheet("Mappings"); var header=sheet.createRow(0);
            String[] headers={"track","sourceTable","sourceColumn","targetTable","targetColumn","businessName","transformRule"};
            String[] values={"TIBERO_UPGRADE","ADMIN_EXCEL_SOURCE","CODE","ADMIN_EXCEL_TARGET","CODE","관리자 엑셀 검증","000012 그대로"};
            for(int i=0;i<headers.length;i++) header.createCell(i).setCellValue(headers[i]);
            var row=sheet.createRow(1);
            for(int i=0;i<values.length;i++) row.createCell(i).setCellValue(values[i]);
            wb.write(out); xlsx=out.toByteArray();
        }
        var file=new MockMultipartFile("file","admin-mapping.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",xlsx);
        mvc.perform(multipart("/api/xlsx/import").file(file).with(user("admin").roles("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/xlsx/import").file(file).with(user("retired").roles("ETL")).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/xlsx/import").file(file).with(user("admin").roles("ADMIN")).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(1));
        var list=json.readTree(mvc.perform(get("/api/mappings").with(user("admin").roles("ADMIN")))
            .andReturn().getResponse().getContentAsString());
        long id=0;
        for(var mapping:list) if(mapping.get("sourceTable").asText().equals("ADMIN_EXCEL_SOURCE")) {
            id=mapping.get("id").asLong(); assertThat(mapping.get("owner").asText()).isEqualTo("admin");
            assertThat(mapping.get("status").asText()).isEqualTo("DRAFT");
        }
        assertThat(id).isPositive(); String path="/api/mappings/"+id;
        var edit=json.createObjectNode().put("track","TIBERO_UPGRADE").put("sourceTable","ADMIN_EXCEL_SOURCE")
            .put("sourceColumn","CODE").put("targetTable","ADMIN_EXCEL_TARGET").put("targetColumn","CODE")
            .put("businessName","관리자 엑셀 검증").put("transformRule","000012 그대로");
        mvc.perform(put(path+"?version=1").with(user("business").roles("BUSINESS")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(edit.toString())).andExpect(status().isConflict());
        mvc.perform(put(path+"?version=1").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content(edit.toString())).andExpect(status().isOk());
        mvc.perform(post(path+"/submit").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}")).andExpect(status().isOk());
        mvc.perform(post(path+"/approve").with(user("admin").roles("ADMIN")).with(csrf())
            .contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}")).andExpect(status().isOk());
        byte[] exported=mvc.perform(get("/api/xlsx/export").param("track","TIBERO_UPGRADE")
            .param("status","APPROVED").param("query","admin_excel_source").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andExpect(header().string("Content-Disposition","attachment; filename=mappings.xlsx"))
            .andReturn().getResponse().getContentAsByteArray();
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(exported))) {
            var sheet=wb.getSheetAt(0); assertThat(sheet.getLastRowNum()).isEqualTo(1);
            assertThat(sheet.getRow(1).getCell(6).getStringCellValue()).isEqualTo("000012 그대로");
            assertThat(sheet.getRow(1).getCell(9).getStringCellValue()).isEqualTo("APPROVED");
        }
        byte[] excluded=mvc.perform(get("/api/xlsx/export").param("track","ORACLE_TIBERO")
            .param("query","ADMIN_EXCEL_SOURCE").with(user("admin").roles("ADMIN")))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(excluded))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isZero();
        }
    }

}
