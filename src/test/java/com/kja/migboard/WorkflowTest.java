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
  "MIGBOARD_DA_PASSWORD=test-da",
  "MIGBOARD_ETL_PASSWORD=test-etl"
})
@AutoConfigureMockMvc
class WorkflowTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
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
        mvc.perform(post("/api/mappings").with(user("business").roles("BUSINESS")).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
        mvc.perform(post("/api/mappings").with(user("etl").roles("ETL")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isForbidden());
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
        mvc.perform(post(path+"/approve").with(user("etl").roles("ETL")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":3}")).andExpect(status().isForbidden());
        mvc.perform(post(path+"/approve").with(user("da").roles("DA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":3,\"note\":\"확인\"}"))
          .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED")).andExpect(jsonPath("$.version").value(4));
        mvc.perform(put(path+"?version=4").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isConflict());
        mvc.perform(get(path+"/history").with(user("etl").roles("ETL"))).andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(4)).andExpect(jsonPath("$[0].actor").value("da")).andExpect(jsonPath("$[0].status").value("APPROVED"));
    }
    @Test void returnedRequiresReason() throws Exception {
        long id=create(); String path="/api/mappings/"+id;
        mvc.perform(post(path+"/submit").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":1}")).andExpect(status().isOk());
        mvc.perform(post(path+"/return").with(user("da").roles("DA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2}")).andExpect(status().isBadRequest());
        mvc.perform(post(path+"/return").with(user("da").roles("DA")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"version\":2,\"note\":\"조건 확인\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RETURNED"));
        mvc.perform(put(path+"?version=3").with(user("business").roles("BUSINESS")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(INPUT)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"));
    }
    @Test void excelTemplateAndImport() throws Exception {
        byte[] template=mvc.perform(get("/api/xlsx/template").with(user("business").roles("BUSINESS"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        byte[] xlsx;
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(template));var out=new ByteArrayOutputStream()){
            var r=wb.getSheetAt(0).createRow(1);
            String[] values={"INHOUSE","SALES_LEGACY","ST","SALES","STATUS","영업 상태","A→01"};
            for(int i=0;i<values.length;i++)r.createCell(i).setCellValue(values[i]);wb.write(out);xlsx=out.toByteArray();
        }
        var file=new MockMultipartFile("file","mapping.xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",xlsx);
        mvc.perform(multipart("/api/xlsx/import").file(file).with(user("business").roles("BUSINESS")).with(csrf()))
          .andExpect(status().isOk()).andExpect(jsonPath("$.imported").value(1));
        byte[] approved=mvc.perform(get("/api/xlsx/approved").with(user("etl").roles("ETL"))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var wb=new XSSFWorkbook(new ByteArrayInputStream(approved))){
            assertThat(wb.getSheetAt(0).getRow(0).getCell(8).getStringCellValue()).isEqualTo("version");
            for(int i=1;i<=wb.getSheetAt(0).getLastRowNum();i++)assertThat(wb.getSheetAt(0).getRow(i).getCell(9).getStringCellValue()).isEqualTo("APPROVED");
        }
    }
}
