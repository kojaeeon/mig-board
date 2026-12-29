package com.kja.migcommon;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtendedRulesTest {
    static final String TEXT="type: 'VARCHAR2(40)', length_unit: CHAR, nullable: true";
    static final String N="type: 'NUMBER(18,2)', nullable: true";
    static final String DATE="type: DATE, nullable: true";
    static String md(String inputs,String outputs,String rules){
        return """
            ---
            format_version: "1.1"
            id: TEST
            title: Test
            track: ORACLE_TIBERO
            source:
              profile: ORACLE_OLD
              engine: ORACLE
              schema: S
              table: T
              columns:
                - {name: ID, type: 'VARCHAR2(12)', length_unit: BYTE, nullable: false}
            """+inputs+"""
              primary_key: [ID]
              foreign_keys: []
              indexes: []
            target:
              profile: TIBERO_NEW
              engine: TIBERO
              schema: D
              table: T
              columns:
                - {name: ID, type: 'VARCHAR2(12)', length_unit: BYTE, nullable: false}
            """+outputs+"""
              primary_key: [ID]
              foreign_keys: []
              indexes: []
            mapping:
              cardinality: ONE_TO_ONE
              selection: ALL_ROWS
              default: AUTO_COPY
              key_pairs: [{source: ID, target: ID}]
              lookups: {codes: {'A': '01', 'S': '02'}}
              rules:
            """+rules+"""
              unmapped_source: []
            migration:
              mode: FULL
              source_freeze: REQUIRED
              target_policy: EMPTY_TARGET
              reject_policy: BLOCK_CUTOVER
              parameters: {}
            validation: []
            ---
            notes
            """;
    }
    static String col(String name,String type){return "    - {name: "+name+", "+type+"}\n";}
    static String rule(String text){return "    - {id: R1, "+text+"}\n";}
    static Map<String,Object> row(Object... args){
        Map<String,Object> map=new LinkedHashMap<>();map.put("ID","00001");for(int i=0;i<args.length;i+=2)map.put((String)args[i],args[i+1]);return map;
    }
    static Map<String,Object> eval(String md,Object... args){return new TransformEngine(MappingSpec.parse(md)).transform(row(args));}
    static void unary(String op,String from,String to,Object value,Object expected){
        String doc=md(col("A",from),col("X",to),rule("source: A, target: X, "+op));
        assertEquals(expected,eval(doc,"A",value).get("X"),op);
    }
    static void binary(String op,String from,String to,Object a,Object b,Object expected){
        String doc=md(col("A",from)+col("B",from),col("X",to),rule("sources: [A, B], target: X, "+op));
        assertEquals(expected,eval(doc,"A",a,"B",b).get("X"),op);
    }
    static BigDecimal n(String s){return new BigDecimal(s);}
    @Test void sameContractAutomaticAndExactDefinition(){
        String doc=md(col("A",TEXT),col("A",TEXT),"    []\n");
        var spec=MappingSpec.parse(doc);assertEquals(2,spec.rules().size());assertTrue(spec.rules().stream().allMatch(MappingSpec.Rule::automatic));
        assertEquals("값",eval(doc,"A","값").get("A"));assertNull(eval(doc,"A",null).get("A"));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("default: AUTO_COPY","default: EXPLICIT")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replaceFirst("VARCHAR2[(]40[)]","VARCHAR2(41)")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("key_pairs: [{source: ID, target: ID}]","key_pairs: [{source: ID, target: A}]")));
    }
    @Test void concatenateSplitAndStrictRules(){
        binary("op: CONCAT, separator: '-'",TEXT,TEXT,"02","12345678","02-12345678");
        String doc=md(col("A",TEXT),col("X",TEXT)+col("Y",TEXT),rule("source: A, targets: [X,Y], op: SPLIT, separator: '/', expected_parts: 2"));
        var values=eval(doc,"A","가/001");assertEquals("가",values.get("X"));assertEquals("001",values.get("Y"));
        assertThrows(IllegalArgumentException.class,()->eval(doc,"A","가/"));
        assertThrows(IllegalArgumentException.class,()->eval(doc,"A","가/1/2"));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("expected_parts: 2","expected_parts: 3")));
        String fallback=doc.replace("expected_parts: 2","expected_parts: 2, error_policy: DEFAULT, default_values: ['ZZ','0']");
        assertEquals("ZZ",eval(fallback,"A","bad").get("X"));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("targets: [X,Y]","targets: [X,X]")));
    }
    @Test void stringOperations(){
        unary("op: SUBSTRING, start: 2, length: 2",TEXT,TEXT,"A한글B","한글");
        unary("op: TRIM",TEXT,TEXT,"  가나다  ","가나다");
        unary("op: REPLACE, from: '-', to: ''",TEXT,TEXT,"010-1234","0101234");
        unary("op: LPAD, length: 6, pad: '0'",TEXT,TEXT,"123","000123");
        unary("op: RPAD, length: 6, pad: '0'",TEXT,TEXT,"123","123000");
        unary("op: UPPER",TEXT,TEXT,"Abc","ABC");
        unary("op: LOWER",TEXT,TEXT,"Abc","abc");
        unary("op: COPY, overflow_policy: TRUNCATE",TEXT,"type: 'VARCHAR2(2)', length_unit: CHAR, nullable: true","한글값","한글");
        assertThrows(IllegalArgumentException.class,()->unary("op: COPY, overflow_policy: TRUNCATE",TEXT,"type: 'VARCHAR2(2)', length_unit: BYTE, nullable: true","한글값","한글"));
        assertThrows(IllegalArgumentException.class,()->unary("op: REPLACE, from: 'a', to: ''",TEXT,TEXT,"a",null));
        assertThrows(IllegalArgumentException.class,()->unary("op: LPAD, length: 2, pad: '0'",TEXT,TEXT,"123","12"));
    }
    @Test void numericOperationsNoImplicitRounding(){
        binary("op: ADD",N,N,n("100.25"),n("10.03"),n("110.28"));
        binary("op: SUBTRACT",N,N,n("100.25"),n("10.03"),n("90.22"));
        binary("op: MULTIPLY",N,N,n("10.25"),n("2.00"),n("20.50"));
        unary("op: DIVIDE, operand: '1000', rounding_mode: HALF_UP",N,N,n("12345.00"),n("12.35"));
        unary("op: ROUND, rounding_mode: HALF_UP","type: 'NUMBER(18,3)', nullable: true",N,n("12.345"),n("12.35"));
        assertThrows(IllegalArgumentException.class,()->unary("op: DIVIDE, operand: '3'",N,N,n("1.00"),n("0.33")));
        assertThrows(IllegalArgumentException.class,()->unary("op: DIVIDE, operand: '0'",N,N,n("1.00"),n("0.00")));
    }
    @Test void dateOperationsStrict(){
        var date=LocalDateTime.of(2027,1,18,0,0);
        unary("op: DATE_PARSE, format: 'uuuuMMdd'",TEXT,DATE,"20270118",date);
        unary("op: DATE_FORMAT, format: 'uuuuMMdd'",DATE,TEXT,date,"20270118");
        unary("op: DATE_ADD, days: 30",DATE,DATE,date,date.plusDays(30));
        assertThrows(IllegalArgumentException.class,()->unary("op: DATE_PARSE, format: 'uuuuMMdd'",TEXT,DATE,"20270230",date));
    }
    @Test void nullAndLookupOperations(){
        unary("op: DEFAULT, value: 'Y'",TEXT,TEXT,null,"Y");
        unary("op: NULLIF, value: '999', null_policy: PRESERVE",TEXT,TEXT,"999",null);
        unary("op: COPY, null_policy: DEFAULT, default_value: 'Y'",TEXT,TEXT,null,"Y");
        binary("op: COALESCE",TEXT,TEXT,null,"phone","phone");
        unary("op: LOOKUP, lookup: codes",TEXT,TEXT,"A","01");
        unary("op: CODE_MAP, values: {'A': '1'}, unmapped_policy: DEFAULT, fallback_value: '9'",TEXT,TEXT,"X","9");
        assertThrows(IllegalArgumentException.class,()->unary("op: LOOKUP, lookup: codes",TEXT,TEXT,"X","99"));
        String constant=md("",col("X",TEXT),rule("target: X, op: CONSTANT, value: 'Y'"));
        assertEquals("Y",eval(constant).get("X"));
    }
    @Test void orderedTypedCase(){
        String doc=md(col("A",TEXT)+col("B",N),col("X",TEXT),rule("sources: [A,B], target: X, op: CASE, cases: [{when: [{source: A, operator: EQ, value: 'VIP'}, {source: B, operator: GE, value: '100.00'}], value: 'G'}, {when: [{source: A, operator: IS_NULL}], value: 'U'}], else_value: 'N'"));
        assertEquals("G",eval(doc,"A","VIP","B",n("100.00")).get("X"));
        assertEquals("U",eval(doc,"A",null,"B",n("100.00")).get("X"));
        assertEquals("N",eval(doc,"A","VIP","B",n("99.99")).get("X"));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("operator: GE","operator: SQL")));
    }
    @Test void advancedExampleReviewGridAndImmutableRuleCoverage()throws Exception{
        String doc=Files.readString(Path.of("../examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md"));
        var spec=MappingSpec.parse(doc);
        assertEquals(3,spec.rules().stream().filter(MappingSpec.Rule::automatic).count());
        assertEquals(1,spec.exclusions().size());
        var row=eval(doc,"SALE_ID","000000000001","SALE_DT",LocalDateTime.of(2026,1,1,1,2,3),"TEL_AREA","02","TEL_LOCAL","12345678","BRANCH_PATH","SEOUL/001","NET_AMT",n("100.25"),"TAX_AMT",n("10.03"),"ST_CD","A","MEMO","한글");
        assertEquals("02-12345678",row.get("PHONE_NO"));assertEquals("001",row.get("BRANCH_NO"));assertEquals(n("110.28"),row.get("GROSS_AMT"));
        String review=ReviewDocument.render(spec,"v3","hash");assertTrue(review.contains("AUTO_COPY"));assertTrue(review.contains("TEL_AREA, TEL_LOCAL"));assertTrue(review.contains("REGION, BRANCH_NO"));assertTrue(review.contains("OLD_FLAG"));
        String changed=RuleEditor.replaceMapping(doc,RuleEditor.mappingYaml(doc));
        assertEquals(spec,MappingSpec.parse(changed));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("format_version: \"1.1\"","format_version: \"1.0\"")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("default: AUTO_COPY","default: EXPLICIT")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(doc.replace("target: GROSS_AMT","target: REGION")));
    }
    @Test void approvedMdMaterializesAutoRulesAndPreservesTransform()throws Exception{
        String doc=Files.readString(Path.of("../examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md"));
        // Validations referencing generated IDs must still refer to a resolved rule.
        doc=doc.replace("check: ROW_COMPARE_BY_KEY, severity: BLOCK","check: ROW_COMPARE_BY_KEY, rules: [AUTO_1, R01], severity: BLOCK");
        var approved=new ApprovalBundle.Approved(UUID.randomUUID().toString(),5,"admin","2027-01-01T00:00:00Z",ApprovalBundle.mdHash(doc),doc);
        String exported=ApprovedDocument.render(approved);
        assertTrue(exported.contains("status: APPROVED"));assertTrue(exported.contains("original_md_sha256: "+approved.mdSha256()));
        assertTrue(exported.contains("default: EXPLICIT"));assertTrue(exported.contains("RESOLVED_AUTO_1"));assertTrue(exported.contains("승인 확정 명세서"));
        var before=MappingSpec.parse(doc);var after=MappingSpec.parse(exported);
        assertEquals(before.source(),after.source());assertEquals(before.target(),after.target());assertEquals(before.exclusions(),after.exclusions());
        assertTrue(after.rules().stream().noneMatch(MappingSpec.Rule::automatic));
        var source=row("SALE_ID","000000000001","SALE_DT",LocalDateTime.of(2026,1,1,1,2,3),"TEL_AREA","02","TEL_LOCAL","12345678","BRANCH_PATH","SEOUL/001","NET_AMT",n("100.25"),"TAX_AMT",n("10.03"),"ST_CD","A","MEMO","한글");
        assertEquals(new TransformEngine(before).transform(source),new TransformEngine(after).transform(source));
    }

    @Test void largeDerivedMdDoesNotLoosenUploadLimit()throws Exception{
        String doc=Files.readString(Path.of("../examples/03_oracle_to_tibero_COLUMN_TRANSFORM.md"));
        doc=doc.replaceFirst("name: SALE_ID,","name: SALE_ID, comment: '"+ "가".repeat(145000)+"',");
        var approved=new ApprovalBundle.Approved(UUID.randomUUID().toString(),5,"admin","2027-01-01T00:00:00Z",ApprovalBundle.mdHash(doc),doc);
        String exported=ApprovedDocument.render(approved);
        assertTrue(exported.length()>MappingSpec.MAX_MD);assertTrue(exported.contains("RESOLVED_AUTO_1"));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(exported));
        assertDoesNotThrow(()->MappingSpec.parseDerived(exported));
    }

}
