package com.kja.migcommon;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.security.KeyPairGenerator;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MappingSpecTest {
    static String example(String name)throws Exception{return Files.readString(Path.of("../examples/"+name));}
    @Test void parsesBothExamplesAndExactTransform()throws Exception{
        var same=MappingSpec.parse(example("01_tibero_to_tibero_SALES_HIST.md"));
        assertEquals(6,same.rules().size());same.requireReady();
        var spec=MappingSpec.parse(example("02_oracle_to_tibero_TB_SALES.md"));
        var result=new TransformEngine(spec).transform(row("A"));
        assertEquals("000000000001",result.get("SALES_NO"));
        assertEquals("01",result.get("STATUS_CD"));
        assertEquals(new BigDecimal("100.25"),result.get("AMOUNT"));
        assertEquals(LocalDateTime.of(2027,1,18,0,0),result.get("MIG_TS"));
        assertEquals("한글",result.get("REMARK"));
        assertThrows(IllegalArgumentException.class,()->new TransformEngine(spec).transform(row("X")));
        var blank=row("A");blank.put("ST_CD",null);
        assertThrows(IllegalArgumentException.class,()->new TransformEngine(spec).transform(blank));
        var nullable=row("A");nullable.put("MEMO",null);
        assertNull(new TransformEngine(spec).transform(nullable).get("REMARK"));
    }
    private Map<String,Object> row(String status){
        Map<String,Object> r=new LinkedHashMap<>();
        r.put("SALE_ID","000000000001");r.put("SALE_DT",LocalDateTime.of(2026,12,1,12,30,5));
        r.put("SALE_AMT",new BigDecimal("100.25"));r.put("ST_CD",status);r.put("MEMO","한글");r.put("OLD_FLAG","Y");return r;
    }
    @Test void rejectsUnsupportedOrAmbiguousSyntax()throws Exception{
        String md=example("01_tibero_to_tibero_SALES_HIST.md");
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(md.replace("id: MIG-TT-001","id: MIG-TT-001\nid: duplicate")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(md.replace("schema: SRC_SALES","schema: SRC_SALES; DROP TABLE X")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(md.replace("op: COPY","op: SQL")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(md.replace("selection: ALL_ROWS","selection: WHERE")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.parse(md.replace("target: SALE_DT","target: SALE_AMT")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.Type.parse("NUMBER(5,2)",null).normalize(new BigDecimal("1.234")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.Type.parse("NUMBER(5,2)",null).normalize(new BigDecimal("1000.00")));
        assertThrows(IllegalArgumentException.class,()->MappingSpec.Type.parse("DATE",null).normalize(LocalDateTime.now().withNano(1)));
    }
    @Test void parameterValueRequiredForApproval()throws Exception{
        var spec=MappingSpec.parse(example("02_oracle_to_tibero_TB_SALES.md").replace("required: true, value:", "required: true, example:"));
        assertThrows(IllegalArgumentException.class,spec::requireReady);
    }
    @Test void signatureAndTamperResistance()throws Exception{
        String md=example("01_tibero_to_tibero_SALES_HIST.md");
        var key=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var other=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var approval=new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md),md);
        byte[] envelope=ApprovalBundle.sign(approval,key.getPrivate());
        assertEquals(approval,ApprovalBundle.verify(envelope,key.getPublic()));
        assertThrows(Exception.class,()->ApprovalBundle.verify(envelope,other.getPublic()));
        envelope[envelope.length/2]^=1;
        assertThrows(Exception.class,()->ApprovalBundle.verify(envelope,key.getPublic()));
    }
    @Test void gridRuleEditRegeneratesReview()throws Exception{
        String md=example("02_oracle_to_tibero_TB_SALES.md");
        String edited=RuleEditor.edit(md,new RuleEditor.Edit("STATUS_CD","ST_CD","CODE_MAP","REJECT","A=11\nS=22\nC=33",null,"코드 규칙 수정"));
        var spec=MappingSpec.parse(edited);
        assertEquals("11",new TransformEngine(spec).transform(row("A")).get("STATUS_CD"));
        assertTrue(ReviewDocument.render(spec,"v2",ApprovalBundle.mdHash(edited)).contains("A=11"));
        assertThrows(IllegalArgumentException.class,()->RuleEditor.edit(md,new RuleEditor.Edit("STATUS_CD","ST_CD","CODE_MAP","REJECT","A=01\nA=02",null,"중복")));
    }

    @Test void cutoverSignatureRequiresDistinctDocumentsAndFrozenOrder()throws Exception{
        var key=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        String md1=example("01_tibero_to_tibero_SALES_HIST.md"),md2=example("02_oracle_to_tibero_TB_SALES.md");
        var a=new ApprovalBundle.Approved(UUID.randomUUID().toString(),3,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md1),md1);
        var b=new ApprovalBundle.Approved(UUID.randomUUID().toString(),5,"admin",Instant.now().toString(),ApprovalBundle.mdHash(md2),md2);
        CutoverPlan plan=new CutoverPlan(UUID.randomUUID().toString(),"two tables","admin",Instant.now().toString(),List.of(a,b));
        assertEquals(plan,CutoverPlan.verify(plan.sign(key.getPrivate()),key.getPublic()));
        var duplicate=new CutoverPlan(plan.id(),plan.name(),plan.createdBy(),plan.createdAt(),List.of(a,a));
        assertThrows(IllegalArgumentException.class,duplicate::validate);
        byte[] bytes=plan.sign(key.getPrivate());bytes[bytes.length/2]^=1;
        assertThrows(Exception.class,()->CutoverPlan.verify(bytes,key.getPublic()));
    }

}
