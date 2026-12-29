package com.kja.migboard.catalog;

import com.kja.migcommon.*;
import com.kja.migcommon.catalog.CatalogSnapshot;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.kja.migcommon.MappingSpec.require;

@Service
public class CatalogService {
    public record Header(long id,String profile,String engine,String dbVersion,String schema,String capturedAt,String importedAt,String importedBy,String method,boolean lab,String sha256,int tableCount){}
    public record Summary(String name,String comment,int columnCount,String sha256){}
    public record Definition(CatalogSnapshot.Table table,String sha256){}
    public record Pin(long snapshotId,String tableSha256){}
    private static final String HEAD="id,profile,engine,db_version,schema_name,captured_at,imported_at,imported_by,method,lab,sha256,table_count";
    private static final RowMapper<Header> HEADER=(r,i)->new Header(r.getLong("id"),r.getString("profile"),r.getString("engine"),r.getString("db_version"),r.getString("schema_name"),r.getString("captured_at"),r.getString("imported_at"),r.getString("imported_by"),r.getString("method"),r.getBoolean("lab"),r.getString("sha256"),r.getInt("table_count"));
    private final JdbcTemplate db;private final boolean allowLab;
    public CatalogService(JdbcTemplate db,@Value("${MIGBOARD_CATALOG_ALLOW_LAB:false}") boolean allowLab){this.db=db;this.allowLab=allowLab;}
    public boolean allowLab(){return allowLab;}
    @Transactional public long save(CatalogSnapshot snapshot,String actor,String method){
        snapshot.validate();
        require(!snapshot.lab()||allowLab,"합성 메타는 명시적 개인 실습 모드에서만 등록 가능");
        require(Set.of("IMPORT","JDBC").contains(method),"메타 등록 방식 오류");
        require(!snapshot.lab()||method.equals("IMPORT"),"JDBC 캡처는 실제 DB 전용");
        Header prior=latest(snapshot.profile(),snapshot.schema());
        require(prior==null||prior.engine().equals(snapshot.engine().name())&&prior.lab()==snapshot.lab(),"동일 프로필/스키마의 DB 종류 또는 합성/실제 모드 변경 금지. 새 프로필 사용.");
        require(prior==null||!Instant.parse(snapshot.capturedAt()).isBefore(Instant.parse(prior.capturedAt())),"현재 기준보다 오래된 메타는 최신 기준으로 등록할 수 없습니다.");

        // Serialize once, keep the exact normalized payload and every table/column under a single DB transaction.
        byte[] bytes=snapshot.bytes();require(bytes.length<=CatalogSnapshot.MAX_BYTES,"카탈로그 파일 크기 제한");
        db.update("INSERT INTO meta_snapshot(profile,engine,db_version,schema_name,captured_at,imported_at,imported_by,method,lab,sha256,table_count,payload_json) VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
            snapshot.profile(),snapshot.engine().name(),snapshot.dbVersion(),snapshot.schema(),snapshot.capturedAt(),Instant.now().toString(),actor,method,snapshot.lab()?1:0,ApprovalBundle.sha256(bytes),snapshot.tables().size(),new String(bytes,StandardCharsets.UTF_8));
        long id=Objects.requireNonNull(db.queryForObject("SELECT last_insert_rowid()",Long.class));
        for(var table:snapshot.tables()){
            String json=CatalogSnapshot.tableJson(table);String sha=ApprovalBundle.sha256(json.getBytes(StandardCharsets.UTF_8));
            db.update("INSERT INTO meta_table(snapshot_id,table_name,comment,column_count,definition_json,sha256) VALUES(?,?,?,?,?,?)",id,table.name(),table.comment(),table.columns().size(),json,sha);
            List<Object[]> rows=table.columns().stream().map(c->new Object[]{id,table.name(),c.ordinal(),c.name(),c.dataType(),c.byteLength(),c.charLength(),c.charUsed(),c.precision(),c.scale(),c.nullable()?1:0,c.comment(),c.defaultText()}).toList();
            db.batchUpdate("INSERT INTO meta_column(snapshot_id,table_name,ordinal,column_name,data_type,byte_length,char_length,char_used,precision_num,scale_num,nullable,comment,default_text) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",rows);
        }
        return id;
    }
    public List<Header> list(){return db.query("SELECT "+HEAD+" FROM meta_snapshot ORDER BY id DESC LIMIT 1000",HEADER);}
    public Header get(long id){var rows=db.query("SELECT "+HEAD+" FROM meta_snapshot WHERE id=?",HEADER,id);require(!rows.isEmpty(),"메타 스냅샷을 찾을 수 없습니다");return rows.getFirst();}
    public Header latest(String profile,String schema){
        var rows=db.query("SELECT "+HEAD+" FROM meta_snapshot WHERE profile=? AND schema_name=? ORDER BY id DESC LIMIT 1",HEADER,profile,schema);
        return rows.isEmpty()?null:rows.getFirst();
    }
    public List<Summary> tables(long snapshot,String q){
        get(snapshot);String search=Objects.requireNonNullElse(q,"").strip();require(search.length()<=128,"검색어 길이 제한");
        return db.query("SELECT table_name,comment,column_count,sha256 FROM meta_table WHERE snapshot_id=? AND (instr(upper(table_name),upper(?))>0 OR instr(coalesce(comment,''),?)>0) ORDER BY table_name LIMIT 5000",
            (r,i)->new Summary(r.getString(1),r.getString(2),r.getInt(3),r.getString(4)),snapshot,search,search);
    }
    public Definition definition(long snapshot,String table){
        var rows=db.query("SELECT definition_json,sha256 FROM meta_table WHERE snapshot_id=? AND table_name=?",(r,i)->{
            String json=r.getString(1);require(ApprovalBundle.sha256(json.getBytes(StandardCharsets.UTF_8)).equals(r.getString(2)),"저장된 메타 정의 해시 불일치");
            return new Definition(CatalogSnapshot.readTable(json),r.getString(2));},snapshot,table);
        require(!rows.isEmpty(),"기준 메타에 테이블 없음: "+table);return rows.getFirst();
    }
    public byte[] download(long id){
        Header h=get(id);byte[] data=Objects.requireNonNull(db.queryForObject("SELECT payload_json FROM meta_snapshot WHERE id=?",String.class,id)).getBytes(StandardCharsets.UTF_8);
        require(ApprovalBundle.sha256(data).equals(h.sha256()),"저장된 메타 스냅샷 해시 불일치");return data;
    }
    /** Validate only AS-IS metadata. TO-BE is a declared future table and need not exist. */
    public Pin validate(MappingSpec spec){
        MappingSpec.Table t=spec.source();Header h=latest(t.profile(),t.schema());
        require(h!=null,"AS-IS 기준 메타 없음: "+t.profile()+" / "+t.schema()+" (메타 관리에서 먼저 등록)");
        require(h.engine().equals(t.engine().name()),"AS-IS DB 종류 불일치");
        if(h.lab())require(allowLab&&t.version()==null&&spec.target().version()==null,"합성 메타로 실제 DB 버전의 계약 승인 불가");
        else require(t.version()!=null&&t.version().equals(h.dbVersion()),"AS-IS JDBC DB 버전 불일치: 카탈로그 버전을 확인하세요.");
        Definition d=definition(h.id(),t.name());var meta=d.table();
        Set<String> expected=new LinkedHashSet<>();t.columns().forEach(c->expected.add(c.name()));
        Set<String> actual=new LinkedHashSet<>();meta.columns().forEach(c->actual.add(c.name()));
        List<String> missing=expected.stream().filter(n->!actual.contains(n)).limit(10).toList(),extra=actual.stream().filter(n->!expected.contains(n)).limit(10).toList();
        require(expected.equals(actual),"AS-IS 컬럼 누락/추가 불일치: 정의에만 "+missing+", 메타에만 "+extra);
        Map<String,MappingSpec.Column> declared=new HashMap<>();t.columns().forEach(c->declared.put(c.name(),c));
        List<String> mismatched=meta.columns().stream().filter(c->!c.matches(declared.get(c.name()))).map(CatalogSnapshot.Column::name).limit(10).toList();
        require(mismatched.isEmpty(),"AS-IS 타입/길이/NULL 불일치: "+mismatched);
        require(meta.primaryKey().equals(t.pk())&&meta.constraints().stream().anyMatch(c->c.kind().equals("P")&&c.status().equals("ENABLED")),"AS-IS PK 컬럼/순서/활성 상태 불일치");
        require(!meta.hasForeignKeys(),"AS-IS에 FK가 있습니다. 현재 배치의 실행 지원 범위 외입니다.");
        for(var index:t.indexes())require(meta.indexes().stream().anyMatch(i->i.name().equals(index.name())&&i.columns().equals(index.columns())&&i.unique()==index.unique()),"AS-IS 인덱스 불일치: "+index.name());
        for(var check:t.checks())require(meta.constraints().stream().anyMatch(c->c.name().equals(check.name())&&c.kind().equals("C")&&c.status().equals("ENABLED")),"AS-IS CHECK 이름/활성 상태 불일치: "+check.name());
        return new Pin(h.id(),d.sha256());
    }
    public Pin pin(String document,int version){
        var rows=db.query("SELECT snapshot_id,table_sha256 FROM md_revision_catalog WHERE document_id=? AND version=?",(r,i)->new Pin(r.getLong(1),r.getString(2)),document,version);
        return rows.isEmpty()?null:rows.getFirst();
    }
    public void recordPin(String document,int version,Pin pin){
        if(pin!=null)db.update("INSERT INTO md_revision_catalog(document_id,version,snapshot_id,table_sha256) VALUES(?,?,?,?)",document,version,pin.snapshotId(),pin.tableSha256());
    }
}
