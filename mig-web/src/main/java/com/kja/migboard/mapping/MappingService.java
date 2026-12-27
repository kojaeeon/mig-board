package com.kja.migboard.mapping;

import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class MappingService {
    private final MappingMapper mapper;
    public MappingService(MappingMapper mapper) { this.mapper=mapper; }
    public List<Mapping> list() {
        return mapper.list().stream().filter(m -> supportedTrack(m.track())).toList();
    }
    private static boolean supportedTrack(String track) {
        return "ORACLE_TIBERO".equals(track) || "TIBERO_UPGRADE".equals(track);
    }
    public List<MappingHistory> history(long id) { find(id); return mapper.history(id); }
    public Mapping find(long id) {
        var result=mapper.find(id);
        if(result==null || !supportedTrack(result.track())) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"매핑이 없습니다.");
        return result;
    }
    @Transactional
    public Mapping create(MappingInput input,String owner) {
        return create(input,owner,owner);
    }
    @Transactional
    public Mapping create(MappingInput input,String owner,String actor) {
        mapper.insert(input, owner, now()); long id=mapper.lastId();
        mapper.audit(id,actor,"CREATE"); return find(id);
    }
    @Transactional
    public Mapping edit(long id,int version,MappingInput input,String owner) {
        return edit(id,version,input,owner,owner);
    }
    @Transactional
    public Mapping edit(long id,int version,MappingInput input,String owner,String actor) {
        assertChanged(mapper.update(id,version,owner,input,now()));
        mapper.audit(id,actor,"EDIT"); return find(id);
    }
    @Transactional
    public Mapping submit(long id,int version,String owner) {
        return submit(id,version,owner,owner);
    }
    @Transactional
    public Mapping submit(long id,int version,String owner,String actor) {
        assertChanged(mapper.submit(id,version,owner,now()));
        mapper.audit(id,actor,"SUBMIT"); return find(id);
    }
    @Transactional
    public Mapping review(long id,int version,String actor,boolean approve,String note) {
        if(!approve && (note==null || note.isBlank()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"반려 사유를 입력하세요.");
        String status=approve?"APPROVED":"RETURNED";
        assertChanged(mapper.review(id,version,status,note==null?"":note,now()));
        mapper.audit(id,actor,status); return find(id);
    }
    @Transactional
    public int importRows(List<MappingInput> rows,String actor) {
        return importRows(rows,actor,actor);
    }
    @Transactional
    public int importRows(List<MappingInput> rows,String owner,String actor) {
        for(var row:rows) create(row,owner,actor);
        return rows.size();
    }
    private static String now(){return Instant.now().toString();}
    private static void assertChanged(int count) {
        if(count!=1) throw new ResponseStatusException(HttpStatus.CONFLICT,"다른 사용자가 수정했거나 현재 상태에서 변경할 수 없습니다. 새로고침하세요.");
    }
}
