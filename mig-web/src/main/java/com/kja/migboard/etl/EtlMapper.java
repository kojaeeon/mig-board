package com.kja.migboard.etl;

import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface EtlMapper {
    List<Map<String,Object>> connections();
    Map<String,Object> connection(@Param("id") long id);
    long insertConnection(@Param("input") EtlService.ConnectionInput input,
        @Param("group") String group,@Param("role") String role,@Param("at") String at);
    List<Map<String,Object>> plans();
    Map<String,Object> plan(@Param("id") long id);
    int deletePlan(@Param("id") long id,@Param("actor") String actor,@Param("at") String at);
    long insertPlan(@Param("input") EtlService.PlanInput input,@Param("snapshots") String snapshots,
        @Param("actor") String actor,@Param("at") String at);
    int checkPlan(@Param("id") long id,@Param("status") String status,
        @Param("at") String at,@Param("message") String message);
    int startPlan(@Param("id") long id);
    int finishPlan(@Param("id") long id,@Param("status") String status);
    List<Map<String,Object>> runs();
    Map<String,Object> run(@Param("id") long id);
    Map<String,Object> latestCompletedRun(@Param("planId") long planId);
    long insertRun(@Param("planId") long planId,@Param("at") String at);
    int finishRun(@Param("id") long id,@Param("status") String status,@Param("at") String at,
        @Param("copied") int copied,@Param("message") String message);
    int validateRun(@Param("id") long id,@Param("status") String status,@Param("sourceCount") int sourceCount,
        @Param("targetCount") int targetCount,@Param("mismatchCount") int mismatchCount,@Param("message") String message);
}
