package com.kja.migboard.web;

import com.kja.migboard.mapping.*;
import com.kja.migboard.mapping.Mapping;
import jakarta.validation.Validator;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/xlsx")
public class ExcelController {
    private static final String[] HEADERS={"track","sourceTable","sourceColumn","targetTable","targetColumn","businessName","transformRule"};
    private final MappingService service;
    private final Validator validator;
    public ExcelController(MappingService service,Validator validator){this.service=service;this.validator=validator;}
    @GetMapping("/template")
    public ResponseEntity<byte[]> template() throws IOException {
        return download("mapping-template.xlsx",List.of(),false);
    }
    @GetMapping("/approved")
    public ResponseEntity<byte[]> approved() throws IOException {
        return download("approved-mappings.xlsx",service.list().stream().filter(m->m.status().equals("APPROVED")).toList(),true);
    }
    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(defaultValue="") String track,
            @RequestParam(defaultValue="") String status,@RequestParam(defaultValue="") String query) throws IOException {
        String search=query.strip().toLowerCase(java.util.Locale.ROOT);
        var rows=service.list().stream()
            .filter(m->track.isBlank() || m.track().equals(track))
            .filter(m->status.isBlank() || m.status().equals(status))
            .filter(m->search.isEmpty() || String.join(" ",m.businessName(),m.sourceTable(),m.sourceColumn(),
                m.targetTable(),m.targetColumn(),m.transformRule()).toLowerCase(java.util.Locale.ROOT).contains(search))
            .toList();
        return download("mappings.xlsx",rows,true);
    }
    @PostMapping("/import")
    public java.util.Map<String,Integer> upload(@RequestParam("file") MultipartFile file,Authentication auth) {
        MappingController.require(auth,"BUSINESS","ADMIN");
        if(file.isEmpty()||file.getSize()>3*1024*1024) throw bad("3MB 이하 XLSX 파일을 선택하세요.");
        List<MappingInput> rows=new ArrayList<>();
        try(var wb=new XSSFWorkbook(file.getInputStream())) {
            if(wb.getNumberOfSheets()!=1) throw bad("템플릿의 첫 시트만 사용할 수 있습니다.");
            Sheet sheet=wb.getSheetAt(0);
            if(sheet.getLastRowNum()>500) throw bad("한 번에 최대 500건까지만 등록할 수 있습니다.");
            Row header=sheet.getRow(0);
            for(int i=0;i<HEADERS.length;i++) if(!HEADERS[i].equals(read(header,i))) throw bad("템플릿 헤더가 다릅니다.");
            for(int n=1;n<=sheet.getLastRowNum();n++){
                Row row=sheet.getRow(n);
                String[] v=new String[7];
                for(int i=0;i<7;i++) v[i]=read(row,i);
                if(java.util.Arrays.stream(v).allMatch(String::isBlank)) continue;
                MappingInput input=new MappingInput(v[0],v[1],v[2],v[3],v[4],v[5],v[6]);
                if(!validator.validate(input).isEmpty()) throw bad((n+1)+"행: 필수값, 길이 또는 트랙을 확인하세요.");
                rows.add(input);
            }
        } catch(ResponseStatusException e){throw e;}
          catch(Exception e){throw bad("정상 XLSX 템플릿 파일을 확인하세요.");}
        if(rows.isEmpty()) throw bad("등록할 행이 없습니다.");
        return java.util.Map.of("imported",service.importRows(rows,MappingController.ownerKey(auth),auth.getName()));
    }
    private static String read(Row row,int i) {
        if(row==null) return "";
        Cell c=row.getCell(i,Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
        if(c==null) return "";
        if(c.getCellType()!=CellType.STRING) throw bad("모든 셀은 수식 없이 텍스트로 입력하세요.");
        return c.getStringCellValue().strip();
    }
    private ResponseEntity<byte[]> download(String filename,List<Mapping> mappings,boolean audit) throws IOException {
        try(var wb=new XSSFWorkbook(); var out=new ByteArrayOutputStream()) {
            Sheet sheet=wb.createSheet("Mappings"); Row header=sheet.createRow(0);
            for(int i=0;i<HEADERS.length;i++) header.createCell(i).setCellValue(HEADERS[i]);
            if(audit){header.createCell(7).setCellValue("id");header.createCell(8).setCellValue("version");header.createCell(9).setCellValue("status");}
            int n=1;
            for(Mapping m:mappings){
                Row r=sheet.createRow(n++);
                String[] v={m.track(),m.sourceTable(),m.sourceColumn(),m.targetTable(),m.targetColumn(),m.businessName(),m.transformRule()};
                for(int i=0;i<v.length;i++)r.createCell(i,CellType.STRING).setCellValue(v[i]);
                if(audit){r.createCell(7).setCellValue(m.id());r.createCell(8).setCellValue(m.version());r.createCell(9).setCellValue(m.status());}
            }
            for(int i=0;i<HEADERS.length;i++)sheet.setColumnWidth(i,(i==6?54:24)*256);
            wb.write(out);
            return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename="+filename)
              .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")).body(out.toByteArray());
        }
    }
    private static ResponseStatusException bad(String msg){return new ResponseStatusException(HttpStatus.BAD_REQUEST,msg);}
}
