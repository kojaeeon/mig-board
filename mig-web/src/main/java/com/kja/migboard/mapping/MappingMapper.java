package com.kja.migboard.mapping;

import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MappingMapper {
    List<Mapping> list();
    Mapping find(long id);
    List<MappingHistory> history(long id);
    int count();
    int insert(@Param("input") MappingInput input, @Param("owner") String owner, @Param("at") String at);
    long lastId();
    int update(@Param("id") long id,@Param("version") int version,@Param("owner") String owner,
               @Param("input") MappingInput input,@Param("at") String at);
    int submit(@Param("id") long id,@Param("version") int version,@Param("owner") String owner,@Param("at") String at);
    int review(@Param("id") long id,@Param("version") int version,@Param("status") String status,
               @Param("note") String note,@Param("at") String at);
    void audit(@Param("id") long id,@Param("actor") String actor,@Param("action") String action);
}
